package fr.tac.sad;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.util.Base64;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Covoiturage : un fichier partagé sur le WebDAV (Synology…), lu et écrit par plusieurs téléphones.
 * Fichier <dossier>/covoiturage-lea.bin : « CVL1 » + sel(16) + iv(12) + AES-256-GCM(gzip(JSON)),
 * clé tirée du code de covoiturage (PBKDF2-HMAC-SHA1, 150 000 tours).
 * Écriture prudente : PUT avec If-Match (ETag) ; si un autre téléphone a écrit entre-temps (412),
 * la page relit et refait sa modification.
 * Tâche de fond (~30 min) : relit le fichier, prévient des changements faits par les autres, met à jour le widget.
 */
public class Carpool extends JobService {

    private static final String SECRET = "carpool";
    private static final String FICHIER = "covoiturage-lea.bin";
    private static final byte[] MAGIQUE = {'C', 'V', 'L', '1'};
    private static final int TOURS = 150000;
    private static final int JOB_ID = 71, NOTIF_ID = 72;
    private static final String CANAL = "covoiturage";

    // clé dérivée gardée en mémoire (le calcul PBKDF2 prend ~1 s)
    private static byte[] cacheSel;
    private static String cacheCode;
    private static SecretKeySpec cacheCle;

    // ------------------------------------------------------------------ réglages

    static JSONObject secret(Context c) throws Exception {
        String s = Vault.getSecret(c, SECRET);
        return s == null ? null : new JSONObject(s);
    }

    /** Réglages sans les secrets : {actif, nom, id, adresse, identifiant, dossier, motDePasse(bool), code(bool)}. */
    static String settings(Context c) {
        try {
            JSONObject o = secret(c);
            if (o == null) return "{}";
            JSONObject p = new JSONObject();
            p.put("actif", true);
            for (String k : new String[]{"nom", "badge", "id", "adresse", "identifiant", "dossier"}) p.put(k, o.optString(k));
            p.put("motDePasse", !o.optString("motDePasse").isEmpty());
            p.put("code", !o.optString("code").isEmpty());
            return p.toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    static void save(Context c, String json) {
        try {
            JSONObject n = new JSONObject(json);
            if (n.optBoolean("oublier")) {
                Vault.removeSecret(c, SECRET);
                c.getSharedPreferences("tac_sad", MODE_PRIVATE).edit().remove("carpool_401").apply();
                unschedule(c);
                return;
            }
            JSONObject o = secret(c);
            if (o == null) o = new JSONObject();
            if (o.optString("id").isEmpty()) o.put("id", randomId());
            for (String k : new String[]{"nom", "badge", "adresse", "identifiant", "dossier"}) o.put(k, n.optString(k, "").trim());
            for (String k : new String[]{"motDePasse", "code"}) {
                String v = n.optString(k, "");
                if (!v.isEmpty()) o.put(k, v);
            }
            Vault.putSecret(c, SECRET, o.toString());
            c.getSharedPreferences("tac_sad", MODE_PRIVATE).edit().remove("carpool_401").apply();
            synchronized (Carpool.class) {
                cacheCode = null;
            }
            schedule(c);
        } catch (Exception ignored) {
        }
    }

    private static String randomId() {
        String a = "abcdefghijkmnpqrstuvwxyz23456789";
        SecureRandom r = new SecureRandom();
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 10; i++) b.append(a.charAt(r.nextInt(a.length())));
        return b.toString();
    }

    /** Code de covoiturage proposé : 12 caractères faciles à recopier (XXXX-XXXX-XXXX). */
    static String newCode() {
        String a = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        SecureRandom r = new SecureRandom();
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 12; i++) {
            if (i > 0 && i % 4 == 0) b.append('-');
            b.append(a.charAt(r.nextInt(a.length())));
        }
        return b.toString();
    }

    // ------------------------------------------------------------------ lecture / écriture

    private static String url(JSONObject o) throws IOException {
        return PlanningLink.racine(o.optString("adresse")) + segments(o.optString("dossier", "Covoiturage")) + FICHIER;
    }

