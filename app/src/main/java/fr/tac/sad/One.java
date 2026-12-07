package fr.tac.sad;

import android.app.Notification;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * ENT « ONE » (Édifice, appli ONE Pocket) de l'école primaire : fil des nouveautés (carnet de liaison,
 * cahier de textes, blog, actualités) et messagerie. Connexion par identifiant et mot de passe ONE,
 * gardés chiffrés dans le coffre ; la session (cookie) est rouverte automatiquement quand elle expire.
 */
public class One extends JobService {

    static final String DEFAULT_URL = "https://oneconnect.edifice.io";
    private static final int JOB_ID = 94, NOTIF_ID = 4400;
    private static final String CANAL = "one";

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("one", Context.MODE_PRIVATE);
    }

    static String base(Context c) {
        String u = prefs(c).getString("url", DEFAULT_URL).trim();
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        return u;
    }

    static boolean on(Context c) {
        return Vault.getSecret(c, "one_pwd") != null && !prefs(c).getString("login", "").isEmpty();
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    private static String str(JSONObject o, String k) {
        if (o == null || o.isNull(k)) return "";
        String v = o.optString(k, "");
        return "null".equals(v) ? "" : v;
    }

    /* ---------- HTTP avec cookies de session ---------- */

    private static final class Resp {
        int code;
        String body = "", location = "";
    }

    /** Fusionne les cookies « Set-Cookie » de la réponse dans le pot gardé en préférences. */
    private static void keepCookies(Context c, HttpURLConnection h) {
        Map<String, List<String>> hd = h.getHeaderFields();
        if (hd == null) return;
        JSONObject jar;
        try {
            jar = new JSONObject(prefs(c).getString("cookies", "{}"));
        } catch (Exception e) {
            jar = new JSONObject();
        }
        boolean changed = false;
        for (Map.Entry<String, List<String>> e : hd.entrySet()) {
            if (e.getKey() == null || !"set-cookie".equalsIgnoreCase(e.getKey())) continue;
            for (String sc : e.getValue()) {
                String kv = sc.split(";", 2)[0];
                int eq = kv.indexOf('=');
                if (eq <= 0) continue;
                String k = kv.substring(0, eq).trim(), v = kv.substring(eq + 1).trim();
                try {
                    if (v.isEmpty() || sc.toLowerCase().contains("max-age=0")) jar.remove(k);
                    else jar.put(k, v);
                    changed = true;
                } catch (Exception ignored) {
                }
            }
        }
        if (changed) prefs(c).edit().putString("cookies", jar.toString()).apply();
    }

    static String cookieHeader(Context c) {
        try {
            JSONObject jar = new JSONObject(prefs(c).getString("cookies", "{}"));
            StringBuilder b = new StringBuilder();
            java.util.Iterator<String> it = jar.keys();
            while (it.hasNext()) {
                String k = it.next();
                b.append(b.length() == 0 ? "" : "; ").append(k).append('=').append(jar.optString(k));
            }
            return b.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static String cookie(Context c, String name) {
        try {
            return new JSONObject(prefs(c).getString("cookies", "{}")).optString(name, "");
        } catch (Exception e) {
            return "";
        }
    }

    private static Resp raw(Context c, String method, String path, String body, String type) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(path.startsWith("http") ? path : base(c) + path).openConnection();
        h.setInstanceFollowRedirects(false);
        h.setConnectTimeout(20000);
        h.setReadTimeout(30000);
        h.setRequestMethod(method);
        h.setRequestProperty("Accept", "application/json, text/html;q=0.8");
        h.setRequestProperty("User-Agent", "Mozilla/5.0 (Android) GestionEnfants");
        String ck = cookieHeader(c);
        if (!ck.isEmpty()) h.setRequestProperty("Cookie", ck);
        String xsrf = cookie(c, "XSRF-TOKEN");
        if (!xsrf.isEmpty()) h.setRequestProperty("X-XSRF-TOKEN", xsrf);
        if (body != null) {
            h.setDoOutput(true);
            h.setRequestProperty("Content-Type", type);
            try (OutputStream os = h.getOutputStream()) {
                os.write(body.getBytes(StandardCharsets.UTF_8));
            }
        }
        Resp r = new Resp();
        r.code = h.getResponseCode();
        keepCookies(c, h);
        r.location = h.getHeaderField("Location") == null ? "" : h.getHeaderField("Location");
        InputStream in;
        try {
            in = h.getInputStream();
        } catch (IOException e) {
            in = h.getErrorStream();
        }
        if (in != null) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
            in.close();
            r.body = o.toString("UTF-8");
        }
        h.disconnect();
        return r;
    }

    /** Ouvre une session : identifiant et mot de passe ONE. */
    static void login(Context c) throws IOException {
        String login = prefs(c).getString("login", ""), pwd = Vault.getSecret(c, "one_pwd");
        if (login.isEmpty() || pwd == null) throw new IOException("ONE n'est pas réglé");
        prefs(c).edit().remove("cookies").apply();
        try {
            raw(c, "GET", "/auth/login", null, null);   // cookies de départ (XSRF)
        } catch (IOException ignored) {
        }
        Resp r = raw(c, "POST", "/auth/login", "email=" + enc(login) + "&password=" + enc(pwd) + "&callBack=" + enc(base(c) + "/") + "&detail=",
                "application/x-www-form-urlencoded");
        if (cookie(c, "oneSessionId").isEmpty()) {
            String b = r.body.toLowerCase();
            if (b.contains("educonnect") && r.code == 200 && !b.contains("password")) throw new IOException("ce réseau ONE passe par ÉduConnect : connexion impossible depuis l'appli");
            throw new IOException(r.code == 200 || r.location.contains("error") ? "identifiant ou mot de passe incorrect" : "connexion refusée (" + r.code + ")");
        }
    }

    /** Session valide avant d'ouvrir une page ONE dans l'appli (petit appel, reconnexion si expirée). */
    static void ensureSession(Context c) throws Exception {
        api(c, "GET", "/auth/oauth2/userinfo", null);
    }

    /** Appel JSON ; rouvre la session une fois si elle a expiré. */
    private static Object api(Context c, String method, String path, String body) throws Exception {
        for (int attempt = 0; attempt < 2; attempt++) {
            if (cookie(c, "oneSessionId").isEmpty()) login(c);
            Resp r = raw(c, method, path, body, "application/json;charset=UTF-8");
            boolean expired = r.code == 401 || (r.code / 100 == 3 && r.location.contains("/auth/login"))
                    || (r.code == 200 && r.body.trim().startsWith("<") && r.body.contains("auth/login"));
            if (expired && attempt == 0) {
                prefs(c).edit().remove("cookies").apply();
                continue;
            }
            if (expired) throw new IOException("session ONE refusée : vérifie l'identifiant et le mot de passe");
            if (r.code / 100 != 2) throw new IOException("ONE a répondu " + r.code);
            String t = r.body.trim();
            if (t.isEmpty()) return new JSONObject();
            return t.startsWith("[") ? new JSONArray(t) : new JSONObject(t);
        }
        throw new IOException("session ONE refusée");
    }

    /* ---------- Connexion depuis les réglages ---------- */

    /** Enregistre les identifiants et vérifie la connexion. Renvoie {ok, nom, enfants} ou {ok:false, err}. */
    static String connect(Context c, String url, String login, String pwd) {
        try {
            String u = url == null || url.trim().isEmpty() ? DEFAULT_URL : url.trim();
            if (!u.startsWith("https://")) u = "https://" + u.replaceFirst("^http://", "");
            prefs(c).edit().putString("url", u).putString("login", login.trim()).remove("cookies").apply();
            if (pwd != null && !pwd.isEmpty()) Vault.putSecret(c, "one_pwd", pwd);
            login(c);
            JSONObject me = me(c);
            schedule(c);
            return me.put("ok", true).toString();
        } catch (Exception e) {
            try {
                return new JSONObject().put("ok", false).put("err", String.valueOf(e.getMessage())).toString();
            } catch (Exception ignored) {
                return "{\"ok\":false}";
            }
        }
    }

    /** Nom du parent et enfants rattachés. */
    private static JSONObject me(Context c) throws Exception {
        Object o = api(c, "GET", "/auth/oauth2/userinfo", null);
        JSONObject u = o instanceof JSONObject ? (JSONObject) o : new JSONObject();
        JSONArray kids = new JSONArray();
        JSONObject ch = u.optJSONObject("children");
        if (ch != null) {
            java.util.Iterator<String> it = ch.keys();
            while (it.hasNext()) {
                JSONObject k = ch.optJSONObject(it.next());
                if (k != null) kids.put((str(k, "firstName") + " " + str(k, "lastName")).trim());
            }
        }
        String name = (str(u, "firstName") + " " + str(u, "lastName")).trim();
        if (name.isEmpty()) name = str(u, "username");
        JSONObject out = new JSONObject().put("uid", str(u, "userId")).put("nom", name).put("enfants", kids).put("ecole", u.optJSONArray("structureNames") == null ? "" : u.getJSONArray("structureNames").optString(0, ""));
        prefs(c).edit().putString("me", out.toString()).apply();
        return out;
    }

    static void logout(Context c) {
        Vault.removeSecret(c, "one_pwd");
        prefs(c).edit().clear().apply();
        try {
            JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js != null) js.cancel(JOB_ID);
        } catch (Exception ignored) {
        }
    }

    /** État pour la page « École ». */
    static String state(Context c) {
        try {
            SharedPreferences p = prefs(c);
            JSONObject o = new JSONObject().put("on", on(c)).put("url", base(c)).put("login", p.getString("login", ""))
                    .put("at", p.getLong("at", 0)).put("err", p.getString("err", "")).put("notif", p.getBoolean("notif", true));
            try {
                o.put("me", new JSONObject(p.getString("me", "{}")));
            } catch (Exception ignored) {
            }
            o.put("feed", new JSONArray(p.getString("feed", "[]"))).put("feedErr", p.getString("feed_err", ""));
            o.put("msgs", new JSONArray(p.getString("msgs", "[]"))).put("msgErr", p.getString("msg_err", ""));
            o.put("hw", new JSONArray(p.getString("hw", "[]"))).put("hwErr", p.getString("hw_err", ""));
            o.put("words", new JSONArray(p.getString("words", "[]"))).put("wordErr", p.getString("word_err", ""));
            o.put("menus", new JSONArray(p.getString("menus", "[]")));
            return o.toString();
        } catch (Exception e) {
            return "{\"on\":false}";
        }
    }

    /* ---------- Vérification ---------- */

    static synchronized String check(Context c, boolean tell) {
        List<String> news = new ArrayList<>();
        SharedPreferences p = prefs(c);
        boolean notif = tell && p.getBoolean("notif", true);
        try {
            me(c);
        } catch (Exception e) {
            p.edit().putString("err", String.valueOf(e.getMessage())).apply();
            return String.valueOf(e.getMessage());
        }
        p.edit().remove("err").apply();
        try {
            feed(c, notif, news);
            p.edit().remove("feed_err").apply();
        } catch (Exception e) {
            p.edit().putString("feed_err", String.valueOf(e.getMessage())).apply();
        }
        try {
            words(c, notif, news);
            p.edit().remove("word_err").apply();
        } catch (Exception e) {
            p.edit().putString("word_err", String.valueOf(e.getMessage())).apply();
        }
        try {
            homeworks(c);
            p.edit().remove("hw_err").apply();
        } catch (Exception e) {
            p.edit().putString("hw_err", String.valueOf(e.getMessage())).apply();
        }
        try {
            messages(c, notif, news);
            p.edit().remove("msg_err").apply();
        } catch (Exception e) {
            p.edit().putString("msg_err", String.valueOf(e.getMessage())).apply();
        }
        try {
            menus(c);
        } catch (Exception ignored) {
        }
        p.edit().putLong("at", System.currentTimeMillis()).apply();
        if (notif && !news.isEmpty()) post(c, news);
        return "";
    }

    /** Fil des nouveautés (carnet de liaison, cahier de textes, blog, actualités…) → feed. */
    private static void feed(Context c, boolean tell, List<String> news) throws Exception {
        StringBuilder q = new StringBuilder("/timeline/lastNotifications?page=0");
        try {
            Object t = api(c, "GET", "/timeline/types", null);
            if (t instanceof JSONArray) for (int i = 0; i < ((JSONArray) t).length(); i++) q.append("&type=").append(enc(((JSONArray) t).optString(i)));
        } catch (Exception e) {
            if (String.valueOf(e.getMessage()).startsWith("session")) throw e;
        }
        Object o = api(c, "GET", q.toString(), null);
        JSONArray res = o instanceof JSONObject ? ((JSONObject) o).optJSONArray("results") : (JSONArray) o;
        JSONArray out = new JSONArray();
        if (res != null) for (int i = 0; i < res.length() && out.length() < 60; i++) {
            JSONObject n = res.optJSONObject(i);
            if (n == null) continue;
            long when = 0;
            Object d = n.opt("date");
            if (d instanceof JSONObject) when = ((JSONObject) d).optLong("$date", 0);
            else if (d instanceof Number) when = ((Number) d).longValue();
            JSONObject prm = n.optJSONObject("params");
            JSONObject pv = n.optJSONObject("preview");
            String uri = prm == null ? "" : (str(prm, "resourceUri").isEmpty() ? str(prm, "uri") : str(prm, "resourceUri"));
            out.put(new JSONObject().put("id", str(n, "_id").isEmpty() ? str(n, "id") : str(n, "_id")).put("type", str(n, "type")).put("etype", str(n, "event-type"))
                    .put("quand", when).put("html", str(n, "message")).put("apercu", pv == null ? "" : str(pv, "text"))
                    .put("imgs", pv == null || pv.optJSONArray("images") == null ? new JSONArray() : pv.getJSONArray("images"))
                    .put("post", prm == null ? "" : (str(prm, "postUri").isEmpty() ? uri : str(prm, "postUri")))
                    .put("de", prm == null ? "" : str(prm, "username")).put("uri", uri));
        }
        SharedPreferences p = prefs(c);
        JSONObject seen;
        try {
            seen = new JSONObject(p.getString("feed_seen", "{}"));
        } catch (Exception e) {
            seen = new JSONObject();
        }
        boolean first = !p.contains("feed_seen");
        JSONObject now = new JSONObject();
        for (int i = 0; i < out.length(); i++) {
            JSONObject n = out.getJSONObject(i);
            now.put(n.optString("id"), true);
            if (!first && !seen.has(n.optString("id"))) news.add(label(n.optString("type")) + " " + Notif.html(n.optString("html")).replaceAll("\\s+", " ").trim());
        }
        p.edit().putString("feed", out.toString()).putString("feed_seen", now.toString()).apply();
    }

    /** Carnet de liaison de chaque enfant (10 derniers mots) → words. */
    private static void words(Context c, boolean tell, List<String> news) throws Exception {
        JSONObject me = new JSONObject(prefs(c).getString("me", "{}"));
        String uid = me.optString("uid");
        if (uid.isEmpty()) throw new IOException("compte ONE inconnu");
        Object o = api(c, "GET", "/directory/user/" + enc(uid) + "/children", null);
        JSONArray structs = o instanceof JSONArray ? (JSONArray) o : new JSONArray();
        java.util.LinkedHashMap<String, String> kids = new java.util.LinkedHashMap<>();
        for (int i = 0; i < structs.length(); i++) {
            JSONArray ch = structs.optJSONObject(i) == null ? null : structs.getJSONObject(i).optJSONArray("children");
            if (ch != null) for (int k = 0; k < ch.length(); k++) {
                JSONObject x = ch.optJSONObject(k);
                if (x != null && !str(x, "id").isEmpty() && !kids.containsKey(str(x, "id")))
                    kids.put(str(x, "id"), str(x, "firstName").isEmpty() ? str(x, "displayName") : str(x, "firstName"));
            }
        }
        List<JSONObject> out = new ArrayList<>();
        for (java.util.Map.Entry<String, String> kid : kids.entrySet()) {
            Object l;
            try {
                l = api(c, "GET", "/schoolbook/list/0/" + enc(kid.getKey()), null);
            } catch (Exception e) {
                if (String.valueOf(e.getMessage()).contains("404")) throw new IOException("pas de carnet de liaison sur ce réseau ONE");
                throw e;
            }
            JSONArray ws = l instanceof JSONArray ? (JSONArray) l : new JSONArray();
            for (int i = 0; i < ws.length(); i++) {
                JSONObject w = ws.optJSONObject(i);
                if (w == null || w.opt("id") == null) continue;
                boolean signed = false;
                JSONArray ack = w.optJSONArray("acknowledgments");
                if (ack != null) for (int k = 0; k < ack.length(); k++)
                    if (ack.optJSONObject(k) != null && uid.equals(str(ack.getJSONObject(k), "owner"))) signed = true;
                String text = "";
                for (String k : new String[]{"text", "content", "body", "message"}) if (text.isEmpty()) text = str(w, k);
                out.add(new JSONObject().put("id", w.optString("id")).put("enfantId", kid.getKey()).put("enfant", kid.getValue())
                        .put("titre", str(w, "title")).put("d", str(w, "sending_date")).put("de", str(w, "owner_name"))
                        .put("cat", str(w, "category")).put("html", text).put("signe", signed)
                        .put("aSigner", !w.has("acknowledgment") || w.optBoolean("acknowledgment", true)));
            }
        }
        java.util.Collections.sort(out, (x, y) -> y.optString("d").compareTo(x.optString("d")));
        JSONArray keep = new JSONArray(out);
        SharedPreferences p = prefs(c);
        JSONObject seen;
        try {
            seen = new JSONObject(p.getString("word_seen", "{}"));
        } catch (Exception e) {
            seen = new JSONObject();
        }
        boolean first = !p.contains("word_seen");
        JSONObject now = new JSONObject();
        for (JSONObject w : out) {
            String key = w.optString("enfantId") + "/" + w.optString("id");
            now.put(key, true);
            if (!first && !seen.has(key)) news.add("📒 Carnet de " + w.optString("enfant") + " : " + w.optString("titre"));
        }
        p.edit().putString("words", keep.toString()).putString("word_seen", now.toString()).apply();
    }

    /** Menus de la cantine : mots du carnet de catégorie « cantine » et nouveautés (blog, actualités) qui parlent de menu → menus. */
    private static void menus(Context c) throws Exception {
        java.util.regex.Pattern menu = Skolengo.MENU;
        JSONArray out = new JSONArray();
        JSONArray ws = new JSONArray(prefs(c).getString("words", "[]"));
        for (int i = 0; i < ws.length() && out.length() < 8; i++) {
            JSONObject w = ws.getJSONObject(i);
            if (w.optString("cat").toLowerCase().contains("canteen") || w.optString("cat").toLowerCase().contains("cantine") || menu.matcher(w.optString("titre")).find())
                out.put(new JSONObject().put("titre", w.optString("titre")).put("d", w.optString("d")).put("html", w.optString("html")).put("source", "Carnet de liaison"));
        }
        JSONArray fd = new JSONArray(prefs(c).getString("feed", "[]"));
        for (int i = 0; i < fd.length() && out.length() < 8; i++) {
            JSONObject f = fd.getJSONObject(i);
            String txt = Notif.html(f.optString("html")) + " " + f.optString("apercu");
            if (f.optString("type").toUpperCase().contains("SCHOOLBOOK") || !menu.matcher(txt).find()) continue;
            JSONObject m = new JSONObject().put("titre", Notif.html(f.optString("html")).replaceAll("\\s+", " ").trim()).put("quand", f.optLong("quand"))
                    .put("html", f.optString("apercu")).put("source", f.optString("type").toUpperCase().contains("BLOG") ? "Blog de l'école" : "Actualités");
            java.util.LinkedHashSet<String> imgs = new java.util.LinkedHashSet<>();
            JSONArray pi = f.optJSONArray("imgs");
            if (pi != null) for (int k = 0; k < pi.length(); k++) imgs.add(full(c, pi.optString(k).replaceAll("[?&]thumbnail=[^&]*", "")));
            // billet de blog complet : titre, texte et toutes les images (« MENU Novembre » + photo du menu)
            java.util.regex.Matcher bm = java.util.regex.Pattern.compile("/blog[^\\s\"]*?/([0-9a-fA-F-]{20,})/([0-9a-fA-F-]{20,})").matcher(f.optString("post") + " " + f.optString("uri"));
            if (bm.find()) try {
                Object po = api(c, "GET", "/blog/post/" + enc(bm.group(1)) + "/" + enc(bm.group(2)), null);
                if (po instanceof JSONObject) {
                    JSONObject post = (JSONObject) po;
                    if (!str(post, "title").isEmpty()) m.put("titre", str(post, "title"));
                    String content = str(post, "content");
                    if (!content.isEmpty()) {
                        m.put("html", content.replaceAll("(?is)<img[^>]*>", ""));
                        java.util.regex.Matcher im = java.util.regex.Pattern.compile("(?i)<img[^>]+src=\"([^\"]+)\"").matcher(content);
                        while (im.find()) imgs.add(full(c, im.group(1).replace("&amp;", "&").replaceAll("[?&]thumbnail=[^&]*", "")));
                    }
                }
            } catch (Exception e) {
                if (String.valueOf(e.getMessage()).startsWith("session")) throw e;
            }
            m.put("imgs", new JSONArray(imgs));
            // lecture de la photo : sens (pour l'afficher droite) et, si c'est un menu de la semaine, le tableau
            if (!imgs.isEmpty()) {
                String u0 = imgs.iterator().next();
                JSONObject cache = ocrCache(c), e0 = cache.optJSONObject(u0);
                if (e0 == null) {
                    byte[] raw = fetch(c, u0);
                    if (raw != null) {
                        JSONArray tab = MenuOcr.read(c, raw);
                        Integer dg = MenuOcr.DEG.get();
                        if (tab.length() > 0 || (dg != null && dg >= 0)) {
                            e0 = new JSONObject().put("rot", dg == null ? -1 : dg).put("table", tab);
                            cache.put(u0, e0);
                            java.util.Iterator<String> it = cache.keys();
                            while (cache.length() > 20 && it.hasNext()) {
                                it.next();
                                it.remove();
                            }
                            prefs(c).edit().putString("ocr", cache.toString()).apply();
                        }
                    }
                }
                if (e0 != null && e0.optJSONArray("table") != null && e0.getJSONArray("table").length() > 0) m.put("table", e0.getJSONArray("table")).put("ocr", true);
            }
            out.put(m);
        }
        prefs(c).edit().putString("menus", out.toString()).apply();
    }

    private static String full(Context c, String u) {
        return u.startsWith("http") ? u : base(c) + (u.startsWith("/") ? "" : "/") + u;
    }

    /** Fichier image de ONE (avec la session) ; null si impossible. */
    static byte[] fetch(Context c, String url) {
        try {
            if (!url.startsWith(base(c) + "/")) return null;
            for (int attempt = 0; attempt < 2; attempt++) {
                if (cookie(c, "oneSessionId").isEmpty()) login(c);
                HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
                h.setInstanceFollowRedirects(false);
                h.setConnectTimeout(20000);
                h.setReadTimeout(30000);
                h.setRequestProperty("Cookie", cookieHeader(c));
                int code = h.getResponseCode();
                if ((code / 100 == 3 || code == 401) && attempt == 0) {
                    h.disconnect();
                    prefs(c).edit().remove("cookies").apply();
                    continue;
                }
                if (code != 200) return null;
                String type = h.getContentType() == null ? "" : h.getContentType();
                if (!type.startsWith("image/")) return null;
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                try (InputStream in = h.getInputStream()) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0 && o.size() < 12 * 1024 * 1024) o.write(buf, 0, n);
                }
                return o.toByteArray();
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static JSONObject ocrCache(Context c) {
        try {
            return new JSONObject(prefs(c).getString("ocr", "{}"));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    /** Image de ONE → « data:… », remise droite si son sens est connu ; gardée en cache. "" si impossible. */
    static String image(Context c, String url) {
        try {
            JSONObject oc = ocrCache(c).optJSONObject(url);
            int deg = oc == null ? -1 : oc.optInt("rot", -1);
            java.io.File dir = new java.io.File(c.getCacheDir(), "one_img");
            if (!dir.exists()) dir.mkdirs();
            java.io.File f = new java.io.File(dir, Integer.toHexString(url.hashCode()) + "_" + deg + ".b64");
            if (f.exists() && f.length() > 0) {
                byte[] b = new byte[(int) f.length()];
                try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                    int off = 0, n;
                    while (off < b.length && (n = in.read(b, off, b.length - off)) > 0) off += n;
                }
                return new String(b, StandardCharsets.UTF_8);
            }
            byte[] raw = fetch(c, url);
            if (raw == null) return "";
            byte[] b = MenuOcr.rotate(raw, deg);
            String data = "data:image/jpeg;base64," + android.util.Base64.encodeToString(b, android.util.Base64.NO_WRAP);
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(f)) {
                out.write(data.getBytes(StandardCharsets.UTF_8));
            }
            return data;
        } catch (Exception e) {
            return "";
        }
    }

    /** Signe un mot du carnet de liaison (« J'ai lu »). "" si c'est fait, sinon l'erreur. */
    static synchronized String sign(Context c, String wordId, String childId) {
        try {
            String path = "/schoolbook/relation/acknowledge/" + enc(wordId) + "/" + enc(childId);
            try {
                api(c, "PUT", path, "{}");
            } catch (Exception e) {
                if (String.valueOf(e.getMessage()).startsWith("session")) throw e;
                api(c, "POST", path, "{}");
            }
            JSONArray ws = new JSONArray(prefs(c).getString("words", "[]"));
            for (int i = 0; i < ws.length(); i++)
                if (wordId.equals(ws.getJSONObject(i).optString("id")) && childId.equals(ws.getJSONObject(i).optString("enfantId"))) ws.getJSONObject(i).put("signe", true);
            prefs(c).edit().putString("words", ws.toString()).apply();
            return "";
        } catch (Exception e) {
            return String.valueOf(e.getMessage());
        }
    }

    /** Cahier(s) de textes : jours et séances (matière + texte HTML) → hw, du plus récent au plus ancien.
     *  /homeworks/list donne les cahiers, /homeworks/get/{id} un cahier avec « data » = liste de jours. */
    private static void homeworks(Context c) throws Exception {
        Object o = api(c, "GET", "/homeworks/list", null);
        JSONArray books = o instanceof JSONArray ? (JSONArray) o : new JSONArray();
        List<JSONObject> out = new ArrayList<>();
        for (int i = 0; i < books.length() && i < 10; i++) {
            JSONObject b = books.optJSONObject(i);
            if (b == null || b.optInt("trashed", 0) != 0 || b.optBoolean("trashed", false)) continue;
            String id = str(b, "_id");
            if (id.isEmpty()) continue;
            String book = str(b, "title").isEmpty() ? str(b, "name") : str(b, "title");
            Object full = api(c, "GET", "/homeworks/get/" + enc(id), null);
            JSONArray days = null;
            if (full instanceof JSONObject) {
                JSONObject fb = (JSONObject) full;
                days = fb.optJSONArray("data");
                if (days == null && fb.optJSONObject("data") != null) days = fb.getJSONObject("data").optJSONArray("days");
            }
            if (days == null) continue;
            for (int k = 0; k < days.length(); k++) {
                JSONObject d = days.optJSONObject(k);
                if (d == null) continue;
                String date = str(d, "date");
                JSONArray en = d.optJSONArray("entries");
                if (en == null || date.length() < 10) continue;
                for (int j = 0; j < en.length(); j++) {
                    JSONObject e = en.optJSONObject(j);
                    if (e == null) continue;
                    out.add(new JSONObject().put("d", date.substring(0, 10)).put("titre", str(e, "title").trim())
                            .put("html", str(e, "value")).put("cahier", book));
                }
            }
        }
        java.util.Collections.sort(out, (x, y) -> y.optString("d").compareTo(x.optString("d")));
        JSONArray keep = new JSONArray();
        for (int i = 0; i < out.size() && i < 120; i++) keep.put(out.get(i));
        prefs(c).edit().putString("hw", keep.toString()).apply();
    }

    static String label(String type) {
        String t = type.toUpperCase();
        if (t.contains("SCHOOLBOOK")) return "📒";
        if (t.contains("HOMEWORK") || t.contains("DIARY")) return "📚";
        if (t.contains("BLOG")) return "📰";
        if (t.contains("NEWS") || t.contains("ACTUALITE")) return "📣";
        if (t.contains("MESSAGERIE") || t.contains("CONVERSATION")) return "✉️";
        if (t.contains("WORKSPACE")) return "📁";
        return "🔔";
    }

    /** Boîte de réception → msgs (nouvelle messagerie, sinon l'ancienne). */
    private static void messages(Context c, boolean tell, List<String> news) throws Exception {
        JSONArray out = new JSONArray();
        JSONArray list = null;
        boolean v2 = false;
        try {
            Object o = api(c, "GET", "/conversation/api/folders/inbox/messages?page=0&page_size=20&unread=false", null);
            if (o instanceof JSONArray) {
                list = (JSONArray) o;
                v2 = true;
            }
        } catch (Exception e) {
            if (String.valueOf(e.getMessage()).startsWith("session")) throw e;
        }
        if (list == null) {
            Object o = api(c, "GET", "/conversation/list/INBOX?page=0&unread=false", null);
            list = o instanceof JSONArray ? (JSONArray) o : new JSONArray();
        }
        for (int i = 0; i < list.length(); i++) {
            JSONObject m = list.optJSONObject(i);
            if (m == null) continue;
            String from = "";
            Object f = m.opt("from");
            if (f instanceof JSONObject) from = str((JSONObject) f, "displayName");
            else if (f instanceof String) from = displayName(m, (String) f);
            Object d = m.opt("date");
            long when = d instanceof Number ? ((Number) d).longValue() : 0;
            boolean unread = m.optBoolean("unread", false);
            out.put(new JSONObject().put("id", str(m, "id")).put("sujet", str(m, "subject")).put("de", from).put("quand", when)
                    .put("lu", !unread).put("pj", m.optBoolean("hasAttachment", false)).put("v2", v2));
        }
        SharedPreferences p = prefs(c);
        JSONObject seen;
        try {
            seen = new JSONObject(p.getString("msg_seen", "{}"));
        } catch (Exception e) {
            seen = new JSONObject();
        }
        boolean first = !p.contains("msg_seen");
        JSONObject now = new JSONObject();
        for (int i = 0; i < out.length(); i++) {
            JSONObject m = out.getJSONObject(i);
            now.put(m.optString("id"), true);
            if (!first && !seen.has(m.optString("id")) && !m.optBoolean("lu"))
                news.add("✉️ " + (m.optString("de").isEmpty() ? "" : m.optString("de") + " : ") + m.optString("sujet"));
        }
        p.edit().putString("msgs", out.toString()).putString("msg_seen", now.toString()).apply();
    }

    private static String displayName(JSONObject m, String id) {
        JSONArray dn = m.optJSONArray("displayNames");
        if (dn != null) for (int i = 0; i < dn.length(); i++) {
            JSONArray x = dn.optJSONArray(i);
            if (x != null && id.equals(x.optString(0))) return x.optString(1);
        }
        return "";
    }

    /** Message complet, au même format que Skolengo.readMessage. */
    static synchronized String read(Context c, String id) {
        try {
            JSONObject m = null;
            boolean v2 = false;
            try {
                Object o = api(c, "GET", "/conversation/api/messages/" + enc(id), null);
                if (o instanceof JSONObject && ((JSONObject) o).has("body")) {
                    m = (JSONObject) o;
                    v2 = true;
                }
            } catch (Exception e) {
                if (String.valueOf(e.getMessage()).startsWith("session")) throw e;
            }
            if (m == null) {
                Object o = api(c, "GET", "/conversation/message/" + enc(id), null);
                m = o instanceof JSONObject ? (JSONObject) o : new JSONObject();
            }
            String from = "";
            Object f = m.opt("from");
            if (f instanceof JSONObject) from = str((JSONObject) f, "displayName");
            else if (f instanceof String) from = displayName(m, (String) f);
            JSONArray pj = new JSONArray();
            JSONArray at = m.optJSONArray("attachments");
            if (at != null) for (int i = 0; i < at.length(); i++) {
                JSONObject a = at.optJSONObject(i);
                if (a == null) continue;
                String aid = str(a, "id");
                pj.put(new JSONObject().put("nom", str(a, "filename").isEmpty() ? str(a, "name") : str(a, "filename")).put("taille", a.optLong("size", 0))
                        .put("url", base(c) + (v2 ? "/conversation/api/messages/" + enc(id) + "/attachments/" + enc(aid) : "/conversation/message/" + enc(id) + "/attachment/" + enc(aid))));
            }
            Object d = m.opt("date");
            String quand = d instanceof Number ? new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", java.util.Locale.FRANCE).format(new java.util.Date(((Number) d).longValue())) : "";
            JSONArray parts = new JSONArray().put(new JSONObject().put("de", from).put("quand", quand).put("html", str(m, "body")).put("pj", pj));
            // marqué lu dans la liste locale (ONE le marque lu à l'ouverture)
            try {
                JSONArray ms = new JSONArray(prefs(c).getString("msgs", "[]"));
                for (int i = 0; i < ms.length(); i++) if (id.equals(ms.getJSONObject(i).optString("id"))) ms.getJSONObject(i).put("lu", true);
                prefs(c).edit().putString("msgs", ms.toString()).apply();
            } catch (Exception ignored) {
            }
            return new JSONObject().put("ok", true).put("id", id).put("parts", parts).put("reply", !from.isEmpty())
                    .put("fromId", f instanceof JSONObject ? str((JSONObject) f, "id") : f instanceof String ? (String) f : "")
                    .put("sujet", str(m, "subject")).toString();
        } catch (Exception e) {
            try {
                return new JSONObject().put("ok", false).put("id", id).put("err", String.valueOf(e.getMessage())).toString();
            } catch (Exception ignored) {
                return "{\"ok\":false}";
            }
        }
    }

    /** Répond à l'expéditeur d'un message. "" si envoyé, sinon l'erreur. */
    static synchronized String reply(Context c, String id, String text) {
        try {
            String t = text == null ? "" : text.trim();
            if (t.isEmpty()) throw new IOException("message vide");
            JSONObject r = new JSONObject(read(c, id));
            if (!r.optBoolean("ok")) throw new IOException(r.optString("err", "message introuvable"));
            String to = r.optString("fromId");
            if (to.isEmpty()) throw new IOException("expéditeur inconnu");
            StringBuilder html = new StringBuilder();
            for (String line : t.split("\n", -1))
                html.append("<p>").append(line.isEmpty() ? "<br>" : line.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")).append("</p>");
            String subj = r.optString("sujet");
            if (!subj.toLowerCase().startsWith("re")) subj = "Re : " + subj;
            JSONObject body = new JSONObject().put("subject", subj).put("body", html.toString()).put("to", new JSONArray().put(to))
                    .put("cc", new JSONArray()).put("cci", new JSONArray());
            api(c, "POST", "/conversation/send?In-Reply-To=" + enc(id), body.toString());
            return "";
        } catch (Exception e) {
            return String.valueOf(e.getMessage());
        }
    }

    /** Pièce jointe → Téléchargements (avec le cookie de session). */
    static String download(Context c, String url, String name) {
        try {
            if (!url.startsWith(base(c) + "/")) throw new IOException("adresse refusée");
            if (cookie(c, "oneSessionId").isEmpty()) login(c);
            String safe = name.replaceAll("[\\\\/:*?\"<>|]", "_");
            if (safe.isEmpty()) safe = "piece-jointe";
            android.app.DownloadManager dm = (android.app.DownloadManager) c.getSystemService(Context.DOWNLOAD_SERVICE);
            dm.enqueue(new android.app.DownloadManager.Request(android.net.Uri.parse(url)).addRequestHeader("Cookie", cookieHeader(c))
                    .setTitle(safe).setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalPublicDir(android.os.Environment.DIRECTORY_DOWNLOADS, safe));
            return "";
        } catch (Exception e) {
            return String.valueOf(e.getMessage());
        }
    }

    /* ---------- Notifications et tâche périodique ---------- */

    private static void post(Context c, List<String> lines) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        PendingIntent pi = PendingIntent.getActivity(c, 44, new Intent(c, MainActivity.class).putExtra("page", "ecole").addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        try {
            nm.notify(NOTIF_ID, Notif.builder(c, CANAL, "École (ONE)", NotificationManager.IMPORTANCE_DEFAULT).setSmallIcon(R.drawable.ic_notif)
                    .setContentTitle(lines.size() == 1 ? "École : nouveauté" : "École : " + lines.size() + " nouveautés").setContentText(lines.get(0))
                    .setStyle(new Notification.BigTextStyle().bigText(android.text.TextUtils.join("\n", lines))).setContentIntent(pi).setAutoCancel(true).build());
        } catch (SecurityException ignored) {
        }
    }

    static void schedule(Context c) {
        try {
            JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js == null || Notif.pending(js, JOB_ID)) return;
            js.schedule(new JobInfo.Builder(JOB_ID, new ComponentName(c, One.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPeriodic(60 * 60 * 1000L)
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
        if (!on(c)) return false;
        new Thread(() -> {
            try {
                check(c, true);
            } catch (Exception e) {
                prefs(c).edit().putString("err", String.valueOf(e.getMessage())).apply();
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
