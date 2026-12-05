package fr.tac.sad;

import android.content.Context;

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
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Version administrateur : création d'un compte utilisateur sur le Synology (API Web de DSM),
 * ajouté au groupe qui a accès au dossier du covoiturage.
 *
 * Principe (simple et sûr) : l'administrateur crée UNE FOIS dans DSM un groupe (ex. « covoiturage ») qui a
 * Lecture/Écriture sur le dossier partagé du covoiturage et le droit WebDAV, et rien d'autre. L'appli crée
 * ensuite chaque utilisateur et le met dans ce groupe : il n'a accès qu'à ce dossier.
 * Les identifiants administrateur DSM sont demandés à chaque fois et ne sont jamais enregistrés.
 */
final class SynoAdmin {
    private SynoAdmin() {
    }

    private static class Session {
        String base, sid, token, authPath = "entry.cgi";
        int authVersion = 6, authMax = 6;
        final Map<String, String> cookies = new LinkedHashMap<>();
        SynoNoise noise;
    }

    /** Réponse HTTP autre que 200 (avec l'en-tête d'authentification éventuel, pour le diagnostic). */
    private static class HttpErr extends IOException {
        final int code;
        final String auth;

        HttpErr(int code, String auth) {
            super("le Synology a répondu " + code);
            this.code = code;
            this.auth = auth == null ? "" : auth;
        }
    }

