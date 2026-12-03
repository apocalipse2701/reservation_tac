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
        int authVersion = 6;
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
        if (s.sid != null) h.setRequestProperty("Cookie", "id=" + s.sid);
        byte[] b = body.toString().getBytes(StandardCharsets.UTF_8);
        h.setFixedLengthStreamingMode(b.length);
        try (OutputStream o = h.getOutputStream()) {
            o.write(b);
        }
        int code = h.getResponseCode();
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
        return new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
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
        s.authVersion = Math.max(a.optInt("minVersion", 1), Math.min(max, 6));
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
                } catch (HttpErr ignored) {
                    throw notDsm(e, port);
                }
            } else throw notDsm(e, port);
        }
        Map<String, String> p = m("api", "SYNO.API.Auth", "version", String.valueOf(s.authVersion), "method", "login", "account", admin, "passwd", pwd,
                "session", "webui", "format", "sid");
        if (s.authVersion >= 6) p.put("enable_syno_token", "yes");
        if (otp != null && !otp.trim().isEmpty()) p.put("otp_code", otp.trim());
        JSONObject r = call(c, s, p, s.authPath);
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

    private static void logout(Context c, Session s) {
        try {
            call(c, s, m("api", "SYNO.API.Auth", "version", String.valueOf(s.authVersion), "method", "logout", "session", "webui"), s.authPath);
        } catch (Exception ignored) {
        }
    }

    /** Vérifie l'accès administrateur et que le groupe existe ; renvoie {ok, groupes:[…]}. */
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
    static String createUser(Context c, String dsm, String admin, String pwd, String otp, String user, String userPwd, String group, String desc) {
        JSONObject res = new JSONObject();
        Session s = null;
        String step = "connexion";
        try {
            s = login(c, dsm, admin, pwd, otp);
            step = "création du compte";
            JSONObject r = call(c, s, m("api", "SYNO.Core.User", "version", "1", "method", "create",
                    "name", js(user), "password", js(userPwd), "description", js(desc == null ? "" : desc), "email", js(""),
                    "expired", js("normal"), "cannot_chg_passwd", "false", "passwd_never_expire", "true",
                    "notify_by_email", "false", "send_password", "false"));
            if (!r.optBoolean("success")) {
                int e = err(r);
                if (e == 3106 || e == 3101) throw new IOException("ce nom de compte existe déjà sur le Synology : choisis-en un autre");
                if (e == 105) throw new IOException("le compte administrateur n'a pas le droit de créer des utilisateurs (il doit être dans le groupe « administrators »)");
                if (e == 3121 || e == 3122) throw new IOException("le mot de passe ne respecte pas les règles du Synology (longueur, caractères)");
                throw new IOException("le Synology a refusé la création (code " + e + ")");
            }
            step = "ajout au groupe « " + group + " »";
            r = call(c, s, m("api", "SYNO.Core.User.Group", "version", "1", "method", "join", "name", js(user),
                    "join_group", new JSONArray().put(group).toString(), "leave_group", "[]"));
            if (!r.optBoolean("success")) throw new IOException("compte créé, mais l'ajout au groupe « " + group + " » a échoué (code " + err(r) + ") : ajoute-le à la main dans DSM");
            String task = r.optJSONObject("data") == null ? null : r.optJSONObject("data").optString("task_id", null);
            if (task != null) for (int i = 0; i < 10; i++) {   // l'ajout au groupe se fait en tâche de fond
                Thread.sleep(500);
                JSONObject st = call(c, s, m("api", "SYNO.Core.User.Group", "version", "1", "method", "join_status", "task_id", js(task)));
                JSONObject d = st.optJSONObject("data");
                if (d != null && (d.optBoolean("finished", false) || "finish".equalsIgnoreCase(d.optString("status")))) break;
            }
            res.put("ok", true).put("dsm", s.base);
        } catch (Exception e) {
            fail(c, res, e, dsm);
            try {
                res.put("etape", step);
            } catch (Exception ignored) {
            }
        } finally {
            if (s != null) logout(c, s);
        }
        return res.toString();
    }

    /** Supprime le compte d'un utilisateur. */
    static String deleteUser(Context c, String dsm, String admin, String pwd, String otp, String user) {
        JSONObject res = new JSONObject();
        Session s = null;
        try {
            s = login(c, dsm, admin, pwd, otp);
            JSONObject r = call(c, s, m("api", "SYNO.Core.User", "version", "1", "method", "delete", "name", new JSONArray().put(user).toString()));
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