    private static HttpURLConnection open(Context c, JSONObject o, String method) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(url(o)).openConnection();
        Tls.apply(c, h);
        h.setConnectTimeout(20000);
        h.setReadTimeout(30000);
        h.setRequestMethod(method);
        String auth = o.optString("identifiant") + ":" + o.optString("motDePasse");
        h.setRequestProperty("Authorization", "Basic " + Base64.encodeToString(auth.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP));
        return h;
    }

    /** {ok, status (200 ou 404 = pas encore créé), data (JSON en clair), etag} ou {ok:false, erreur}. */
    static String fetch(Context c) {
        JSONObject r = new JSONObject();
        try {
            JSONObject o = secret(c);
            if (o == null) throw new IOException("covoiturage non réglé");
            guard(c);
            HttpURLConnection h = open(c, o, "GET");
            int code = h.getResponseCode();
            refused(c, code);
            if (code == 404) {
                r.put("ok", true).put("status", 404).put("data", "").put("etag", "");
                h.disconnect();
                return r.toString();
            }
            check(code, "lecture");
            byte[] d;
            try (InputStream in = h.getInputStream()) {
                d = readAll(in, 10 * 1024 * 1024);
            }
            String etag = h.getHeaderField("ETag");
            h.disconnect();
            String json = new String(decrypt(d, o.optString("code")), StandardCharsets.UTF_8);
            c.getSharedPreferences("tac_sad", MODE_PRIVATE).edit().putString("carpool_cache", json).apply();
            try { PickupAlarm.sync(c, json); } catch (Exception ignored) { }
            r.put("ok", true).put("status", 200).put("data", json).put("etag", etag == null ? "" : etag);
            c.getSharedPreferences("tac_sad", MODE_PRIVATE).edit().putLong("health_cov_ok", System.currentTimeMillis()).remove("health_cov_err").apply();
        } catch (Exception e) {
            error(r, e);
            certInfo(c, r, e);
            try {
                if (secret(c) != null) c.getSharedPreferences("tac_sad", MODE_PRIVATE).edit().putString("health_cov_err", r.optString("erreur", String.valueOf(e.getMessage()))).apply();
            } catch (Exception ignored) {
            }
        }
        return r.toString();
    }

    /** arg = {data, etag} ; {ok, status, etag} ; status 412 = quelqu'un a écrit entre-temps. */
    static String put(Context c, String arg) {
        JSONObject r = new JSONObject();
        try {
            JSONObject a = new JSONObject(arg);
            JSONObject o = secret(c);
            if (o == null) throw new IOException("covoiturage non réglé");
            guard(c);
            byte[] body = encrypt(a.optString("data").getBytes(StandardCharsets.UTF_8), o.optString("code"));
            HttpURLConnection h = open(c, o, "PUT");
            String etag = a.optString("etag", "");
            if (!etag.isEmpty()) h.setRequestProperty("If-Match", etag);
            else if (a.optBoolean("creer")) h.setRequestProperty("If-None-Match", "*");
            h.setDoOutput(true);
            h.setRequestProperty("Content-Type", "application/octet-stream");
            h.setFixedLengthStreamingMode(body.length);
            try (OutputStream out = h.getOutputStream()) {
                out.write(body);
            }
            int code = h.getResponseCode();
            String newTag = h.getHeaderField("ETag");
            refused(c, code);
            h.disconnect();
            if (code == 412) {
                r.put("ok", false).put("status", 412);
                return r.toString();
            }
            if (code == 409 || code == 404) throw new IOException("le dossier « " + o.optString("dossier", "Covoiturage")
                    + " » n'existe pas sur le Synology (ou n'a pas exactement ce nom). Crée-le dans File Station, ou corrige le nom dans ⚙️ Réglages");
            if (code == 403) throw new IOException("le compte « " + o.optString("identifiant") + " » n'a pas le droit d'écrire dans le dossier « "
                    + o.optString("dossier", "Covoiturage") + " » (Panneau de configuration › Dossier partagé › Permissions : Lecture/Écriture)");
            if (code == 405) {
                String why = diagnose(c, o);
                throw new IOException("le Synology refuse l'enregistrement. " + (why != null ? why : "Le dossier partagé « " + o.optString("dossier", "Covoiturage")
                        + " » n'existe pas, n'a pas exactement ce nom (majuscules comprises), ou le compte « " + o.optString("identifiant")
                        + " » n'y a pas accès en Lecture/Écriture (Panneau de configuration › Dossier partagé)"));
            }
            check(code, "enregistrement");
            c.getSharedPreferences("tac_sad", MODE_PRIVATE).edit().putString("carpool_cache", a.optString("data")).apply();
            r.put("ok", true).put("status", code).put("etag", newTag == null ? "" : newTag);
            updateWidget(c, a.optString("data"));
        } catch (Exception e) {
            error(r, e);
            certInfo(c, r, e);
        }
        return r.toString();
    }

    /**
     * Après un refus : demande au Synology (PROPFIND, avec le compte de l'utilisateur) quels dossiers ce compte voit vraiment,
     * pour dire précisément ce qui ne va pas. null si le diagnostic est impossible.
     */
    static String diagnose(Context c, JSONObject o) {
        try {
            String dossier = o.optString("dossier", "Covoiturage").trim().replaceAll("^/+|/+$", "");
            if (dossier.isEmpty()) dossier = "Covoiturage";
            String first = dossier.split("/")[0];
            String compte = o.optString("identifiant");
            URL root = new URL(PlanningLink.racine(o.optString("adresse")));
            List<String> seen = propfind(c, root, o);
            if (seen == null) return null;
            for (String n : seen) if (n.equals(first))
                return "Le compte « " + compte + " » voit bien le dossier « " + first + " », mais il ne peut pas y écrire : ses droits RÉELS sont en lecture seule. "
                        + "Dans DSM, une « Lecture seule » ou un « Pas d'accès » donné à un de ses groupes (par exemple « users ») l'emporte sur la Lecture/Écriture. "
                        + "Vérifie dans Panneau de configuration › Utilisateur › " + compte + " › Modifier › Permissions, colonne « Aperçu ».";
            for (String n : seen) if (n.equalsIgnoreCase(first))
                return "Sur le Synology, le dossier s'appelle « " + n + " » et non « " + first + " » (majuscules comprises). Corrige « Dossier partagé » dans les réglages du covoiturage.";
            return "Le compte « " + compte + " » ne voit pas du tout le dossier « " + first + " » : il ne voit que "
                    + (seen.isEmpty() ? "aucun dossier" : "« " + android.text.TextUtils.join(" », « ", seen) + " »") + ". "
                    + "Soit ce dossier a un autre nom, soit les droits RÉELS du compte sont « Pas d'accès » : dans DSM, un « Pas d'accès » donné à un de ses groupes "
                    + "(par exemple « users ») l'emporte sur la Lecture/Écriture. Vérifie dans Panneau de configuration › Utilisateur › " + compte
                    + " › Modifier › Permissions, colonne « Aperçu ».";
        } catch (Exception e) {
            return null;
        }
    }

    /** Noms des éléments visibles à la racine WebDAV (PROPFIND Depth 1), ou null. */
    private static List<String> propfind(Context c, URL root, JSONObject o) throws Exception {
        String body = "<?xml version=\"1.0\" encoding=\"utf-8\"?><propfind xmlns=\"DAV:\"><prop><resourcetype/></prop></propfind>";
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        String auth = Base64.encodeToString((o.optString("identifiant") + ":" + o.optString("motDePasse")).getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
        String path = root.getPath().isEmpty() ? "/" : root.getPath();
        int port = root.getPort() > 0 ? root.getPort() : 443;
        String req = "PROPFIND " + path + " HTTP/1.0\r\nHost: " + root.getHost() + (port == 443 ? "" : ":" + port) + "\r\nAuthorization: Basic " + auth
                + "\r\nDepth: 1\r\nContent-Type: application/xml; charset=utf-8\r\nContent-Length: " + b.length + "\r\nConnection: close\r\n\r\n";
        String resp;
        try (javax.net.ssl.SSLSocket so = Tls.socket(c, root)) {
            OutputStream out = so.getOutputStream();
            out.write(req.getBytes(StandardCharsets.UTF_8));
            out.write(b);
            out.flush();
            resp = new String(readAll(so.getInputStream(), 2 * 1024 * 1024), StandardCharsets.UTF_8);
        }
        if (!resp.startsWith("HTTP/") || !resp.substring(0, Math.min(20, resp.length())).contains(" 207")) return null;
        List<String> names = new ArrayList<>();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("<(?:[A-Za-z0-9]+:)?href>([^<]*)</(?:[A-Za-z0-9]+:)?href>").matcher(resp);
        while (m.find()) {
            String href = m.group(1).trim();
            try {
                href = new URL(root, href).getPath();
            } catch (Exception ignored) {
            }
            href = java.net.URLDecoder.decode(href.replace("+", "%2B"), "UTF-8");
            String rel = href.startsWith(path) ? href.substring(path.length()) : href;
            rel = rel.replaceAll("^/+|/+$", "");
            if (!rel.isEmpty() && !rel.contains("/") && !names.contains(rel)) names.add(rel);
        }
        return names;
    }

    static final String BLOCKED_MSG = "identifiant ou mot de passe refusé par le Synology. Corrige-les dans ⚙️ Réglages : "
            + "l'appli ne réessaie plus d'ici là, pour que le Synology ne bloque pas ton téléphone.";

    private static void guard(Context c) throws IOException {
        if (c.getSharedPreferences("tac_sad", MODE_PRIVATE).getBoolean("carpool_401", false)) throw new IOException(BLOCKED_MSG);
    }

    private static void refused(Context c, int code) throws IOException {
        if (code == 401) {
            c.getSharedPreferences("tac_sad", MODE_PRIVATE).edit().putBoolean("carpool_401", true).apply();
            throw new IOException(BLOCKED_MSG);
        }
    }

    private static void check(int code, String what) throws IOException {
        if (code >= 200 && code < 300) return;
        if (code == 401) throw new IOException("identifiant ou mot de passe refusé par le serveur");
        if (code == 403) throw new IOException("accès refusé à ce dossier (droits du compte sur le NAS)");
        if (code == 404) throw new IOException("dossier introuvable sur le serveur");
        throw new IOException("réponse " + code + " du serveur (" + what + ")");
    }

    /** Certificat refusé : on joint l'empreinte présentée par le serveur, pour la proposer à l'utilisateur. */
    static void certInfo(Context c, JSONObject r, Exception e) {
        if (!(e instanceof javax.net.ssl.SSLException) || !Tls.isCertProblem(e)) return;
        try {
            JSONObject o = secret(c);
            String root = PlanningLink.racine(o.optString("adresse"));
            r.put("certificat", Tls.peek(root));
            r.put("serveur", root);
        } catch (Exception ignored) {
        }
    }

    private static void error(JSONObject r, Exception e) {
        try {
            String m = Tls.explain(e);
            if (m == null) m = e.getMessage();
            r.put("ok", false).put("erreur", m == null ? e.getClass().getSimpleName() : m);
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------------------------------ chiffrement

    private static synchronized SecretKeySpec key(String code, byte[] sel) throws Exception {
        if (cacheCle != null && code.equals(cacheCode) && Arrays.equals(sel, cacheSel)) return cacheCle;
        String norm = code.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
        byte[] k = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1")
                .generateSecret(new PBEKeySpec(norm.toCharArray(), sel, TOURS, 256)).getEncoded();
        cacheCode = code;
        cacheSel = sel.clone();
        cacheCle = new SecretKeySpec(k, "AES");
        return cacheCle;
    }

    static byte[] encrypt(byte[] clear, String code) throws Exception {
        byte[] sel;
        synchronized (Carpool.class) {
            sel = (cacheSel != null && code.equals(cacheCode)) ? cacheSel.clone() : null;
        }
        if (sel == null) {
            sel = new byte[16];
            new SecureRandom().nextBytes(sel);
        }
        byte[] iv = new byte[12];
        new SecureRandom().nextBytes(iv);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key(code, sel), new GCMParameterSpec(128, iv));
        ByteArrayOutputStream gz = new ByteArrayOutputStream();
        try (GZIPOutputStream z = new GZIPOutputStream(gz)) {
            z.write(clear);
        }
        byte[] ct = c.doFinal(gz.toByteArray());
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        b.write(MAGIQUE);
        b.write(sel);
        b.write(iv);
        b.write(ct);
        return b.toByteArray();
    }

    static byte[] decrypt(byte[] d, String code) throws IOException {
        if (d.length < 4 + 16 + 12 + 16) throw new IOException("fichier de covoiturage abîmé");
        for (int i = 0; i < 4; i++) if (d[i] != MAGIQUE[i]) throw new IOException("ce n'est pas un fichier de covoiturage");
        byte[] sel = Arrays.copyOfRange(d, 4, 20), iv = Arrays.copyOfRange(d, 20, 32);
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key(code, sel), new GCMParameterSpec(128, iv));
            byte[] gz = c.doFinal(d, 32, d.length - 32);
            try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(gz))) {
                return readAll(in, 10 * 1024 * 1024);
            }
        } catch (javax.crypto.AEADBadTagException e) {
            throw new IOException("code de covoiturage incorrect");
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("déchiffrement impossible");
        }
    }

    private static String segments(String dossier) throws IOException {
        StringBuilder b = new StringBuilder();
        for (String s : dossier.split("/")) {
            s = s.trim();
            if (s.isEmpty() || s.equals(".") || s.equals("..")) continue;
            b.append(URLEncoder.encode(s, "UTF-8").replace("+", "%20")).append('/');
        }
        return b.toString();
    }

    private static byte[] readAll(InputStream in, int max) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) {
            b.write(buf, 0, n);
            if (b.size() > max) throw new IOException("fichier trop gros");
        }
        return b.toByteArray();
    }

    // ------------------------------------------------------------------ widget

    /** Écrit dans les données du widget : jour -> « Maman 17:00 » / « ? 17:00 ». */
    static void updateWidget(Context c, String json) {
        try {
            JSONObject d = new JSONObject(json);
            JSONObject days = d.optJSONObject("days"), members = d.optJSONObject("members"), defs = d.optJSONObject("defaults");
            SharedPreferences p = c.getSharedPreferences("tac_sad", MODE_PRIVATE);
            JSONObject w = new JSONObject(p.getString("widget_cal", "{}"));
            JSONObject cov = new JSONObject();
            Calendar cal = Calendar.getInstance();
            for (int i = 0; i < 21; i++, cal.add(Calendar.DAY_OF_MONTH, 1)) {
                int dow = cal.get(Calendar.DAY_OF_WEEK);
                if (dow == Calendar.SATURDAY || dow == Calendar.SUNDAY) continue;
                String k = String.format(Locale.FRANCE, "%04d-%02d-%02d", cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH));
                JSONObject day = days == null ? null : days.optJSONObject(k);
                if (day != null && day.optBoolean("off")) continue;
                String h = day != null ? day.optString("heure", "") : "";
                String qui = day != null ? day.optString("qui", "") : "";
                JSONObject edt = d.optJSONObject("edt");
                if (h.isEmpty()) h = skoEnd(d, k);
                if (h.isEmpty() && edt != null) {
                    if (edt.optBoolean("vac", true) && Holidays.noSchool(c, k)) { if (qui.isEmpty()) continue; }
                    else h = edtHour(edt, cal, dow - 1);
                } else if (h.isEmpty() && defs != null) h = defs.optString(String.valueOf(dow == Calendar.SUNDAY ? 7 : dow - 1), "");
                String nom = "?";
                if (!qui.isEmpty() && members != null && members.optJSONObject(qui) != null) nom = members.optJSONObject(qui).optString("nom", "?");
                if (h.isEmpty() && qui.isEmpty()) continue;
                cov.put(k, nom);
            }
            w.put("covoit", cov);
            org.json.JSONArray noms = new org.json.JSONArray();
            if (members != null) for (Iterator<String> it = members.keys(); it.hasNext(); ) {
                JSONObject m = members.optJSONObject(it.next());
                if (m != null && !m.optString("nom").isEmpty())
                    noms.put(new JSONObject().put("nom", m.optString("nom")).put("badge", m.optString("badge", "")));
            }
            w.put("covoitNoms", noms);
            p.edit().putString("widget_cal", w.toString()).apply();
            CalendarWidget.refreshAll(c);
            PickupAlarm.sync(c, json);
        } catch (Exception ignored) {
        }
    }

    /** Heure de sortie d'après l'emploi du temps (semaines A/B alternées). */
    /** Fin de journée d'après l'emploi du temps réel (Skolengo), partagée dans le covoiturage ; "" sinon. */
    static String skoEnd(JSONObject d, String day) {
        JSONObject sk = d.optJSONObject("sko");
        JSONObject v = sk == null ? null : sk.optJSONObject(day);
        return v == null ? "" : v.optString("n", "");
    }

    static String edtHour(JSONObject edt, Calendar day, int n) {
        try {
            String[] r = edt.optString("ref").split("-");
            Calendar ref = Calendar.getInstance();
            ref.clear(); ref.set(Integer.parseInt(r[0]), Integer.parseInt(r[1]) - 1, Integer.parseInt(r[2]), 12, 0);
            Calendar mon = (Calendar) day.clone();
            mon.set(Calendar.HOUR_OF_DAY, 12); mon.set(Calendar.MINUTE, 0); mon.set(Calendar.SECOND, 0); mon.set(Calendar.MILLISECOND, 0);
            mon.add(Calendar.DAY_OF_MONTH, -(n - 1));
            long w = Math.round((mon.getTimeInMillis() - ref.getTimeInMillis()) / 864e5 / 7);
            boolean a = (w % 2 == 0) == !"B".equals(edt.optString("refL"));
            JSONObject A = edt.optJSONObject("A"), B = edt.optJSONObject("B");
            String k = String.valueOf(n), h = "";
            if (!a && B != null) h = B.optString(k, "");
            if (h.isEmpty() && A != null) h = A.optString(k, "");
            return h;
        } catch (Exception e) {
            return "";
        }
    }

    // ------------------------------------------------------------------ tâche de fond et notifications

    static void schedule(Context c) {
        try {
            JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js == null) return;
            JobInfo job = new JobInfo.Builder(JOB_ID, new ComponentName(c, Carpool.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPeriodic(30 * 60 * 1000L)
                    .setPersisted(true)
                    .build();
            js.schedule(job);
        } catch (Throwable t) {
            CrashLog.save(c, t);
        }
    }

    static void unschedule(Context c) {
        JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js != null) js.cancel(JOB_ID);
    }

    /** Changements déjà vus sur ce téléphone (la page l'appelle après chaque lecture). */
    static void markSeen(Context c, long at) {
        SharedPreferences p = c.getSharedPreferences("tac_sad", MODE_PRIVATE);
        if (at > p.getLong("carpool_seen", 0)) p.edit().putLong("carpool_seen", at).apply();
    }

    @Override
    public boolean onStartJob(final JobParameters params) {
        CrashLog.install(getApplicationContext());
        new Thread(() -> {
            try {
                check(getApplicationContext());
            } catch (Throwable t) {
                CrashLog.save(getApplicationContext(), t);
            }
            jobFinished(params, false);
        }).start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return true;
    }

    private static void check(Context c) throws Exception {
        Holidays.refreshAsync(c, false);
        JSONObject r = new JSONObject(fetch(c));
        if (!r.optBoolean("ok") || r.optInt("status") != 200) return;
        String json = r.optString("data");
        updateWidget(c, json);
        JSONObject me = secret(c);
        String myId = me == null ? "" : me.optString("id");
        try {
            evening(c, new JSONObject(json), myId);
        } catch (Exception e) {
            CrashLog.save(c, e);
        }
        try {
            weekly(c);
        } catch (Exception e) {
            CrashLog.save(c, e);
        }
        try {
            Backup.autoMaybe(c);
        } catch (Exception e) {
            CrashLog.save(c, e);
        }
        SharedPreferences p = c.getSharedPreferences("tac_sad", MODE_PRIVATE);
        long seen = p.getLong("carpool_seen", 0), max = seen;
        JSONObject days = new JSONObject(json).optJSONObject("days");
        if (days == null) return;
        List<String> lines = new ArrayList<>();
        for (Iterator<String> it = days.keys(); it.hasNext(); ) {
            JSONObject day = days.optJSONObject(it.next());
            JSONObject maj = day == null ? null : day.optJSONObject("maj");
            if (maj == null) continue;
            long at = maj.optLong("at");
            if (at > seen && !myId.equals(maj.optString("by"))) {
                lines.add(maj.optString("txt"));
                if (at > max) max = at;
            }
        }
        if (lines.isEmpty()) return;
        p.edit().putLong("carpool_seen", max).apply();
        notify(c, lines);
    }

    private static String ymdOf(Calendar k) {
        return String.format(Locale.FRANCE, "%04d-%02d-%02d", k.get(Calendar.YEAR), k.get(Calendar.MONTH) + 1, k.get(Calendar.DAY_OF_MONTH));
    }

    /**
     * Le soir (19 h – 23 h), une fois par jour, pour le lendemain (jour de semaine) :
     * rappel à celui qui s'est engagé, ou alerte s'il n'y a personne.
     */
    private static void evening(Context c, JSONObject d, String myId) {
        Calendar now = Calendar.getInstance();
        int hr = now.get(Calendar.HOUR_OF_DAY);
        if (hr < 19 || hr >= 23) return;
        SharedPreferences p = c.getSharedPreferences("tac_sad", MODE_PRIVATE);
        String today = ymdOf(now);
        if (today.equals(p.getString("carpool_eve", ""))) return;
        if ("0".equals(p.getString("carpool_eve_on", "1"))) return;
        Calendar t = (Calendar) now.clone();
        t.add(Calendar.DAY_OF_MONTH, 1);
        int dow = t.get(Calendar.DAY_OF_WEEK);
        p.edit().putString("carpool_eve", today).apply();
        if (dow == Calendar.SATURDAY || dow == Calendar.SUNDAY) return;
        String k = ymdOf(t);
        JSONObject days = d.optJSONObject("days");
        JSONObject day = days == null ? null : days.optJSONObject(k);
        if (day == null) day = new JSONObject();
        if (day.optBoolean("off")) return;   // bus, pas d'école, personne à chercher
        String h = PickupAlarm.hour(c, d, day, k, t);
        if (h == null || h.isEmpty()) return;
        String qui = day.optString("qui", ""), kids = Perso.covKids(c);
        String lib = new SimpleDateFormat("EEEE d", Locale.FRANCE).format(t.getTime());
        String msg;
        if (!qui.isEmpty() && qui.equals(myId)) msg = "🚗 Demain (" + lib + "), c'est toi qui récupères " + kids + " à " + h.replace(":", "h") + ".";
        else if (qui.isEmpty() || "null".equals(qui)) msg = "❓ Personne n'est prévu pour récupérer " + kids + " demain (" + lib + ") à " + h.replace(":", "h") + ". Qui y va ?";
        else return;
        post(c, NOTIF_ID + 1, qui.isEmpty() || "null".equals(qui) ? "Covoiturage de demain : personne" : "Rappel covoiturage", msg);
    }

    /** Le dimanche à partir de 18 h, une fois : la semaine à venir (cantine, bus, covoiturage). */
    private static void weekly(Context c) throws Exception {
        Calendar now = Calendar.getInstance();
        if (now.get(Calendar.DAY_OF_WEEK) != Calendar.SUNDAY || now.get(Calendar.HOUR_OF_DAY) < 18) return;
        SharedPreferences p = c.getSharedPreferences("tac_sad", MODE_PRIVATE);
        String today = ymdOf(now);
        if (today.equals(p.getString("week_summary", "")) || "0".equals(p.getString("week_summary_on", "1"))) return;
        p.edit().putString("week_summary", today).apply();
        JSONObject w = new JSONObject(p.getString("widget_cal", "{}"));
        JSONObject cant = w.optJSONObject("cantine"), bus = w.optJSONObject("bus"), cov = w.optJSONObject("covoit");
        List<String> lines = new ArrayList<>();
        Calendar t = (Calendar) now.clone();
        SimpleDateFormat lib = new SimpleDateFormat("EEE d", Locale.FRANCE);
        for (int i = 1; i <= 5; i++) {
            t.add(Calendar.DAY_OF_MONTH, 1);
            String k = ymdOf(t);
            StringBuilder b = new StringBuilder();
            if (Holidays.noSchool(c, k)) {
                lines.add(lib.format(t.getTime()) + " : 🏖️ pas d'école");
                continue;
            }
            JSONObject cd = cant == null ? null : cant.optJSONObject(k);
            if (cd != null && cd.length() > 0) {
                StringBuilder cs = new StringBuilder();
                for (Iterator<String> it = cd.keys(); it.hasNext(); ) {
                    String who = it.next(), v = cd.optString(who);
                    cs.append(cs.length() == 0 ? "" : ", ").append(who).append(v.equals("ok") ? " ✅" : v.equals("wait") ? " ⏳" : v.equals("abs") ? " ❌" : " —");
                }
                b.append("🍽️ ").append(cs);
            } else if (t.get(Calendar.DAY_OF_WEEK) == Calendar.WEDNESDAY) b.append("🍽️ pas de cantine");
            JSONObject bd = bus == null ? null : bus.optJSONObject(k);
            if (bd != null) b.append(b.length() == 0 ? "" : " · ").append("🚌 ").append(bd.optString("aller", "").replace(":", "h"))
                    .append("ok".equals(bd.optString("st")) ? " ✅" : "wait".equals(bd.optString("st")) ? " ⏳" : " ❌");
            String cv = cov == null ? null : cov.optString(k, null);
            if (cv != null) b.append(b.length() == 0 ? "" : " · ").append("🚗 ").append("?".equals(cv) ? "personne ⚠️" : cv);
            lines.add(lib.format(t.getTime()) + " : " + (b.length() == 0 ? "rien de prévu" : b));
        }
        post(c, NOTIF_ID + 2, "Ta semaine (" + Perso.covKids(c) + ")", String.join("\n", lines));
    }

    private static void post(Context c, int id, String title, String text) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        nm.createNotificationChannel(new NotificationChannel(CANAL, "Covoiturage", NotificationManager.IMPORTANCE_DEFAULT));
        PendingIntent pi = PendingIntent.getActivity(c, 7 + id - NOTIF_ID, new Intent(c, MainActivity.class).putExtra("page", id == NOTIF_ID + 2 ? "home" : "covoit"),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        try {
            nm.notify(id, new Notification.Builder(c, CANAL).setSmallIcon(R.drawable.ic_notif).setContentTitle(title)
                    .setContentText(text.split("\n")[0]).setStyle(new Notification.BigTextStyle().bigText(text)).setContentIntent(pi).setAutoCancel(true).build());
        } catch (SecurityException ignored) {
        }
    }

    private static void notify(Context c, List<String> lines) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        nm.createNotificationChannel(new NotificationChannel(CANAL, "Covoiturage", NotificationManager.IMPORTANCE_DEFAULT));
        Intent open = new Intent(c, MainActivity.class).putExtra("page", "covoit");
        PendingIntent pi = PendingIntent.getActivity(c, 7, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String text = String.join("\n", lines);
        Notification n = new Notification.Builder(c, CANAL)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle("Covoiturage pour " + Perso.covKids(c))
                .setContentText(lines.size() == 1 ? lines.get(0) : lines.size() + " changements")
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build();
        nm.notify(NOTIF_ID, n);
    }
}