    private static String enc(Object v) {
        try {
            return URLEncoder.encode(String.valueOf(v), "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    /** Valeur au format JSON attendu par DSM (chaînes entre guillemets). */
    private static String js(String s) {
        return JSONObject.quote(s);
    }

    private static JSONObject call(Context c, Session s, Map<String, String> p) throws Exception {
        return call(c, s, p, "entry.cgi");
    }

    private static JSONObject call(Context c, Session s, Map<String, String> p, String path) throws Exception {
        StringBuilder body = new StringBuilder();
        for (Map.Entry<String, String> e : p.entrySet()) body.append(body.length() == 0 ? "" : "&").append(enc(e.getKey())).append('=').append(enc(e.getValue()));
        if (s.sid != null) body.append("&_sid=").append(enc(s.sid));
        if (s.token != null) body.append("&SynoToken=").append(enc(s.token));
        HttpURLConnection h = (HttpURLConnection) new URL(s.base + "webapi/" + path).openConnection();
        Tls.apply(c, h);
        h.setConnectTimeout(20000);
        h.setReadTimeout(30000);
        h.setRequestMethod("POST");
        h.setDoOutput(true);
        h.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
        if (s.token != null) h.setRequestProperty("X-SYNO-TOKEN", s.token);
        if (s.noise != null && s.noise.ready()) h.setRequestProperty("X-SYNO-HASH", s.noise.requestHash());
        if (s.sid != null && !s.cookies.containsKey("id")) s.cookies.put("id", s.sid);
        if (!s.cookies.isEmpty()) {
            StringBuilder ck = new StringBuilder();
            for (Map.Entry<String, String> e : s.cookies.entrySet()) ck.append(ck.length() == 0 ? "" : "; ").append(e.getKey()).append('=').append(e.getValue());
            h.setRequestProperty("Cookie", ck.toString());
        }
        byte[] b = body.toString().getBytes(StandardCharsets.UTF_8);
        h.setFixedLengthStreamingMode(b.length);
        try (OutputStream o = h.getOutputStream()) {
            o.write(b);
        }
        int code = h.getResponseCode();
        java.util.List<String> set = h.getHeaderFields().get("Set-Cookie");
        if (set == null) set = h.getHeaderFields().get("set-cookie");
        if (set != null) for (String sc : set) {
            String kv = sc.split(";", 2)[0];
            int eq = kv.indexOf('=');
            if (eq > 0) s.cookies.put(kv.substring(0, eq).trim(), kv.substring(eq + 1).trim());
        }
        if (code != 200) {
            String auth = h.getHeaderField("WWW-Authenticate");
            h.disconnect();
            throw new HttpErr(code, auth);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream in = h.getInputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0 && out.size() < 1_000_000) out.write(buf, 0, n);
        }
        h.disconnect();
        String txt = new String(out.toByteArray(), StandardCharsets.UTF_8).trim();
        return txt.startsWith("{") ? new JSONObject(txt) : new JSONObject();
    }

    private static int err(JSONObject r) {
        JSONObject e = r.optJSONObject("error");
        return e == null ? -1 : e.optInt("code", -1);
    }

    private static Map<String, String> m(String... kv) {
        Map<String, String> p = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) p.put(kv[i], kv[i + 1]);
        return p;
    }

    /** Interroge SYNO.API.Info : vérifie que l'adresse est bien DSM et trouve le bon chemin de l'API de connexion. */
    private static void discover(Context c, Session s) throws Exception {
        JSONObject r = call(c, s, m("api", "SYNO.API.Info", "version", "1", "method", "query", "query", "SYNO.API.Auth"), "query.cgi");
        JSONObject a = r.optJSONObject("data") == null ? null : r.optJSONObject("data").optJSONObject("SYNO.API.Auth");
        if (a == null) return;
        String path = a.optString("path", "");
        if (!path.isEmpty()) s.authPath = path;
        int max = a.optInt("maxVersion", 6);
        s.authMax = max;
        log("✅ DSM répond à " + s.base + " (connexion : " + s.authPath + ", versions " + a.optInt("minVersion", 1) + " à " + max + ")");
        s.authVersion = Math.max(a.optInt("minVersion", 1), Math.min(max, 6));
    }

    /** Journal détaillé de l'étape en cours (test de connexion), ou null. */
    private static final ThreadLocal<java.util.List<String>> LOG = new ThreadLocal<>();

    private static void log(String line) {
        java.util.List<String> l = LOG.get();
        if (l != null) l.add(line);
    }

    /** Dernière adresse essayée (pour proposer de faire confiance au bon certificat). */
    private static volatile String tried;

    private static Session login(Context c, String base, String admin, String pwd, String otp) throws Exception {
        Session s = new Session();
        tried = null;
        s.base = base.endsWith("/") ? base : base + "/";
        try {
            discover(c, s);
        } catch (HttpErr e) {
            // 401/403/404 : ce n'est pas DSM qui répond à cette adresse (souvent le serveur WebDAV, port 5005/5006)
            URL u = new URL(s.base);
            int port = u.getPort() > 0 ? u.getPort() : 443;
            if (port != 5001 && open(u.getHost(), 5001)) {
                Session t = new Session();
                t.base = "https://" + u.getHost() + ":5001/";
                tried = t.base;
                try {
                    discover(c, t);
                    s = t;   // DSM trouvé sur le port 5001 : on continue avec
                    log("ℹ️ L'adresse indiquée n'est pas DSM (code " + e.code + ") : DSM trouvé sur le port 5001");
                } catch (HttpErr ignored) {
                    throw notDsm(e, port);
                }
            } else throw notDsm(e, port);
        }
        // DSM 7.2+ : poignée de main Noise (ik_message), sans laquelle la session n'a pas tous les droits (erreur 105)
        JSONObject r = null;
        if (s.authMax >= 7) {
            try {
                call(c, s, m("api", "SYNO.API.Auth.UIConfig", "method", "get", "version", "1"), "entry.cgi/SYNO.API.Auth.UIConfig");
                String ssid = s.cookies.get("_SSID");
                if (ssid != null) {
                    SynoNoise nz = new SynoNoise();
                    String ik = nz.start(SynoNoise.unb64(ssid), ("{\"time\": " + (System.currentTimeMillis() / 1000) + "}").getBytes(StandardCharsets.UTF_8));
                    Map<String, String> p = m("api", "SYNO.API.Auth", "version", "7", "method", "login", "enable_syno_token", "yes", "client", "browser",
                            "ik_message", ik, "account", admin, "passwd", pwd, "logintype", "local", "rememberme", "0", "session", "webui", "format", "cookie");
                    if (otp != null && !otp.trim().isEmpty()) p.put("otp_code", otp.trim());
                    r = call(c, s, p, s.authPath);
                    JSONObject d = r.optJSONObject("data");
                    if (r.optBoolean("success") && d != null && d.has("ik_message")) {
                        nz.finish(d.optString("ik_message"));
                        s.noise = nz;
                        s.authVersion = 7;
                        log("✅ Connexion sécurisée DSM 7.2 (Noise) établie");
                    } else if (r.optBoolean("success")) {
                        s.authVersion = 7;
                        log("ℹ️ Connexion version 7 acceptée, sans réponse Noise du serveur");
                    } else if (err(r) < 400 || err(r) > 410) {   // échec technique : on retente en connexion classique
                        log("⚠️ Connexion version 7 refusée (code " + err(r) + ") : essai en connexion classique");
                        r = null;
                    }
                } else log("ℹ️ Pas de clé Noise fournie par DSM (cookie _SSID absent) : connexion classique");
            } catch (HttpErr | org.json.JSONException | IllegalArgumentException | SecurityException e) {
                log("⚠️ Connexion sécurisée impossible (" + e.getMessage() + ") : essai en connexion classique");
                r = null;
            }
            if (r == null) {   // nouvelle session propre
                Session t = new Session();
                t.base = s.base;
                t.authPath = s.authPath;
                t.authVersion = s.authVersion;
                t.authMax = s.authMax;
                s = t;
            }
        }
        if (r == null) {
            Map<String, String> p = m("api", "SYNO.API.Auth", "version", String.valueOf(s.authVersion), "method", "login", "account", admin, "passwd", pwd,
                    "session", "webui", "format", "sid");
            if (s.authVersion >= 6) p.put("enable_syno_token", "yes");
            if (otp != null && !otp.trim().isEmpty()) p.put("otp_code", otp.trim());
            r = call(c, s, p, s.authPath);
            if (r.optBoolean("success")) log("✅ Connexion classique (version " + s.authVersion + ") acceptée");
        }
        if (!r.optBoolean("success")) {
            switch (err(r)) {
                case 400: throw new IOException("identifiant ou mot de passe administrateur refusé");
                case 401: throw new IOException("compte administrateur désactivé");
                case 402: throw new IOException("ce compte n'a pas le droit de se connecter");
                case 403: throw new IOException("la validation en 2 étapes est activée : saisis le code de vérification");
                case 404: throw new IOException("code de validation en 2 étapes incorrect");
                case 406: throw new IOException("la validation en 2 étapes est obligatoire sur ce Synology : saisis le code");
                case 407: throw new IOException("adresse IP bloquée par le Synology après trop d'essais (Panneau de configuration › Sécurité › Protection)");
                default: throw new IOException("connexion administrateur refusée (code " + err(r) + ")");
            }
        }
        JSONObject d = r.optJSONObject("data");
        s.sid = d == null ? null : d.optString("sid", null);
        if (s.sid == null || s.sid.isEmpty()) s.sid = s.cookies.get("id");
        s.token = d == null ? null : d.optString("synotoken", null);
        if (s.sid == null) throw new IOException("connexion administrateur incomplète");
        return s;
    }

    private static IOException notDsm(HttpErr e, int port) {
        String why = e.auth.toLowerCase().contains("basic") || port == 5005 || port == 5006
                ? "c'est le serveur WebDAV (celui du covoiturage) qui répond à cette adresse, pas DSM"
                : "ce n'est pas l'interface DSM qui répond à cette adresse (code " + e.code + ")";
        return new IOException(why + ".\n\nIndique l'adresse de DSM, celle que tu ouvres dans le navigateur pour administrer le Synology, "
                + "avec son port HTTPS (5001 par défaut) : par ex. https://192.168.1.10:5001. Le port " + port + " ne convient pas.");
    }

    // ---- session administrateur gardée en mémoire (jamais sur le disque), 15 minutes après la dernière utilisation
    private static final long IDLE = 15 * 60 * 1000L;
    private static Session cached;
    private static String cachedKey, cachedPwd;
    private static long cachedAt;

    private static String key(String dsm, String admin) {
        return (dsm == null ? "" : dsm.trim().replaceAll("/+$", "").toLowerCase(java.util.Locale.ROOT)) + "|" + (admin == null ? "" : admin.trim().toLowerCase(java.util.Locale.ROOT));
    }

    /** Ouvre (ou réutilise) la session administrateur. Sans mot de passe, seule une session encore ouverte convient. */
    private static synchronized Session open(Context c, String dsm, String admin, String pwd, String otp) throws Exception {
        String k = key(dsm, admin);
        boolean noPwd = pwd == null || pwd.isEmpty();
        if (cached != null && k.equals(cachedKey) && System.currentTimeMillis() - cachedAt < IDLE && (noPwd || pwd.equals(cachedPwd))) {
            try {
                JSONObject r = call(c, cached, m("api", "SYNO.Core.User", "version", "1", "method", "list", "offset", "0", "limit", "1", "type", js("local")));
                if (r.optBoolean("success")) {
                    cachedAt = System.currentTimeMillis();
                    lastPwd = cachedPwd;
                    log("ℹ️ Connexion administrateur toujours ouverte (réutilisée)");
                    return cached;
                }
            } catch (Exception ignored) {
            }
        }
        if (cached != null && !k.equals(cachedKey)) logout(c, cached);
        cached = null;
        if (noPwd) throw new IOException("la connexion administrateur a expiré (15 minutes sans utilisation) : saisis de nouveau le mot de passe à l'étape 1");
        Session s = login(c, dsm, admin, pwd, otp);
        cached = s;
        cachedKey = k;
        cachedPwd = pwd;
        cachedAt = System.currentTimeMillis();
        lastPwd = pwd;
        return s;
    }

    private static void release(Context c, Session s) {
        if (s != null && s != cached) logout(c, s);
    }

    static synchronized boolean hasSession(String dsm, String admin) {
        return cached != null && key(dsm, admin).equals(cachedKey) && System.currentTimeMillis() - cachedAt < IDLE;
    }

    static synchronized void forget(Context c) {
        if (cached != null) logout(c, cached);
        cached = null;
        cachedKey = null;
        cachedPwd = null;
    }

    private static void logout(Context c, Session s) {
        try {
            call(c, s, m("api", "SYNO.API.Auth", "version", String.valueOf(s.authVersion), "method", "logout", "session", "webui"), s.authPath);
        } catch (Exception ignored) {
        }
    }

    /** Vérifie l'accès administrateur et que le groupe existe ; renvoie {ok, groupes:[…]}. */
    /** Étape 1 : test de la connexion administrateur, avec un journal détaillé. Ne modifie rien sur le NAS. */
    static String test(Context c, String dsm, String admin, String pwd, String otp) {
        JSONObject res = new JSONObject();
        java.util.List<String> l = new java.util.ArrayList<>();
        LOG.set(l);
        Session s = null;
        try {
            s = open(c, dsm, admin, pwd, otp);
            log("✅ Session ouverte pour « " + admin + " »" + (s.token != null ? " (jeton de sécurité reçu)" : ""));
            try {
                JSONObject r = call(c, s, m("api", "SYNO.DSM.Info", "version", "2", "method", "getinfo"));
                JSONObject d = r.optJSONObject("data");
                if (r.optBoolean("success") && d != null)
                    log("ℹ️ NAS : " + d.optString("model", "?") + ", " + d.optString("version_string", "DSM " + d.optString("version", "?")).replaceFirst("^(?!DSM)", "DSM "));
                else log("⚠️ Infos du NAS non lues (code " + err(r) + ")");
            } catch (Exception e) {
                log("⚠️ Infos du NAS non lues (" + e.getMessage() + ")");
            }
            boolean adminOk = false;
            JSONObject r = call(c, s, m("api", "SYNO.Core.User", "version", "1", "method", "list", "offset", "0", "limit", "1", "type", js("local")));
            if (r.optBoolean("success")) {
                adminOk = true;
                JSONObject d = r.optJSONObject("data");
                log("✅ Droits administrateur confirmés (lecture de la liste des utilisateurs : " + (d == null ? "?" : d.optInt("total", -1)) + " comptes)");
            } else if (err(r) == 105) log("❌ Session sans droits administrateur (code 105) : le compte n'est pas administrateur, ou DSM limite cette connexion");
            else log("⚠️ Lecture des utilisateurs refusée (code " + err(r) + ")");
            res.put("ok", true).put("admin", adminOk).put("dsm", s.base);
        } catch (Exception e) {
            fail(c, res, e, dsm);
            log("❌ " + res.optString("erreur"));
        } finally {
            if (s != null && s == cached) log("ℹ️ Connexion gardée 15 minutes pour les étapes suivantes (en mémoire seulement)");
            LOG.remove();
            try {
                res.put("journal", new JSONArray(l));
            } catch (Exception ignored) {
            }
        }
        return res.toString();
    }

    /** Libellé d'un droit DSM. */
    private static String droit(String code) {
        switch (code) {
            case "rw": return "Lecture/Écriture";
            case "ro": return "Lecture seule";
            case "na": return "Pas d'accès";
            default: return "rien de défini";
        }
    }

    /** Résultat de l'analyse des droits d'un compte sur un dossier. */
    private static final class Analyse {
        String user, share;               // noms exacts sur le NAS (null si introuvable)
        java.util.List<String> groups = new java.util.ArrayList<>();
        java.util.List<String> allGroups = new java.util.ArrayList<>();
        String direct = "-", inherit = "-", eff = "na";   // permissions normales
        boolean unite;                    // autorisations de partage avancées activées
        String advUser = "-", advGroups = "-", advEff = "rw";
        String finalEff = "na";
        JSONArray table = new JSONArray();
    }

    private static String rowRight(JSONObject it) {
        return it.optBoolean("is_deny") ? "na" : it.optBoolean("is_writable") ? "rw" : it.optBoolean("is_readonly") ? "ro" : "-";
    }

    /** Combine des droits selon la règle DSM : Pas d'accès > Lecture/Écriture > Lecture seule. */
    private static String combine(String... rights) {
        boolean rw = false, ro = false;
        for (String r : rights) {
            if ("na".equals(r)) return "na";
            if ("rw".equals(r)) rw = true;
            if ("ro".equals(r)) ro = true;
        }
        return rw ? "rw" : ro ? "ro" : "-";
    }

    private static JSONArray permRows(Context c, Session s, String share, String type, boolean unite) throws Exception {
        JSONObject pr = call(c, s, m("api", "SYNO.Core.Share.Permission", "version", "1", "method", "list", "name", share, "offset", "0", "limit", "1000",
                "action", "enum", "is_unite_permission", String.valueOf(unite), "with_inherit", "true", "user_group_type", type));
        JSONArray items = pr.optJSONObject("data") == null ? null : pr.optJSONObject("data").optJSONArray("items");
        return items == null ? new JSONArray() : items;
    }

    private static JSONObject row(JSONArray items, String name) throws Exception {
        for (int i = 0; i < items.length(); i++) if (items.getJSONObject(i).optString("name").equalsIgnoreCase(name)) return items.getJSONObject(i);
        return null;
    }

    /** Lit le compte, ses groupes, le dossier et les droits (normaux + avancés). Écrit dans le journal. */
    private static Analyse analyse(Context c, Session s, String user, String share, boolean table) throws Exception {
        return analyse(c, s, user, share, table, true);
    }

    private static Analyse analyse(Context c, Session s, String user, String share, boolean table, boolean hint) throws Exception {
        Analyse a = new Analyse();
        JSONObject r = call(c, s, m("api", "SYNO.Core.User", "version", "1", "method", "list", "offset", "0", "limit", "-1", "type", js("local")));
        JSONArray us = r.optJSONObject("data") == null ? null : r.optJSONObject("data").optJSONArray("users");
        if (us != null) for (int i = 0; i < us.length(); i++) {
            String n = us.getJSONObject(i).optString("name");
            if (n.equalsIgnoreCase(user)) a.user = n;
        }
        if (a.user == null) {
            log("❌ Aucun compte « " + user + " » sur le NAS");
            return a;
        }
        log("✅ Compte « " + a.user + " » trouvé");

        // groupes du compte, et liste de tous les groupes
        try {
            JSONObject gl = call(c, s, m("api", "SYNO.Core.Group", "version", "1", "method", "list", "offset", "0", "limit", "-1", "type", js("local")));
            JSONArray gs = gl.optJSONObject("data") == null ? null : gl.optJSONObject("data").optJSONArray("groups");
            if (gs != null) for (int i = 0; i < gs.length(); i++) a.allGroups.add(gs.getJSONObject(i).optString("name"));
        } catch (Exception ignored) {
        }
        try {
            r = call(c, s, m("api", "SYNO.Core.User.Group", "version", "1", "method", "get", "name", a.user));
            collectNames(r.opt("data"), a.groups);
        } catch (Exception ignored) {
        }
        if (a.groups.isEmpty()) for (String g : a.allGroups) {
            try {
                JSONObject mr = call(c, s, m("api", "SYNO.Core.Group.Member", "version", "1", "method", "list", "group", js(g), "offset", "0", "limit", "-1", "ingroup", "true"));
                java.util.List<String> mem = new java.util.ArrayList<>();
                collectNames(mr.opt("data"), mem);
                for (String x : mem) if (x.equalsIgnoreCase(a.user)) a.groups.add(g);
            } catch (Exception ignored) {
            }
        }
        log(a.groups.isEmpty() ? "⚠️ Groupes du compte non lus" : "ℹ️ Groupes : " + android.text.TextUtils.join(", ", a.groups));

        // dossiers partagés (avec l'état des autorisations avancées)
        r = call(c, s, m("api", "SYNO.Core.Share", "version", "1", "method", "list", "shareType", "all", "additional", "[\"unite_permission\"]"));
        JSONArray sh = r.optJSONObject("data") == null ? null : r.optJSONObject("data").optJSONArray("shares");
        java.util.List<String> shares = new java.util.ArrayList<>();
        java.util.Map<String, Boolean> unite = new java.util.HashMap<>();
        if (sh != null) for (int i = 0; i < sh.length(); i++) {
            JSONObject o = sh.getJSONObject(i);
            shares.add(o.optString("name"));
            Object u = o.has("unite_permission") ? o.opt("unite_permission") : o.optJSONObject("additional") != null ? o.optJSONObject("additional").opt("unite_permission") : null;
            unite.put(o.optString("name"), Boolean.TRUE.equals(u) || "true".equals(String.valueOf(u)));
        }
        if (shares.isEmpty()) log("⚠️ Liste des dossiers partagés non lue (code " + err(r) + ")");
        for (String n : shares) if (n.equals(share)) a.share = n;
        if (a.share == null) for (String n : shares) if (n.equalsIgnoreCase(share)) {
            a.share = n;
            log("⚠️ Le dossier s'appelle « " + n + " » sur le NAS, pas « " + share + " » (majuscules) : à corriger dans les réglages du covoiturage");
        }
        if (a.share == null) {
            if (!shares.isEmpty()) log("❌ Aucun dossier partagé « " + share + " ». Dossiers du NAS : " + android.text.TextUtils.join(", ", shares));
            return a;
        }
        if (a.share.equals(share)) log("✅ Dossier partagé « " + share + " » trouvé");

        // droits normaux
        JSONObject it = row(permRows(c, s, a.share, "local_user", false), a.user);
        if (it != null) {
            a.direct = rowRight(it);
            a.inherit = it.optString("inherit", "-");
        }
        a.eff = combine(a.direct, a.inherit);
        if (a.eff.equals("-")) a.eff = "na";
        log((a.eff.equals("rw") ? "✅" : "❌") + " Permissions normales sur « " + a.share + " » : " + droit(a.eff)
                + " (réglé sur le compte : " + droit(a.direct) + " ; venant de ses groupes : " + droit(a.inherit) + ")");

        // autorisations de partage avancées
        a.unite = Boolean.TRUE.equals(unite.get(a.share));
        if (a.unite) {
            JSONObject au = row(permRows(c, s, a.share, "local_user", true), a.user);
            a.advUser = au == null ? "-" : rowRight(au);
            JSONArray gRows = permRows(c, s, a.share, "local_group", true);
            java.util.List<String> gr = new java.util.ArrayList<>();
            StringBuilder detail = new StringBuilder();
            for (String g : a.groups) {
                JSONObject gw = row(gRows, g);
                String v = gw == null ? "-" : rowRight(gw);
                gr.add(v);
                if (!v.equals("-")) detail.append(detail.length() == 0 ? "" : ", ").append(g).append(" : ").append(droit(v));
            }
            a.advGroups = combine(gr.toArray(new String[0]));
            a.advEff = combine(a.advUser, a.advGroups);
            if (a.advEff.equals("-")) a.advEff = "na";
            log((a.advEff.equals("rw") ? "✅" : "❌") + " Autorisations de partage AVANCÉES (activées sur ce dossier) : " + droit(a.advEff)
                    + " (compte : " + droit(a.advUser) + (detail.length() > 0 ? " ; groupes : " + detail : " ; aucun de ses groupes n'est autorisé") + ")");
        } else log("ℹ️ Autorisations de partage avancées : désactivées sur ce dossier");

        a.finalEff = a.unite ? (a.eff.equals("na") || a.advEff.equals("na") ? "na" : a.eff.equals("rw") && a.advEff.equals("rw") ? "rw" : "ro") : a.eff;
        log((a.finalEff.equals("rw") ? "✅" : "❌") + " Droits RÉELS de « " + a.user + " » sur « " + a.share + " » : " + droit(a.finalEff));
        if (!a.finalEff.equals("rw") && hint) log("➡️ Touche « Corriger les droits » pour régler ça automatiquement.");

        // tableau de tous les dossiers (permissions normales)
        if (table) for (String n : shares) {
            try {
                JSONObject t = row(permRows(c, s, n, "local_user", false), a.user);
                if (t == null) {
                    a.table.put(new JSONObject().put("dossier", n).put("effectif", "?"));
                    continue;
                }
                String d = rowRight(t), inh = t.optString("inherit", "-"), e = combine(d, inh);
                a.table.put(new JSONObject().put("dossier", n).put("direct", d).put("groupes", inh).put("effectif", e.equals("-") ? "na" : e)
                        .put("avancees", Boolean.TRUE.equals(unite.get(n))));
            } catch (Exception e) {
                a.table.put(new JSONObject().put("dossier", n).put("effectif", "?"));
            }
        }
        return a;
    }

    /** SYNO.Core.Share.Permission set : DSM l'exige dans une requête groupée (SYNO.Entry.Request). */
    private static void setPerm(Context c, Session s, String share, String type, boolean unite, String name, String right) throws Exception {
        JSONObject sub = new JSONObject().put("api", "SYNO.Core.Share.Permission").put("method", "set").put("version", 1)
                .put("name", share).put("user_group_type", type).put("is_unite_permission", unite)
                .put("permissions", new JSONArray().put(new JSONObject().put("name", name)
                        .put("is_readonly", right.equals("ro")).put("is_writable", right.equals("rw")).put("is_deny", right.equals("na")).put("is_custom", false)));
        Map<String, String> p = m("api", "SYNO.Entry.Request", "version", "1", "method", "request", "mode", "sequential", "stop_when_error", "false",
                "compound", new JSONArray().put(sub).toString());
        JSONObject r = call(c, s, p);
        if (!r.optBoolean("success") && err(r) == 105) {
            String tok = confirmToken(c, s, null);
            if (tok != null) {
                p.put("SynoConfirmPWToken", tok);
                r = call(c, s, p);
            }
        }
        JSONObject d = r.optJSONObject("data");
        JSONArray res = d == null ? null : d.optJSONArray("result");
        boolean ok = r.optBoolean("success") && res != null && res.length() > 0 && res.getJSONObject(0).optBoolean("success");
        if (!ok) {
            int code = res != null && res.length() > 0 && res.getJSONObject(0).optJSONObject("error") != null
                    ? res.getJSONObject(0).optJSONObject("error").optInt("code") : err(r);
            throw new IOException("réglage refusé par DSM (code " + code + ")");
        }
    }

    /** Ajoute le compte au groupe (et attend la fin de la tâche DSM). */
    private static void joinGroup(Context c, Session s, String user, String group) throws Exception {
        JSONObject r = call(c, s, m("api", "SYNO.Core.User.Group", "version", "1", "method", "join", "name", user,
                "join_group", new JSONArray().put(group).toString(), "leave_group", "[]"));
        if (!r.optBoolean("success")) throw new IOException("ajout au groupe refusé (code " + err(r) + ")");
        String task = r.optJSONObject("data") == null ? null : r.optJSONObject("data").optString("task_id", null);
        if (task != null) for (int i = 0; i < 15; i++) {
            Thread.sleep(700);
            JSONObject st = call(c, s, m("api", "SYNO.Core.User.Group", "version", "1", "method", "join_status", "task_id", js(task)));
            JSONObject d = st.optJSONObject("data");
            if (d == null || d.optBoolean("finish", true)) break;
        }
    }

    /** Récupère les applications (app_id + nom) d'une réponse de SYNO.Core.AppPriv.App, quelle que soit sa forme. */
    private static void collectApps(Object o, java.util.Map<String, String> out) {
        if (o instanceof JSONArray) {
            JSONArray a = (JSONArray) o;
            for (int i = 0; i < a.length(); i++) collectApps(a.opt(i), out);
        } else if (o instanceof JSONObject) {
            JSONObject j = (JSONObject) o;
            String id = j.optString("app_id", j.optString("id", ""));
            if (!id.isEmpty() && id.startsWith("SYNO.")) {
                String name = j.optString("app_name", j.optString("name", j.optString("title", j.optString("display_name", id))));
                out.put(id, name);
            }
            java.util.Iterator<String> k = j.keys();
            while (k.hasNext()) {
                Object v = j.opt(k.next());
                if (v instanceof JSONArray || v instanceof JSONObject) collectApps(v, out);
            }
        }
    }

    /** Étape 5a : le compte n'a droit qu'à WebDAV (toutes les autres applications refusées). */
    private static void restrictApps(Context c, Session s, String user) {
        try {
            java.util.Map<String, String> apps = new java.util.LinkedHashMap<>();
            for (String[] v : new String[][]{{"list", "3"}, {"list", "2"}, {"list", "1"}, {"get", "1"}}) {
                try {
                    JSONObject r = call(c, s, m("api", "SYNO.Core.AppPriv.App", "version", v[1], "method", v[0]));
                    if (r.optBoolean("success")) collectApps(r.opt("data"), apps);
                } catch (Exception ignored) {
                }
                if (!apps.isEmpty()) break;
            }
            if (apps.isEmpty()) {
                log("⚠️ Applications : liste des applications du NAS non lue, aucune restriction appliquée");
                return;
            }
            String webdav = null;
            for (java.util.Map.Entry<String, String> e : apps.entrySet())
                if ((e.getKey() + " " + e.getValue()).toLowerCase(java.util.Locale.ROOT).contains("webdav")) webdav = e.getKey();
            if (webdav == null) {
                log("⚠️ Applications : WebDAV introuvable parmi les " + apps.size() + " applications du NAS (" + android.text.TextUtils.join(", ", apps.values())
                        + "), aucune restriction appliquée");
                return;
            }
            JSONArray rules = new JSONArray();
            for (String id : apps.keySet()) {
                boolean allow = id.equals(webdav);
                rules.put(new JSONObject().put("entity_type", "user").put("entity_name", user).put("app_id", id)
                        .put("allow_ip", allow ? new JSONArray().put("0.0.0.0") : new JSONArray())
                        .put("deny_ip", allow ? new JSONArray() : new JSONArray().put("0.0.0.0")));
            }
            Map<String, String> p = m("api", "SYNO.Core.AppPriv.Rule", "version", "1", "method", "set", "rules", rules.toString());
            JSONObject r = call(c, s, p);
            if (!r.optBoolean("success") && err(r) == 105) {
                String tok = confirmToken(c, s, null);
                if (tok != null) {
                    p.put("SynoConfirmPWToken", tok);
                    r = call(c, s, p);
                }
            }
            if (!r.optBoolean("success")) {
                log("❌ Applications : restriction refusée par DSM (code " + err(r) + ")");
                return;
            }
            // vérification : la règle WebDAV du compte est bien enregistrée
            JSONObject lr = call(c, s, m("api", "SYNO.Core.AppPriv.Rule", "version", "1", "method", "list", "app_id", js(webdav)));
            boolean seen = false;
            JSONArray rl = lr.optJSONObject("data") == null ? null : lr.optJSONObject("data").optJSONArray("rules");
            if (rl != null) for (int i = 0; i < rl.length(); i++) {
                JSONObject x = rl.getJSONObject(i);
                if ("user".equals(x.optString("entity_type")) && user.equalsIgnoreCase(x.optString("entity_name"))) seen = true;
            }
            log((seen ? "✅" : "⚠️") + " Applications : seul WebDAV (« " + apps.get(webdav) + " ») est autorisé ; " + (apps.size() - 1)
                    + " autres applications refusées (DSM, File Station, Photos…)" + (seen ? "" : " — règle WebDAV non relue, à vérifier dans DSM"));
        } catch (Exception e) {
            log("❌ Applications : " + e.getMessage());
        }
    }

    /** Étape 3 : met le compte dans le groupe et donne la Lecture/Écriture (permissions normales et avancées). */
    private static void fixRights(Context c, Session s, Analyse a, String group) {
        log("🔧 Correction des droits…");
        String g = null;
        if (group != null && !group.trim().isEmpty()) for (String x : a.allGroups) if (x.equalsIgnoreCase(group.trim())) g = x;
        if (g == null && group != null && !group.trim().isEmpty()) log("⚠️ Pas de groupe « " + group.trim() + " » sur le NAS : les droits sont donnés au compte lui-même");
        if (g != null) {
            boolean in = false;
            for (String x : a.groups) if (x.equalsIgnoreCase(g)) in = true;
            if (!in) try {
                joinGroup(c, s, a.user, g);
                log("✅ « " + a.user + " » ajouté au groupe « " + g + " »");
            } catch (Exception e) {
                log("❌ Ajout au groupe « " + g + " » : " + e.getMessage());
            }
        }
        // permissions normales : le groupe en Lecture/Écriture ; le compte aussi s'il a un refus ou une lecture seule
        try {
            if (g != null) setPerm(c, s, a.share, "local_group", false, g, "rw");
            if (g == null || a.direct.equals("na") || a.direct.equals("ro")) setPerm(c, s, a.share, "local_user", false, a.user, "rw");
            log("✅ Permissions normales : Lecture/Écriture " + (g != null ? "pour le groupe « " + g + " »" : "pour le compte"));
        } catch (Exception e) {
            log("❌ Permissions normales : " + e.getMessage());
        }
        if (a.unite) try {
            if (g != null) setPerm(c, s, a.share, "local_group", true, g, "rw");
            if (g == null || a.advUser.equals("na") || a.advUser.equals("ro")) setPerm(c, s, a.share, "local_user", true, a.user, "rw");
            log("✅ Autorisations avancées : Lecture/Écriture " + (g != null ? "pour le groupe « " + g + " »" : "pour le compte"));
        } catch (Exception e) {
            log("❌ Autorisations avancées : " + e.getMessage());
        }
    }

    /**
     * Étape 5c : comptes du groupe du covoiturage. op = "list" (liste), "password" (nouveau mot de passe), "delete" (suppression).
     */
    static String manage(Context c, String dsm, String admin, String pwd, String otp, String op, String user, String newPwd,
                         String group, String share, String davAddr) {
        JSONObject res = new JSONObject();
        java.util.List<String> l = new java.util.ArrayList<>();
        LOG.set(l);
        Session s = null;
        try {
            s = open(c, dsm, admin, pwd, otp);
            if (group == null || group.trim().isEmpty()) group = "Covoiturage";
            group = group.trim();
            // tous les comptes (description, état) et membres du groupe
            JSONObject r = call(c, s, m("api", "SYNO.Core.User", "version", "1", "method", "list", "offset", "0", "limit", "-1", "type", js("local"),
                    "additional", "[\"description\",\"expired\"]"));
            JSONArray us = r.optJSONObject("data") == null ? new JSONArray() : r.optJSONObject("data").optJSONArray("users");
            if (us == null) us = new JSONArray();
            java.util.List<String> mem = new java.util.ArrayList<>(), admins = new java.util.ArrayList<>();
            try {
                JSONObject mr = call(c, s, m("api", "SYNO.Core.Group.Member", "version", "1", "method", "list", "group", js(group), "offset", "0", "limit", "-1", "ingroup", "true"));
                collectNames(mr.opt("data"), mem);
                JSONObject ar = call(c, s, m("api", "SYNO.Core.Group.Member", "version", "1", "method", "list", "group", js("administrators"), "offset", "0", "limit", "-1", "ingroup", "true"));
                collectNames(ar.opt("data"), admins);
            } catch (Exception ignored) {
            }
            String real = null;
            if (user != null) for (int i = 0; i < us.length(); i++) if (us.getJSONObject(i).optString("name").equalsIgnoreCase(user)) real = us.getJSONObject(i).optString("name");

            if ("password".equals(op) || "delete".equals(op)) {
                if (real == null) throw new IOException("aucun compte « " + user + " » sur le NAS");
                boolean isAdmin = real.equalsIgnoreCase(admin);
                for (String a : admins) if (a.equalsIgnoreCase(real)) isAdmin = true;
                if (isAdmin) throw new IOException("« " + real + " » est un compte administrateur : l'appli n'y touche pas");
                boolean inGroup = false;
                for (String x : mem) if (x.equalsIgnoreCase(real)) inGroup = true;
                if (!inGroup) throw new IOException("« " + real + " » n'est pas dans le groupe « " + group + " » : l'appli ne gère que les comptes du covoiturage");
            }
            if ("password".equals(op)) {
                Map<String, String> p = m("api", "SYNO.Core.User", "version", "1", "method", "set", "name", js(real), "new_name", js(real), "password", js(newPwd));
                r = call(c, s, p);
                if (!r.optBoolean("success") && err(r) == 105) {
                    String tok = confirmToken(c, s, null);
                    if (tok != null) {
                        p.put("SynoConfirmPWToken", tok);
                        r = call(c, s, p);
                    }
                }
                if (!r.optBoolean("success")) {
                    int e = err(r);
                    throw new IOException(e == 3121 || e == 3122 ? "le mot de passe ne respecte pas les règles du NAS" : "changement refusé par DSM (code " + e + ")");
                }
                log("✅ Nouveau mot de passe enregistré pour « " + real + " »");
                s = null;
                if (davAddr != null && !davAddr.trim().isEmpty()) {
                    Thread.sleep(1000);
                    webdavTest(c, real, share == null || share.trim().isEmpty() ? "Covoiturage" : share.trim(), davAddr, newPwd, true);
                }
                res.put("ok", true).put("compte", real);
            } else if ("delete".equals(op)) {
                Map<String, String> p = m("api", "SYNO.Core.User", "version", "1", "method", "delete", "name", new JSONArray().put(real).toString());
                r = call(c, s, p);
                if (!r.optBoolean("success") && err(r) == 105) {
                    String tok = confirmToken(c, s, null);
                    if (tok != null) {
                        p.put("SynoConfirmPWToken", tok);
                        r = call(c, s, p);
                    }
                }
                if (!r.optBoolean("success")) {   // autre forme acceptée par certaines versions de DSM
                    p.put("name", real);
                    r = call(c, s, p);
                }
                if (!r.optBoolean("success")) throw new IOException("suppression refusée par DSM (code " + err(r) + ")");
                log("✅ Compte « " + real + " » supprimé du NAS");
                res.put("ok", true).put("compte", real);
            } else {
                JSONArray out = new JSONArray();
                for (int i = 0; i < us.length(); i++) {
                    JSONObject u = us.getJSONObject(i);
                    String n = u.optString("name");
                    boolean in = false;
                    for (String x : mem) if (x.equalsIgnoreCase(n)) in = true;
                    if (!in) continue;
                    boolean adm = n.equalsIgnoreCase(admin);
                    for (String a : admins) if (a.equalsIgnoreCase(n)) adm = true;
                    JSONObject add = u.optJSONObject("additional");
                    String desc = u.optString("description", add == null ? "" : add.optString("description"));
                    String exp = u.optString("expired", add == null ? "" : add.optString("expired"));
                    out.put(new JSONObject().put("nom", n).put("description", desc).put("desactive", "now".equals(exp)).put("admin", adm));
                }
                res.put("ok", true).put("comptes", out).put("groupe", group);
            }
        } catch (Exception e) {
            fail(c, res, e, dsm);
            log("❌ " + res.optString("erreur"));
        } finally {
            lastPwd = null;
            release(c, s);
            LOG.remove();
            try {
                res.put("journal", new JSONArray(l));
            } catch (Exception ignored) {
            }
        }
        return res.toString();
    }

    /**
     * Étape 4 : crée un compte, le met dans le groupe, corrige ses droits sur le dossier, puis teste WebDAV avec lui.
     */
    static String provision(Context c, String dsm, String admin, String pwd, String otp, String user, String userPwd, String desc,
                            String share, String group, String davAddr, boolean restrict) {
        JSONObject res = new JSONObject();
        java.util.List<String> l = new java.util.ArrayList<>();
        LOG.set(l);
        Session s = null;
        try {
            s = open(c, dsm, admin, pwd, otp);
            log("✅ Connexion administrateur OK");
            if (share == null || share.trim().isEmpty()) share = "Covoiturage";
            share = share.trim().replaceAll("^/+|/+$", "").split("/")[0];
            Map<String, String> cp = m("api", "SYNO.Core.User", "version", "1", "method", "create",
                    "name", js(user), "password", js(userPwd), "description", js(desc == null ? "" : desc), "email", js(""),
                    "expired", js("normal"), "cannot_chg_passwd", "false", "passwd_never_expire", "true",
                    "notify_by_email", "false", "send_password", "false");
            JSONObject r = call(c, s, cp);
            if (!r.optBoolean("success") && err(r) == 105) {
                String tok = confirmToken(c, s, pwd);
                if (tok != null) {
                    cp.put("SynoConfirmPWToken", tok);
                    r = call(c, s, cp);
                }
            }
            if (!r.optBoolean("success")) {
                int e = err(r);
                String why = e == 3107 || e == 3108 || e == 3114 ? "le nom « " + user + " » existe déjà sur le NAS (ou il est réservé) : choisis-en un autre"
                        : e == 3110 ? "le NAS a atteint son nombre maximum de comptes"
                        : e == 3112 || e == 3113 ? "un autre administrateur modifie les utilisateurs dans DSM en ce moment : ferme cette page dans DSM, puis réessaie"
                        : e == 3117 || e == 3118 ? "plus assez d'espace libre sur le volume du NAS"
                        : e == 3121 || e == 3122 ? "le mot de passe ne respecte pas les règles de mot de passe du NAS (longueur, caractères)"
                        : "le NAS a refusé la création (code " + e + ")";
                log("❌ Création du compte : " + why);
                res.put("ok", true).put("cree", false);
                return res.toString();
            }
            log("✅ Compte « " + user + " » créé");
            Thread.sleep(1000);   // laisse DSM finir d'initialiser le compte
            Analyse a = analyse(c, s, user, share, false, false);
            if (a.user != null && a.share != null) {
                fixRights(c, s, a, group == null || group.trim().isEmpty() ? "Covoiturage" : group);
                if (restrict) restrictApps(c, s, a.user);
                log("🔍 Vérification :");
                a = analyse(c, s, a.user, a.share, false);
            }
            s = null;
            if (a.user != null) {
                if (davAddr == null || davAddr.trim().isEmpty()) log("⚠️ WebDAV non testé : indique l'adresse WebDAV (celle de Réglages › Covoiturage)");
                else {
                    Thread.sleep(1500);
                    webdavTest(c, a.user, a.share != null ? a.share : share, davAddr, userPwd, true);
                }
            }
            res.put("ok", true).put("cree", true).put("dsm", dsm).put("compte", user).put("dossier", a.share != null ? a.share : share)
                    .put("reel", a.finalEff);
        } catch (Exception e) {
            fail(c, res, e, dsm);
            log("❌ " + res.optString("erreur"));
        } finally {
            lastPwd = null;
            release(c, s);
            LOG.remove();
            try {
                res.put("journal", new JSONArray(l));
            } catch (Exception ignored) {
            }
        }
        return res.toString();
    }

    /**
     * Étape 2 (fix=false) : lit, sans rien modifier, les droits réels d'un compte sur le dossier du covoiturage.
     * Étape 3 (fix=true) : corrige d'abord (groupe, permissions normales, autorisations avancées), puis revérifie.
     * Facultatif : test WebDAV avec le compte lui-même (et écriture d'un petit fichier test, aussitôt supprimé).
     */
    static String inspect(Context c, String dsm, String admin, String pwd, String otp, String user, String share,
                          String davAddr, String davPwd, boolean writeTest) {
        return inspect(c, dsm, admin, pwd, otp, user, share, davAddr, davPwd, writeTest, false, null, false);
    }

    static String inspect(Context c, String dsm, String admin, String pwd, String otp, String user, String share,
                          String davAddr, String davPwd, boolean writeTest, boolean fix, String group, boolean restrict) {
        JSONObject res = new JSONObject();
        java.util.List<String> l = new java.util.ArrayList<>();
        LOG.set(l);
        Session s = null;
        try {
            s = open(c, dsm, admin, pwd, otp);
            log("✅ Connexion administrateur OK");
            if (share == null || share.trim().isEmpty()) share = "Covoiturage";
            share = share.trim().replaceAll("^/+|/+$", "").split("/")[0];
            Analyse a = analyse(c, s, user, share, !fix, !fix);
            if (fix && a.user != null && a.share != null) {
                fixRights(c, s, a, group);
                if (restrict) restrictApps(c, s, a.user);
                log("🔍 Nouvelle vérification :");
                a = analyse(c, s, a.user, a.share, true);
            }
            res.put("droits", a.table);
            s = null;
            if (a.user != null) webdavTest(c, a.user, a.share != null ? a.share : share, davAddr, davPwd, writeTest);
            res.put("ok", true).put("dsm", dsm);
        } catch (Exception e) {
            fail(c, res, e, dsm);
            log("❌ " + res.optString("erreur"));
        } finally {
            lastPwd = null;
            release(c, s);
            LOG.remove();
            try {
                res.put("journal", new JSONArray(l));
            } catch (Exception ignored) {
            }
        }
        return res.toString();
    }

    /** Test WebDAV avec le compte lui-même (facultatif). */
    private static void webdavTest(Context c, String user, String sh2, String davAddr, String davPwd, boolean writeTest) {
        boolean noAddr = davAddr == null || davAddr.trim().isEmpty(), noPwd = davPwd == null || davPwd.isEmpty();
        if (noAddr && !noPwd) log("⚠️ WebDAV non testé : aucune adresse WebDAV. Recopie celle de Réglages › Covoiturage de ton appli habituelle (l'appli admin a ses propres réglages)");
        else if (!noAddr && noPwd && writeTest) log("⚠️ WebDAV non testé : saisis le mot de passe du compte « " + user + " »");
        if (noAddr || noPwd) return;
        try {
            URL root = new URL(PlanningLink.racine(davAddr));
            int[] st = new int[1];
            java.util.List<String> seen = Dav.list(c, root, user, davPwd, st);
            if (st[0] == 401) log("❌ WebDAV : identifiant ou mot de passe de « " + user + " » refusé (ou WebDAV non autorisé pour ce compte)");
            else if (st[0] == 403) log("❌ WebDAV : accès interdit à « " + user + " » (application WebDAV non autorisée pour ce compte ou un de ses groupes)");
            else if (seen == null) log("⚠️ WebDAV : réponse inattendue " + st[0] + " sur " + root);
            else {
                log("✅ WebDAV : « " + user + " » est connecté. Il voit : " + (seen.isEmpty() ? "aucun dossier" : android.text.TextUtils.join(", ", seen)));
                URL dirU = new URL(root, java.net.URLEncoder.encode(sh2, "UTF-8").replace("+", "%20") + "/");
                int[] st2 = new int[1];
                java.util.List<String> inside = Dav.list(c, dirU, user, davPwd, st2);
                if (inside != null) log((seen.contains(sh2) ? "✅" : "ℹ️") + " WebDAV : le dossier « " + sh2 + " » est accessible"
                        + (seen.contains(sh2) ? "" : " en y allant directement (il est masqué dans la liste des dossiers)") + " ; il contient " + inside.size() + " élément(s)");
                else log("❌ WebDAV : le dossier « " + sh2 + " » est inaccessible pour ce compte (code " + st2[0] + ")"
                        + (st2[0] == 404 || st2[0] == 403 || st2[0] == 405 ? ". Si les droits RÉELS ci-dessus sont bons, redémarre le serveur WebDAV (Centre de paquets › WebDAV Server › Arrêter, puis Exécuter)" : ""));
                if (writeTest && (inside != null || st2[0] == 404)) {
                    URL f = new URL(dirU, ".test-gestion-enfants.txt");
                    Dav.Resp pu = Dav.request(c, f, "PUT", user, davPwd, null, "test".getBytes(StandardCharsets.UTF_8));
                    if (pu.code >= 200 && pu.code < 300) {
                        Dav.Resp de = Dav.request(c, f, "DELETE", user, davPwd, null, null);
                        log("✅ WebDAV : écriture dans « " + sh2 + " » réussie (fichier test créé puis " + (de.code < 300 ? "supprimé" : "NON supprimé, code " + de.code) + ")");
                    } else log("❌ WebDAV : écriture refusée dans « " + sh2 + " » (code " + pu.code + ")");
                }
            }
        } catch (Exception e) {
            String msg = Tls.explain(e);
            log("⚠️ WebDAV : test impossible (" + (msg != null ? msg : e.getMessage()) + ")");
        }
    }

    /** Récupère les noms (chaînes, ou objets avec « name ») d'une réponse, quelle que soit sa forme. */
    private static void collectNames(Object o, java.util.List<String> out) {
        if (o instanceof JSONArray) {
            JSONArray a = (JSONArray) o;
            for (int i = 0; i < a.length(); i++) {
                Object x = a.opt(i);
                if (x instanceof String) {
                    if (!out.contains(x)) out.add((String) x);
                } else collectNames(x, out);
            }
        } else if (o instanceof JSONObject) {
            JSONObject j = (JSONObject) o;
            if (j.has("name") && j.opt("name") instanceof String && (j.has("gid") || j.has("description") || j.has("uid") || j.length() <= 3)) {
                String n = j.optString("name");
                if (!out.contains(n)) out.add(n);
                return;
            }
            java.util.Iterator<String> k = j.keys();
            while (k.hasNext()) {
                String key = k.next();
                if (key.equals("groups") || key.equals("users") || key.equals("items") || key.equals("member") || key.equals("members")) collectNames(j.opt(key), out);
            }
        }
    }

    static String check(Context c, String dsm, String admin, String pwd, String otp, String group) {
        JSONObject res = new JSONObject();
        Session s = null;
        try {
            s = login(c, dsm, admin, pwd, otp);
            JSONObject r = call(c, s, m("api", "SYNO.Core.Group", "version", "1", "method", "list", "offset", "0", "limit", "-1", "type", js("local")));
            JSONArray names = new JSONArray();
            boolean found = false;
            JSONArray gs = r.optJSONObject("data") == null ? null : r.optJSONObject("data").optJSONArray("groups");
            if (gs != null) for (int i = 0; i < gs.length(); i++) {
                String n = gs.getJSONObject(i).optString("name");
                names.put(n);
                if (n.equalsIgnoreCase(group)) found = true;
            }
            res.put("ok", true).put("dsm", s.base).put("groupe", found).put("groupes", names);
        } catch (Exception e) {
            fail(c, res, e, dsm);
        } finally {
            if (s != null) logout(c, s);
        }
        return res.toString();
    }

    /** Crée le compte et l'ajoute au groupe du covoiturage. */
    static String createUser(Context c, String dsm, String admin, String pwd, String otp, String user, String userPwd, String group, String desc, String share) {
        JSONObject res = new JSONObject();
        Session s = null;
        String step = "connexion";
        try {
            s = login(c, dsm, admin, pwd, otp);
            lastPwd = pwd;
            step = "création du compte";
            Map<String, String> cp = m("api", "SYNO.Core.User", "version", "1", "method", "create",
                    "name", js(user), "password", js(userPwd), "description", js(desc == null ? "" : desc), "email", js(""),
                    "expired", js("normal"), "cannot_chg_passwd", "false", "passwd_never_expire", "true",
                    "notify_by_email", "false", "send_password", "false");
            JSONObject r = call(c, s, cp);
            if (!r.optBoolean("success") && err(r) == 105) {
                // DSM peut exiger une reconfirmation du mot de passe administrateur pour les opérations sensibles
                String tok = confirmToken(c, s, pwd);
                if (tok != null) {
                    cp.put("SynoConfirmPWToken", tok);
                    r = call(c, s, cp);
                }
            }
            if (!r.optBoolean("success")) {
                int e = err(r);
                if (e == 3107 || e == 3108 || e == 3114) throw new IOException("le nom « " + user + " » existe déjà sur le Synology (ou il est réservé par le système). "
                        + "Choisis un autre nom de compte, par exemple « covoit" + user.toLowerCase().replaceAll("[^a-z0-9]", "") + " », puis réessaie.");
                if (e == 3110) throw new IOException("le Synology a atteint son nombre maximum de comptes utilisateurs");
                if (e == 3111) throw new IOException("le dossier « homes » des utilisateurs est introuvable sur le Synology : redémarre le service utilisateur (ou le Synology), puis réessaie");
                if (e == 3112 || e == 3113) throw new IOException("un autre administrateur modifie les utilisateurs dans DSM en ce moment : ferme cette page dans DSM, puis réessaie");
                if (e == 3117 || e == 3118) throw new IOException("plus assez d'espace libre sur le volume du Synology");
                if (e == 105) throw new IOException("DSM refuse la création à cette session (droits insuffisants, code 105). Vérifie que « " + admin + " » est bien dans le groupe « administrators ». "
                        + "Si c'est le cas, crée le compte à la main dans DSM (Panneau de configuration › Utilisateur et groupe › Créer) avec le nom et le mot de passe affichés ici, ajoute-le au groupe « " + group + " ». Il fonctionnera de la même façon.");
                if (e == 3121 || e == 3122) throw new IOException("le mot de passe ne respecte pas les règles du Synology (longueur, caractères)");
                throw new IOException("le Synology a refusé la création (code " + e + ")");
            }
            step = "ajout au groupe « " + group + " »";
            r = call(c, s, m("api", "SYNO.Core.User.Group", "version", "1", "method", "join", "name", js(user),
                    "join_group", new JSONArray().put(group).toString(), "leave_group", "[]"));
            boolean grouped = r.optBoolean("success");   // sinon, les droits directs ci-dessous suffisent
            String task = r.optJSONObject("data") == null ? null : r.optJSONObject("data").optString("task_id", null);
            if (grouped && task != null) for (int i = 0; i < 10; i++) {   // l'ajout au groupe se fait en tâche de fond
                Thread.sleep(500);
                JSONObject st = call(c, s, m("api", "SYNO.Core.User.Group", "version", "1", "method", "join_status", "task_id", js(task)));
                JSONObject d = st.optJSONObject("data");
                if (d != null && (d.optBoolean("finished", false) || "finish".equalsIgnoreCase(d.optString("status")))) break;
            }
            step = "droits sur le dossier « " + share + " »";
            grantShare(c, s, user, share);
            res.put("ok", true).put("dsm", s.base).put("groupe", grouped);
        } catch (Exception e) {
            fail(c, res, e, dsm);
            try {
                res.put("etape", step);
            } catch (Exception ignored) {
            }
        } finally {
            lastPwd = null;
            if (s != null) logout(c, s);
        }
        return res.toString();
    }

    /**
     * Donne au compte la Lecture/Écriture sur le dossier partagé du covoiturage, directement (en plus du groupe) :
     * le compte fonctionne même si le groupe n'a pas (encore) les bons droits.
     */
    private static void grantShare(Context c, Session s, String user, String share) throws Exception {
        if (share == null || share.trim().isEmpty()) share = "Covoiturage";
        JSONArray perm = new JSONArray().put(new JSONObject().put("name", user).put("is_readonly", false).put("is_writable", true)
                .put("is_deny", false).put("is_custom", false));
        Map<String, String> p = m("api", "SYNO.Core.Share.Permission", "version", "1", "method", "set", "name", share.trim(),
                "user_group_type", "local_user", "permissions", perm.toString());
        JSONObject r = call(c, s, p);
        if (!r.optBoolean("success") && err(r) == 105) {
            String tok = confirmToken(c, s, null);
            if (tok != null) {
                p.put("SynoConfirmPWToken", tok);
                r = call(c, s, p);
            }
        }
        if (!r.optBoolean("success")) {
            int e = err(r);
            if (e == 402 || e == 403 || e == 3300 || e == 3301 || e == 2000 || e == 1000 || e == 1001)
                throw new IOException("le dossier partagé « " + share + " » est introuvable sur le Synology (le nom doit être exactement le même, majuscules comprises). "
                        + "Vérifie le nom dans Panneau de configuration › Dossier partagé, et corrige « Dossier partagé » dans le profil (code " + e + ")");
            throw new IOException("le compte existe, mais le Synology a refusé de lui donner la Lecture/Écriture sur « " + share + " » (code " + e
                    + "). Donne-la à la main : Panneau de configuration › Dossier partagé › " + share + " › Modifier › Permissions");
        }
    }

    /** Redonne au compte existant l'accès au dossier du covoiturage (groupe + droits directs). */
    static String grant(Context c, String dsm, String admin, String pwd, String otp, String user, String group, String share) {
        JSONObject res = new JSONObject();
        Session s = null;
        String step = "connexion";
        try {
            s = login(c, dsm, admin, pwd, otp);
            lastPwd = pwd;
            step = "ajout au groupe « " + group + " »";
            JSONObject r = call(c, s, m("api", "SYNO.Core.User.Group", "version", "1", "method", "join", "name", js(user),
                    "join_group", new JSONArray().put(group).toString(), "leave_group", "[]"));
            boolean grouped = r.optBoolean("success");
            step = "droits sur le dossier « " + share + " »";
            grantShare(c, s, user, share);
            res.put("ok", true).put("dsm", s.base).put("groupe", grouped);
        } catch (Exception e) {
            fail(c, res, e, dsm);
            try {
                res.put("etape", step);
            } catch (Exception ignored) {
            }
        } finally {
            lastPwd = null;
            if (s != null) logout(c, s);
        }
        return res.toString();
    }

    /** Mot de passe administrateur de l'opération en cours (en mémoire seulement, effacé à la fin). */
    private static volatile String lastPwd;

    /** Jeton de reconfirmation du mot de passe (SYNO.Core.User.PasswordConfirm), ou null. */
    private static String confirmToken(Context c, Session s, String pwd) {
        if (pwd == null) pwd = lastPwd;
        if (pwd == null) return null;
        try {
            int v = 1;
            JSONObject q = call(c, s, m("api", "SYNO.API.Info", "version", "1", "method", "query", "query", "SYNO.Core.User.PasswordConfirm"), "query.cgi");
            JSONObject a = q.optJSONObject("data") == null ? null : q.optJSONObject("data").optJSONObject("SYNO.Core.User.PasswordConfirm");
            if (a != null) v = a.optInt("maxVersion", 1);
            JSONObject r = call(c, s, m("api", "SYNO.Core.User.PasswordConfirm", "version", String.valueOf(v), "method", "auth", "password", pwd),
                    a != null && !a.optString("path").isEmpty() ? a.optString("path") : "entry.cgi");
            JSONObject d = r.optJSONObject("data");
            return r.optBoolean("success") && d != null ? d.optString("SynoConfirmPWToken", null) : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** Supprime le compte d'un utilisateur. */
    static String deleteUser(Context c, String dsm, String admin, String pwd, String otp, String user) {
        JSONObject res = new JSONObject();
        Session s = null;
        try {
            s = login(c, dsm, admin, pwd, otp);
            Map<String, String> dp = m("api", "SYNO.Core.User", "version", "1", "method", "delete", "name", new JSONArray().put(user).toString());
            JSONObject r = call(c, s, dp);
            if (!r.optBoolean("success") && err(r) == 105) {
                String tok = confirmToken(c, s, pwd);
                if (tok != null) {
                    dp.put("SynoConfirmPWToken", tok);
                    r = call(c, s, dp);
                }
            }
            if (!r.optBoolean("success")) throw new IOException("le Synology a refusé la suppression (code " + err(r) + ")");
            res.put("ok", true).put("dsm", s.base);
        } catch (Exception e) {
            fail(c, res, e, dsm);
        } finally {
            if (s != null) logout(c, s);
        }
        return res.toString();
    }

    /** Le port répond-il ? (simple test de connexion, rien n'est envoyé) */
    private static boolean open(String host, int port) {
        try (java.net.Socket so = new java.net.Socket()) {
            so.connect(new java.net.InetSocketAddress(host, port), 2500);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static void fail(Context c, JSONObject r, Exception e, String dsm) {
        try {
            String msg = Tls.explain(e);
            if (msg == null) msg = e.getMessage();
            if (e instanceof java.net.UnknownHostException) msg = "Synology introuvable : vérifie l'adresse (et la connexion internet)";
            if (e instanceof java.net.ConnectException || e instanceof java.net.SocketTimeoutException || e instanceof java.net.NoRouteToHostException) {
                msg = "pas de réponse du Synology en HTTPS à cette adresse.";
                try {
                    URL u = new URL(dsm);
                    if (open(u.getHost(), 5000)) msg += "\n\nLe Synology répond en HTTP (port 5000) mais pas en HTTPS sur le port " + (u.getPort() > 0 ? u.getPort() : 443)
                            + ". Pour ne pas envoyer le mot de passe administrateur en clair, l'appli utilise uniquement HTTPS : dans DSM, Panneau de configuration › Portail de connexion › DSM, vérifie le port HTTPS (5001 par défaut), puis indique-le ici.";
                    else msg += "\n\nVérifie l'adresse : il faut l'adresse IP LOCALE du Synology (ex. https://192.168.1.10:5001), en étant sur le Wi-Fi de la maison. "
                            + "L'adresse du covoiturage (accès depuis l'extérieur) n'ouvre souvent que le port WebDAV.";
                } catch (Exception ignored) {
                }
            }
            r.put("ok", false).put("erreur", msg == null ? e.getClass().getSimpleName() : msg);
            if (e instanceof javax.net.ssl.SSLException && Tls.isCertProblem(e)) {
                String root = tried != null ? tried : dsm.endsWith("/") ? dsm : dsm + "/";
                r.put("certificat", Tls.peek(root)).put("serveur", root);
            }
        } catch (Exception ignored) {
        }
    }
}
