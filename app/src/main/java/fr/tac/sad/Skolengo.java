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

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * Skolengo (lecture seule) : emploi du temps de l'enfant et cours annulés (professeur absent).
 * Même connexion que l'application mobile Skolengo : OpenID Connect propre à l'établissement, puis l'API
 * « bff-sko-app » (non officielle, documentée par le projet libre scolengo-api).
 * Les jetons sont chiffrés par Android (Vault) ; le mot de passe n'est jamais vu par l'appli.
 */
public class Skolengo extends JobService {

    static final String BASE = "https://api.skolengo.com/api/v1/bff-sko-app";
    // identifiants publics de l'application mobile Skolengo (mêmes valeurs que scolengo-api)
    static final String CLIENT_ID = new String(Base64.decode("U2tvQXBwLlByb2QuMGQzNDkyMTctOWE0ZS00MWVjLTlhZjktZGY5ZTY5ZTA5NDk0", 0), StandardCharsets.UTF_8);
    static final String CLIENT_SECRET = new String(Base64.decode("N2NiNGQ5YTgtMjU4MC00MDQxLTlhZTgtZDU4MDM4NjkxODNm", 0), StandardCharsets.UTF_8);
    static final String REDIRECT = "skoapp-prod://sign-in-callback";
    static final String SECRET = "skolengo";
    private static final String CANAL = "skolengo";
    private static final int JOB_ID = 93, NOTIF_ID = 4300;

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("tac_sad", Context.MODE_PRIVATE);
    }

    static JSONObject state(Context c) {
        try {
            String s = Vault.getSecret(c, SECRET);
            return s == null ? null : new JSONObject(s);
        } catch (Exception e) {
            return null;
        }
    }

    static void save(Context c, JSONObject st) {
        Vault.putSecret(c, SECRET, st.toString());
    }

    static void forget(Context c) {
        Vault.removeSecret(c, SECRET);
        prefs(c).edit().remove("sko_lessons").remove("sko_seen").remove("sko_at").remove("sko_err").apply();
        try {
            ((JobScheduler) c.getSystemService(JOB_SCHEDULER_SERVICE)).cancel(JOB_ID);
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------------------------------ HTTP

    private static String read(HttpURLConnection h) throws IOException {
        InputStream in;
        try {
            in = h.getInputStream();
        } catch (IOException e) {
            in = h.getErrorStream();
            if (in == null) throw e;
        }
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        int n;
        try (InputStream i = in) {
            while ((n = i.read(b)) > 0 && o.size() < 5_000_000) o.write(b, 0, n);
        }
        return new String(o.toByteArray(), StandardCharsets.UTF_8);
    }

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(20000);
        h.setReadTimeout(30000);
        h.setRequestProperty("Accept", "application/vnd.api+json, application/json");
        return h;
    }

    static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    /** Recherche d'établissements (sans connexion). */
    static String searchSchools(String text) {
        JSONObject r = new JSONObject();
        try {
            HttpURLConnection h = open(BASE + "/schools?page%5Blimit%5D=15&page%5Boffset%5D=0&filter%5Btext%5D=" + enc(text));
            int code = h.getResponseCode();
            String body = read(h);
            if (code != 200) throw new IOException("Skolengo a répondu " + code);
            JSONArray data = new JSONObject(body).optJSONArray("data"), out = new JSONArray();
            if (data != null) for (int i = 0; i < data.length(); i++) {
                JSONObject d = data.getJSONObject(i), a = d.optJSONObject("attributes");
                if (a == null) continue;
                out.put(new JSONObject().put("id", d.optString("id")).put("name", a.optString("name")).put("city", a.optString("city"))
                        .put("zipCode", a.optString("zipCode")).put("emsCode", a.optString("emsCode")).put("wellKnown", a.optString("emsOIDCWellKnownUrl")));
            }
            r.put("ok", true).put("schools", out);
        } catch (Exception e) {
            err(r, e);
        }
        return r.toString();
    }

    /** Adresses OpenID Connect de l'établissement. */
    static JSONObject discovery(String wellKnown) throws Exception {
        HttpURLConnection h = open(wellKnown);
        int code = h.getResponseCode();
        String body = read(h);
        if (code != 200) throw new IOException("configuration de connexion introuvable (" + code + ")");
        return new JSONObject(body);
    }

    static String authUrl(JSONObject disco) {
        return disco.optString("authorization_endpoint") + "?response_type=code&scope=openid&client_id=" + enc(CLIENT_ID) + "&redirect_uri=" + enc(REDIRECT);
    }

    private static JSONObject tokenRequest(String endpoint, String form) throws Exception {
        HttpURLConnection h = open(endpoint);
        h.setRequestMethod("POST");
        h.setDoOutput(true);
        h.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        String basic = Base64.encodeToString((enc(CLIENT_ID) + ":" + enc(CLIENT_SECRET)).getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
        h.setRequestProperty("Authorization", "Basic " + basic);
        byte[] b = form.getBytes(StandardCharsets.UTF_8);
        try (OutputStream o = h.getOutputStream()) {
            o.write(b);
        }
        int code = h.getResponseCode();
        String body = read(h);
        JSONObject j;
        try {
            j = new JSONObject(body);
        } catch (Exception e) {
            j = new JSONObject();
        }
        if (code != 200 || !j.has("access_token")) {
            String why = j.optString("error", "");
            if ("invalid_grant".equals(why)) throw new IOException("RECONNEXION");
            throw new IOException("connexion refusée par l'ENT (" + code + (why.isEmpty() ? "" : ", " + why) + ")");
        }
        return j;
    }

    private static void putTokens(JSONObject st, JSONObject t) throws Exception {
        JSONObject tok = st.optJSONObject("tokens") == null ? new JSONObject() : st.optJSONObject("tokens");
        tok.put("access", t.optString("access_token"));
        if (t.has("refresh_token")) tok.put("refresh", t.optString("refresh_token"));
        if (t.has("id_token")) tok.put("id", t.optString("id_token"));
        tok.put("exp", System.currentTimeMillis() + t.optLong("expires_in", 3600) * 1000L);
        st.put("tokens", tok);
        String idt = tok.optString("id", "");
        if (!idt.isEmpty() && !st.has("sub")) {
            String[] p = idt.split("\\.");
            if (p.length > 1) st.put("sub", new JSONObject(new String(Base64.decode(p[1], Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING), StandardCharsets.UTF_8)).optString("sub"));
        }
    }

    /** Fin de la connexion : échange du code contre les jetons, puis lecture du compte et des enfants. */
    static String finishLogin(Context c, String schoolJson, String code) {
        JSONObject r = new JSONObject();
        try {
            JSONObject school = new JSONObject(schoolJson);
            JSONObject disco = discovery(school.optString("wellKnown"));
            school.put("tokenEndpoint", disco.optString("token_endpoint"));
            JSONObject st = new JSONObject().put("school", school);
            putTokens(st, tokenRequest(school.optString("tokenEndpoint"),
                    "grant_type=authorization_code&code=" + enc(code) + "&redirect_uri=" + enc(REDIRECT)));
            save(c, st);
            JSONArray kids = students(c, st);
            st.put("students", kids);
            String want = Perso.get(c).optString("busKid", "").toLowerCase(Locale.ROOT);
            JSONObject pick = kids.length() > 0 ? kids.getJSONObject(0) : null;
            for (int i = 0; i < kids.length(); i++)
                if (!want.isEmpty() && kids.getJSONObject(i).optString("firstName").toLowerCase(Locale.ROOT).startsWith(want)) pick = kids.getJSONObject(i);
            if (pick != null) st.put("student", pick);
            else st.put("student", new JSONObject().put("id", st.optString("sub")).put("firstName", "moi"));
            save(c, st);
            prefs(c).edit().remove("sko_seen").remove("sko_err").remove("sko_relog_told").apply();
            schedule(c);
            try {
                check(c, false);   // première lecture : les annulations déjà connues ne déclenchent pas de notification
            } catch (Exception ignored) {
            }
            r.put("ok", true);
        } catch (Exception e) {
            err(r, e);
        }
        return r.toString();
    }

    private static String access(Context c, JSONObject st) throws Exception {
        JSONObject tok = st.optJSONObject("tokens");
        if (tok == null) throw new IOException("RECONNEXION");
        if (System.currentTimeMillis() > tok.optLong("exp") - 5 * 60_000L) {
            String rt = tok.optString("refresh", "");
            if (rt.isEmpty()) throw new IOException("RECONNEXION");
            putTokens(st, tokenRequest(st.getJSONObject("school").optString("tokenEndpoint"), "grant_type=refresh_token&refresh_token=" + enc(rt)));
            save(c, st);
        }
        return st.getJSONObject("tokens").optString("access");
    }

    private static JSONObject api(Context c, JSONObject st, String path) throws Exception {
        for (int attempt = 0; attempt < 2; attempt++) {
            HttpURLConnection h = open(BASE + path);
            h.setRequestProperty("Authorization", "Bearer " + access(c, st));
            JSONObject school = st.getJSONObject("school");
            h.setRequestProperty("X-Skolengo-Date-Format", "utc");
            h.setRequestProperty("X-Skolengo-School-Id", school.optString("id"));
            h.setRequestProperty("X-Skolengo-Ems-Code", school.optString("emsCode"));
            int code = h.getResponseCode();
            String body = read(h);
            if (code == 401 && attempt == 0) {   // jeton périmé : on force le rafraîchissement
                st.getJSONObject("tokens").put("exp", 0);
                continue;
            }
            if (code != 200) {
                String detail = "";
                try {
                    JSONArray es = new JSONObject(body).optJSONArray("errors");
                    if (es != null && es.length() > 0) detail = " : " + es.getJSONObject(0).optString("title", es.getJSONObject(0).optString("detail"));
                } catch (Exception ignored) {
                }
                throw new IOException("Skolengo a répondu " + code + detail);
            }
            return new JSONObject(body);
        }
        throw new IOException("RECONNEXION");
    }

    static JSONArray students(Context c, JSONObject st) throws Exception {
        JSONObject r = api(c, st, "/users-info/" + enc(st.optString("sub")) + "?include=students,school");
        JSONArray out = new JSONArray(), inc = r.optJSONArray("included");
        if (inc != null) for (int i = 0; i < inc.length(); i++) {
            JSONObject d = inc.getJSONObject(i);
            String t = d.optString("type");
            if (!t.toLowerCase(Locale.ROOT).contains("student")) continue;
            JSONObject a = d.optJSONObject("attributes");
            out.put(new JSONObject().put("id", d.optString("id")).put("firstName", a == null ? "" : a.optString("firstName"))
                    .put("lastName", a == null ? "" : a.optString("lastName")).put("className", a == null ? "" : a.optString("className")));
        }
        return out;
    }

    // ------------------------------------------------------------------ emploi du temps et annulations

    private static String ymd(Calendar k) {
        return String.format(Locale.FRANCE, "%04d-%02d-%02d", k.get(Calendar.YEAR), k.get(Calendar.MONTH) + 1, k.get(Calendar.DAY_OF_MONTH));
    }

    private static Date iso(String s) {
        try {
            String t = s.replace("Z", "+0000").replaceAll("([+-]\\d\\d):(\\d\\d)$", "$1$2");
            if (t.matches(".*T\\d\\d:\\d\\d:\\d\\d\\.\\d+.*")) t = t.replaceAll("\\.\\d+", "");
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.ROOT);
            return f.parse(t);
        } catch (Exception e) {
            return null;
        }
    }

    /** Lit les 14 prochains jours ; enregistre les cours ; prévient des nouvelles annulations (si tell). */
    static synchronized List<String> check(Context c, boolean tell) throws Exception {
        JSONObject st = state(c);
        if (st == null) return new ArrayList<>();
        String sid = st.optJSONObject("student") == null ? st.optString("sub") : st.getJSONObject("student").optString("id");
        Calendar from = Calendar.getInstance(), to = Calendar.getInstance();
        to.add(Calendar.DAY_OF_MONTH, 14);
        Map<String, JSONObject> inc = new HashMap<>();
        List<JSONObject> lessons = new ArrayList<>();
        for (int off = 0; off < 400; off += 50) {
            JSONObject r = api(c, st, "/agendas?include=lessons,lessons.subject,lessons.teachers"
                    + "&filter%5Bstudent.id%5D=" + enc(sid)
                    + "&filter%5Bdate%5D%5BGE%5D=" + ymd(from) + "&filter%5Bdate%5D%5BLE%5D=" + ymd(to)
                    + "&page%5Blimit%5D=50&page%5Boffset%5D=" + off);
            JSONArray in = r.optJSONArray("included");
            if (in != null) for (int i = 0; i < in.length(); i++) {
                JSONObject d = in.getJSONObject(i);
                inc.put(d.optString("type") + "/" + d.optString("id"), d);
                if ("lesson".equalsIgnoreCase(d.optString("type"))) lessons.add(d);
            }
            JSONArray data = r.optJSONArray("data");
            if (data == null || data.length() < 50) break;
        }
        SimpleDateFormat hm = new SimpleDateFormat("HH:mm", Locale.FRANCE), day = new SimpleDateFormat("yyyy-MM-dd", Locale.FRANCE);
        TimeZone paris = TimeZone.getTimeZone("Europe/Paris");
        hm.setTimeZone(paris);
        day.setTimeZone(paris);
        JSONArray out = new JSONArray();
        for (JSONObject l : lessons) {
            JSONObject a = l.optJSONObject("attributes");
            if (a == null) continue;
            Date s = iso(a.optString("startDateTime")), e = iso(a.optString("endDateTime"));
            if (s == null) continue;
            String subj = a.optString("title", "");
            JSONObject rel = l.optJSONObject("relationships");
            if (rel != null && rel.optJSONObject("subject") != null && rel.getJSONObject("subject").optJSONObject("data") != null) {
                JSONObject sd = rel.getJSONObject("subject").getJSONObject("data");
                JSONObject sj = inc.get(sd.optString("type") + "/" + sd.optString("id"));
                if (sj != null && sj.optJSONObject("attributes") != null) subj = sj.getJSONObject("attributes").optString("label", subj);
            }
            String teacher = "";
            if (rel != null && rel.optJSONObject("teachers") != null && rel.getJSONObject("teachers").optJSONArray("data") != null) {
                JSONArray ts = rel.getJSONObject("teachers").getJSONArray("data");
                for (int i = 0; i < ts.length(); i++) {
                    JSONObject tj = inc.get(ts.getJSONObject(i).optString("type") + "/" + ts.getJSONObject(i).optString("id"));
                    if (tj == null || tj.optJSONObject("attributes") == null) continue;
                    JSONObject ta = tj.getJSONObject("attributes");
                    teacher += (teacher.isEmpty() ? "" : ", ") + (ta.optString("title", "") + " " + ta.optString("lastName", "")).trim();
                }
            }
            out.put(new JSONObject().put("id", l.optString("id")).put("d", day.format(s)).put("s", hm.format(s)).put("e", e == null ? "" : hm.format(e))
                    .put("t", subj).put("p", teacher).put("x", a.optBoolean("canceled", false)).put("lieu", a.optString("location", "")));
        }
        // nouvelles annulations
        JSONObject seen;
        try {
            seen = new JSONObject(prefs(c).getString("sko_seen", "{}"));
        } catch (Exception ex) {
            seen = new JSONObject();
        }
        boolean first = !prefs(c).contains("sko_seen");
        List<String> news = new ArrayList<>();
        JSONObject now = new JSONObject();
        SimpleDateFormat lib = new SimpleDateFormat("EEEE d MMMM", Locale.FRANCE);
        lib.setTimeZone(paris);
        for (int i = 0; i < out.length(); i++) {
            JSONObject l = out.getJSONObject(i);
            if (!l.optBoolean("x")) continue;
            String k = l.optString("id") + "@" + l.optString("d") + l.optString("s");
            now.put(k, true);
            if (!seen.has(k) && !first) {
                Date d = day.parse(l.optString("d"));
                news.add("🧑‍🏫 " + l.optString("t") + " annulé " + lib.format(d) + " " + l.optString("s").replace(":", "h")
                        + (l.optString("e").isEmpty() ? "" : "-" + l.optString("e").replace(":", "h")) + (l.optString("p").isEmpty() ? "" : " (" + l.optString("p") + ")"));
            }
        }
        prefs(c).edit().putString("sko_lessons", out.toString()).putString("sko_seen", now.toString())
                .putLong("sko_at", System.currentTimeMillis()).remove("sko_err").apply();
        if (tell && !news.isEmpty() && !"false".equals(prefs(c).getString("sko_notif", null))) notify(c, news);
        return news;
    }

    private static void notify(Context c, List<String> lines) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        nm.createNotificationChannel(new NotificationChannel(CANAL, "Cours annulés (Skolengo)", NotificationManager.IMPORTANCE_HIGH));
        PendingIntent pi = PendingIntent.getActivity(c, 11, new Intent(c, MainActivity.class).putExtra("page", "edt").addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String kid = Perso.get(c).optString("busKid", "");
        try {
            nm.notify(NOTIF_ID, new Notification.Builder(c, CANAL)
                    .setSmallIcon(R.drawable.ic_notif)
                    .setContentTitle(lines.size() == 1 ? "Professeur absent" + (kid.isEmpty() ? "" : " — " + kid) : lines.size() + " cours annulés" + (kid.isEmpty() ? "" : " — " + kid))
                    .setContentText(lines.get(0))
                    .setStyle(new Notification.BigTextStyle().bigText(String.join("\n", lines)))
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .build());
        } catch (SecurityException ignored) {
        }
    }

    private static void err(JSONObject r, Exception e) {
        try {
            String m = e.getMessage();
            if ("RECONNEXION".equals(m)) m = "la connexion à Skolengo a expiré : reconnecte-toi (Réglages › Skolengo)";
            else if (e instanceof java.net.UnknownHostException) m = "Skolengo injoignable (connexion internet ?)";
            r.put("ok", false).put("erreur", m == null ? e.getClass().getSimpleName() : m);
        } catch (Exception ignored) {
        }
    }

    static String checkNow(Context c) {
        JSONObject r = new JSONObject();
        try {
            List<String> n = check(c, true);
            r.put("ok", true).put("nouveaux", new JSONArray(n));
        } catch (Exception e) {
            err(r, e);
            prefs(c).edit().putString("sko_err", r.optString("erreur")).apply();
        }
        return r.toString();
    }

    // ------------------------------------------------------------------ tâche de fond

    static void schedule(Context c) {
        try {
            JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js == null || js.getPendingJob(JOB_ID) != null) return;
            js.schedule(new JobInfo.Builder(JOB_ID, new ComponentName(c, Skolengo.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPeriodic(30 * 60 * 1000L)
                    .setPersisted(true)
                    .build());
        } catch (Throwable t) {
            CrashLog.save(c, t);
        }
    }

    @Override
    public boolean onStartJob(final JobParameters params) {
        final Context c = getApplicationContext();
        CrashLog.install(c);
        if (state(c) == null) return false;
        new Thread(() -> {
            try {
                check(c, true);
            } catch (Exception e) {
                if ("RECONNEXION".equals(e.getMessage()) && !prefs(c).getBoolean("sko_relog_told", false)) {
                    List<String> l = new ArrayList<>();
                    l.add("La connexion à Skolengo a expiré : reconnecte-toi dans Réglages › Skolengo pour continuer à être prévenu des absences.");
                    notify(c, l);
                    prefs(c).edit().putBoolean("sko_relog_told", true).apply();
                }
                prefs(c).edit().putString("sko_err", e.getMessage()).apply();
            }
            jobFinished(params, false);
        }).start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return true;
    }
}
