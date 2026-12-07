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
        prefs(c).edit().remove("sko_lessons").remove("sko_seen").remove("sko_at").remove("sko_err").remove("sko_hw").remove("sko_hw_err")
                .remove("sko_msgs").remove("sko_msg_seen").remove("sko_msg_err").remove("sko_inbox").remove("sko_early").remove("sko_hw_told")
                .remove("sko_notes").remove("sko_moys").remove("sko_note_seen").remove("sko_note_err").remove("sko_abs").remove("sko_abs_seen").remove("sko_abs_err").remove("sko_period_fallback").remove("sko_note_period").remove("sko_hist").remove("sko_hist_day").remove("sko_hist_cur").remove("sko_evts").remove("sko_evt_seen").remove("sko_evt_err").remove("sko_menus").remove("sko_menu_err").remove("sko_ocr").remove("sko_rot").apply();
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
        boolean on = !"false".equals(prefs(c).getString("sko_notif", null));
        if (tell && !news.isEmpty() && on) notify(c, news);
        // sortie anticipée : le dernier cours d'un jour à venir est annulé
        try {
            earlyExit(c, out, tell && on, first);
        } catch (Exception ignored) {
        }
        // devoirs (module parfois désactivé par l'établissement : on ignore les erreurs)
        try {
            homework(c, st, sid, from, to, inc);
            if (tell && on) homeworkReminder(c);
        } catch (Exception e) {
            prefs(c).edit().putString("sko_hw_err", String.valueOf(e.getMessage())).apply();
        }
        // messagerie
        try {
            messages(c, st, tell && on);
        } catch (Exception e) {
            prefs(c).edit().putString("sko_msg_err", String.valueOf(e.getMessage())).apply();
        }
        // notes
        try {
            notes(c, st, sid, tell && on);
        } catch (Exception e) {
            prefs(c).edit().putString("sko_note_err", String.valueOf(e.getMessage())).apply();
        }
        // absences et retards
        try {
            absences(c, st, sid, tell && on);
        } catch (Exception e) {
            prefs(c).edit().putString("sko_abs_err", String.valueOf(e.getMessage())).apply();
        }
        // menus de la cantine (publiés dans les actualités de l'établissement)
        try {
            menus(c, st);
        } catch (Exception e) {
            if ("RECONNEXION".equals(e.getMessage())) throw e;
            prefs(c).edit().putString("sko_menu_err", String.valueOf(e.getMessage())).apply();
        }
        // observations et punitions
        try {
            events(c, st, sid, tell && on);
        } catch (Exception e) {
            if ("RECONNEXION".equals(e.getMessage())) throw e;
            prefs(c).edit().putString("sko_evt_err", String.valueOf(e.getMessage())).apply();
        }
        return news;
    }

    private static Map<String, JSONObject> included(JSONObject r) throws Exception {
        Map<String, JSONObject> inc = new HashMap<>();
        JSONArray in = r.optJSONArray("included");
        if (in != null) for (int i = 0; i < in.length(); i++) inc.put(in.getJSONObject(i).optString("type") + "/" + in.getJSONObject(i).optString("id"), in.getJSONObject(i));
        return inc;
    }

    private static JSONObject rel1(JSONObject o, String name, Map<String, JSONObject> inc) {
        JSONObject r = o == null ? null : o.optJSONObject("relationships");
        JSONObject d = r == null || r.optJSONObject(name) == null ? null : r.optJSONObject(name).optJSONObject("data");
        return d == null ? null : inc.get(d.optString("type") + "/" + d.optString("id"));
    }

    /** Titre d'une évaluation : titre, sinon thème, sinon sous-matière (« participation 2 »). */
    private static String evTitle(JSONObject ev, JSONObject ea, Map<String, JSONObject> inc) {
        for (String k : new String[]{"title", "topic"}) {
            String t = ea.isNull(k) ? "" : ea.optString(k, "");
            if (!t.isEmpty() && !"null".equals(t)) return t;
        }
        JSONObject ss = rel1(ev, "subSubject", inc);
        return ss == null || ss.optJSONObject("attributes") == null ? "" : ss.optJSONObject("attributes").optString("label", "");
    }

    private static String num(double v) {
        if (Double.isNaN(v)) return "";
        String t = String.format(Locale.FRANCE, "%.2f", v).replaceAll("0+$", "").replaceAll(",$", "");
        return t;
    }

    /** Notes de la période en cours → sko_notes ; prévient des nouvelles. */
    /** Réponse « evaluation-services » → {notes, moyennes par matière}. */
    private static JSONArray[] parse(JSONObject r) throws Exception {
        Map<String, JSONObject> inc = included(r);
        JSONArray data = r.optJSONArray("data"), out = new JSONArray(), moys = new JSONArray();
        SimpleDateFormat day = new SimpleDateFormat("yyyy-MM-dd", Locale.FRANCE);
        day.setTimeZone(TimeZone.getTimeZone("Europe/Paris"));
        if (data != null) for (int i = 0; i < data.length(); i++) {
            JSONObject svc = data.getJSONObject(i), sa = svc.optJSONObject("attributes");
            double sumN = 0, sumC = 0;   // moyenne de secours, calculée à partir des notes (sur 20, coefficients des devoirs)
            JSONObject subj = rel1(svc, "subject", inc);
            String subject = subj == null || subj.optJSONObject("attributes") == null ? "" : subj.getJSONObject("attributes").optString("label", "");
            double avg = sa == null || sa.isNull("studentAverage") ? Double.NaN : sa.optDouble("studentAverage", Double.NaN);
            JSONObject rels = svc.optJSONObject("relationships");
            JSONArray evs = rels == null || rels.optJSONObject("evaluations") == null ? null : rels.getJSONObject("evaluations").optJSONArray("data");
            if (evs == null) continue;
            for (int j = 0; j < evs.length(); j++) {
                JSONObject ev = inc.get(evs.getJSONObject(j).optString("type") + "/" + evs.getJSONObject(j).optString("id"));
                if (ev == null || ev.optJSONObject("attributes") == null) continue;
                JSONObject ea = ev.getJSONObject("attributes");
                JSONObject res = rel1(ev, "evaluationResult", inc);
                JSONObject ra = res == null ? null : res.optJSONObject("attributes");
                double mark = ra == null || ra.isNull("mark") ? Double.NaN : ra.optDouble("mark", Double.NaN);
                String reason = ra == null ? "" : ra.optString("nonEvaluationReason", "");
                if ("null".equals(reason)) reason = "";
                double sc = ea.optDouble("scale", 20), ce = ea.isNull("coefficient") ? 1 : ea.optDouble("coefficient", 1);
                if (!Double.isNaN(mark) && sc > 0 && ce > 0) {
                    sumN += mark / sc * 20 * ce;
                    sumC += ce;
                }
                Date dt = iso(ea.optString("dateTime"));
                out.put(new JSONObject().put("id", ev.optString("id")).put("d", dt == null ? "" : day.format(dt)).put("t", subject)
                        .put("titre", evTitle(ev, ea, inc))
                        .put("note", Double.isNaN(mark) ? reason : num(mark)).put("sur", num(ea.optDouble("scale", Double.NaN)))
                        .put("moyClasse", num(ea.isNull("average") ? Double.NaN : ea.optDouble("average", Double.NaN))).put("moy", num(avg)));
            }
            double scaleS = sa == null ? 20 : sa.optDouble("scale", 20);
            double moy20 = !Double.isNaN(avg) && scaleS > 0 ? avg / scaleS * 20 : sumC > 0 ? sumN / sumC : Double.NaN;
            double coef = sa == null || sa.isNull("coefficient") ? 1 : sa.optDouble("coefficient", 1);
            if (!Double.isNaN(moy20)) moys.put(new JSONObject().put("t", subject).put("moy", Math.round(moy20 * 100) / 100.0)
                    .put("coef", coef).put("calc", Double.isNaN(avg)));
        }
        return new JSONArray[]{out, moys};
    }

    /** Trimestres précédents (notes et moyennes) → sko_hist ; relus au plus une fois par jour, ils ne bougent presque plus. */
    private static void history(Context c, JSONObject st, String sid, List<JSONObject> periods, String current, String form) throws Exception {
        String today = ymd(Calendar.getInstance());
        if (today.equals(prefs(c).getString("sko_hist_day", "")) && current.equals(prefs(c).getString("sko_hist_cur", ""))) return;
        JSONArray hist = new JSONArray();
        boolean after = false;
        for (JSONObject p : periods) {   // du plus récent au plus ancien
            String id = p.optString("id");
            if (id.equals(current)) {
                after = true;
                continue;
            }
            if (!after) continue;           // période plus récente que celle affichée : rien à montrer
            JSONObject pa = p.optJSONObject("attributes");
            JSONObject h = new JSONObject().put("id", id).put("label", pa == null ? "" : pa.optString("label", ""));
            try {
                JSONArray[] pr = parse(api(c, st, "/evaluation-services?filter%5Bstudent.id%5D=" + enc(sid) + "&filter%5Bperiod.id%5D=" + enc(id) + form));
                h.put("notes", pr[0]).put("moys", pr[1]);
            } catch (Exception e) {
                if ("RECONNEXION".equals(e.getMessage())) throw e;
                h.put("err", String.valueOf(e.getMessage()));
            }
            hist.put(h);
        }
        prefs(c).edit().putString("sko_hist", hist.toString()).putString("sko_hist_day", today).putString("sko_hist_cur", current).apply();
    }

    private static void notes(Context c, JSONObject st, String sid, boolean tell) throws Exception {
        // 1. Réglages des notes et périodes (plusieurs formes de requête : certains collèges renvoient 500 sur l'une)
        String q = "/evaluations-settings?filter%5Bstudent.id%5D=" + enc(sid) + "&page%5Blimit%5D=20&page%5Boffset%5D=0";
        JSONObject es = null;
        Exception esErr = null;
        for (String incl : new String[]{"&include=periods,skillsSetting,skillsSetting.skillAcquisitionColors", "&include=periods", ""}) {
            try {
                es = api(c, st, q + incl);
                break;
            } catch (Exception e) {
                if ("RECONNEXION".equals(e.getMessage())) throw e;
                esErr = e;
            }
        }
        if (es == null) throw new IOException("réglages des notes : " + esErr.getMessage());
        boolean details = true, skills = false;
        JSONArray sd0 = es.optJSONArray("data");
        if (sd0 != null && sd0.length() > 0 && sd0.optJSONObject(0) != null && sd0.getJSONObject(0).optJSONObject("attributes") != null) {
            JSONObject sa0 = sd0.getJSONObject(0).getJSONObject("attributes");
            details = sa0.optBoolean("evaluationsDetailsAvailable", true);
            skills = sa0.optBoolean("skillsEnabled", false);
        }
        // périodes commencées, la plus récente d'abord ; la période en cours en tête
        List<JSONObject> periods = new ArrayList<>();
        JSONArray in = es.optJSONArray("included");
        String today = ymd(Calendar.getInstance());
        if (in != null) for (int i = 0; i < in.length(); i++) {
            JSONObject pr = in.getJSONObject(i), a = pr.optJSONObject("attributes");
            if (a == null || !"period".equalsIgnoreCase(pr.optString("type"))) continue;
            String sd = a.optString("startDate", "");
            if (sd.isEmpty() || sd.compareTo(today) <= 0) periods.add(pr);
        }
        java.util.Collections.sort(periods, (x, y) -> y.optJSONObject("attributes").optString("startDate", "").compareTo(x.optJSONObject("attributes").optString("startDate", "")));
        if (periods.isEmpty() && !prefs(c).getString("sko_period_fallback", "").isEmpty())
            periods.add(new JSONObject().put("id", prefs(c).getString("sko_period_fallback", "")).put("attributes", new JSONObject()));
        if (periods.isEmpty()) throw new IOException("aucune période de notes publiée par le collège");
        // 2. Notes : période en cours puis précédentes, plusieurs formes de requête, pages de 20
        // Formes de requête : Skolengo répond 500 si on ne précise pas les champs voulus (« fields[...] »).
        String F = "&fields%5BevaluationService%5D=coefficient,average,studentAverage,scale,subject,teachers"
                + "&fields%5BevaluationResult%5D=mark,nonEvaluationReason,subSkillsEvaluationResults"
                + "&fields%5BsubSkillEvaluationResult%5D=level,subSkill&fields%5BsubSkill%5D=shortLabel,label&fields%5Bsubject%5D=label,color";
        String[] forms = {
                "&include=subject,teachers,evaluations,evaluations.evaluationResult,evaluations.evaluationResult.subSkillsEvaluationResults,evaluations.evaluationResult.subSkillsEvaluationResults.subSkill,evaluations.subSkills,evaluations.subSubject"
                        + F + "&fields%5Bevaluation%5D=title,topic,dateTime,coefficient,average,scale,evaluationResult,subSkills,subSubject&fields%5BsubSubject%5D=label",
                "&include=subject,teachers,evaluations,evaluations.evaluationResult,evaluations.evaluationResult.subSkillsEvaluationResults,evaluations.evaluationResult.subSkillsEvaluationResults.subSkill,evaluations.subSkills"
                        + F + "&fields%5Bevaluation%5D=title,topic,dateTime,coefficient,average,scale,evaluationResult,subSkills",
                "&include=subject,evaluations,evaluations.evaluationResult&page%5Blimit%5D=20&page%5Boffset%5D=0"};
        JSONObject r = null;
        Exception last = null;
        String pid = "", plabel = "";
        int form0 = 0;
        search:
        for (int pi = 0; pi < Math.min(3, periods.size()); pi++) {
            String id = periods.get(pi).optString("id");
            for (int fi = 0; fi < forms.length; fi++) {
                try {
                    r = api(c, st, "/evaluation-services?filter%5Bstudent.id%5D=" + enc(sid) + "&filter%5Bperiod.id%5D=" + enc(id) + forms[fi]);
                    pid = id;
                    form0 = fi;
                    JSONObject pa = periods.get(pi).optJSONObject("attributes");
                    plabel = pa == null ? "" : pa.optString("label", "");
                    break search;
                } catch (Exception e) {
                    if ("RECONNEXION".equals(e.getMessage())) throw e;
                    last = e;
                }
            }
        }
        if (r == null) {
            if (!details) throw new IOException("le collège ne publie pas le détail des notes dans Skolengo");
            throw new IOException("Skolengo refuse la liste des notes" + (skills ? " (collège évalué par compétences ?)" : "")
                    + " — " + (last == null ? "" : last.getMessage()) + ". Nouvel essai au prochain contrôle.");
        }
        prefs(c).edit().putString("sko_period_fallback", pid).putString("sko_note_period", plabel).apply();
        JSONArray[] pr = parse(r);
        JSONArray out = pr[0], moys = pr[1];
        try {
            history(c, st, sid, periods, pid, forms[form0]);
        } catch (Exception e) {
            if ("RECONNEXION".equals(e.getMessage())) throw e;
        }
        prefs(c).edit().putString("sko_moys", moys.toString()).apply();
        JSONObject seen;
        try {
            seen = new JSONObject(prefs(c).getString("sko_note_seen", "{}"));
        } catch (Exception ex) {
            seen = new JSONObject();
        }
        boolean first = !prefs(c).contains("sko_note_seen");
        JSONObject now = new JSONObject();
        List<String> news = new ArrayList<>();
        for (int i = 0; i < out.length(); i++) {
            JSONObject n = out.getJSONObject(i);
            if (n.optString("note").isEmpty()) continue;
            String key = n.optString("id") + "@" + n.optString("note");
            now.put(key, true);
            if (!seen.has(key) && !first)
                news.add("📝 " + n.optString("t") + " : " + n.optString("note") + (n.optString("sur").isEmpty() ? "" : "/" + n.optString("sur"))
                        + (n.optString("titre").isEmpty() ? "" : " (" + n.optString("titre") + ")") + (n.optString("moy").isEmpty() ? "" : " · moyenne " + n.optString("moy")));
        }
        prefs(c).edit().putString("sko_notes", out.toString()).putString("sko_note_seen", now.toString()).remove("sko_note_err").apply();
        String kid = Perso.get(c).optString("busKid", "");
        if (tell && !news.isEmpty()) post(c, NOTIF_ID + 4, (news.size() == 1 ? "Nouvelle note" : news.size() + " nouvelles notes") + (kid.isEmpty() ? "" : " — " + kid), news, "edt", null);
    }

    static final java.util.regex.Pattern MENU = java.util.regex.Pattern.compile("menu|cantine|restauration|r[ée]fectoire|demi-pension|self", java.util.regex.Pattern.CASE_INSENSITIVE);

    /** Actualités de l'établissement qui parlent de menus / cantine → sko_menus (avec pièces jointes). */
    private static void menus(Context c, JSONObject st) throws Exception {
        JSONObject r = api(c, st, "/schools-info?include=illustration,attachments&page%5Blimit%5D=20&page%5Boffset%5D=0");
        Map<String, JSONObject> inc = included(r);
        JSONArray data = r.optJSONArray("data"), out = new JSONArray();
        if (data != null) for (int i = 0; i < data.length() && out.length() < 8; i++) {
            JSONObject n = data.getJSONObject(i), a = n.optJSONObject("attributes");
            if (a == null) continue;
            String title = str(a, "title"), body = str(a, "content").isEmpty() ? str(a, "shortContent") : str(a, "content");
            if (!MENU.matcher(title).find() && !MENU.matcher(Notif.html(body)).find()) continue;
            JSONArray pj = new JSONArray();
            JSONObject rels = n.optJSONObject("relationships");
            JSONArray at = rels == null || rels.optJSONObject("attachments") == null ? null : rels.getJSONObject("attachments").optJSONArray("data");
            if (at == null || at.length() == 0) try {   // les pièces jointes ne viennent parfois qu'avec l'actualité seule
                JSONObject one = api(c, st, "/schools-info/" + enc(n.optString("id")) + "?include=attachments");
                inc.putAll(included(one));
                JSONObject d1 = one.optJSONObject("data"), r1 = d1 == null ? null : d1.optJSONObject("relationships");
                at = r1 == null || r1.optJSONObject("attachments") == null ? null : r1.getJSONObject("attachments").optJSONArray("data");
            } catch (Exception e) {
                if ("RECONNEXION".equals(e.getMessage())) throw e;
            }
            if (at != null) for (int j = 0; j < at.length(); j++) {
                JSONObject f = inc.get(at.getJSONObject(j).optString("type") + "/" + at.getJSONObject(j).optString("id"));
                JSONObject fa = f == null ? null : f.optJSONObject("attributes");
                if (fa != null && !str(fa, "url").isEmpty())
                    pj.put(new JSONObject().put("nom", str(fa, "name").isEmpty() ? "menu" : str(fa, "name")).put("url", str(fa, "url")).put("taille", fa.optLong("size", 0)).put("type", str(fa, "mimeType")));
            }
            // photos du menu : illustration de l'actualité et pièces jointes en image ; la première lisible devient un tableau
            JSONArray imgs = new JSONArray();
            JSONObject ill = rel1(n, "illustration", inc), ila = ill == null ? null : ill.optJSONObject("attributes");
            if (ila != null && !str(ila, "url").isEmpty()) imgs.put(str(ila, "url"));
            for (int j = 0; j < pj.length(); j++) {
                String nm = pj.getJSONObject(j).optString("nom").toLowerCase(Locale.ROOT), u = pj.getJSONObject(j).optString("url");
                String ty = pj.getJSONObject(j).optString("type");
                if (!nm.matches(".*\\.(docx?|xlsx?|odt|ods|pptx?|zip|txt|csv)$") && !ty.contains("word") && !ty.contains("sheet") && !ty.contains("zip")) imgs.put(u);   // photo ou PDF : reconnu au contenu
            }
            JSONArray tab = new JSONArray();
            StringBuilder diag = new StringBuilder();
            if (imgs.length() == 0) diag.append("aucune image ni PDF joint à cette actualité. ");
            JSONObject cache;
            try {
                cache = new JSONObject(prefs(c).getString("sko_ocr", "{}"));
            } catch (Exception e) {
                cache = new JSONObject();
            }
            for (int j = imgs.length() - 1; j >= 0 && tab.length() == 0; j--) {   // pièces jointes d'abord (souvent l'affiche), puis l'illustration
                String u = imgs.getString(j);
                if (cache.has(u)) {
                    tab = cache.getJSONArray(u);
                    continue;
                }
                byte[] raw = bytes(c, st, u);
                byte[] b = pictureOf(c, raw);
                if (raw == null) diag.append("fichier non téléchargé : ").append(LAST_DL.get()).append(". ");
                else if (b == null) diag.append("fichier ni image ni PDF lisible. ");
                else {
                    tab = MenuOcr.read(c, b);
                    Integer dg = MenuOcr.DEG.get();
                    if (dg != null && dg >= 0) {
                        try {
                            JSONObject rot = new JSONObject(prefs(c).getString("sko_rot", "{}"));
                            rot.put(u, dg);
                            prefs(c).edit().putString("sko_rot", rot.toString()).apply();
                        } catch (Exception ignored) {
                        }
                    }
                    if (tab.length() == 0) diag.append("menu non reconnu sur l'image (").append(MenuOcr.LAST.get()).append("), photo remise droite. ");
                }
                if (tab.length() > 0) cache.put(u, tab);
            }
            java.util.Iterator<String> it = cache.keys();
            while (cache.length() > 20 && it.hasNext()) {
                it.next();
                it.remove();
            }
            prefs(c).edit().putString("sko_ocr", cache.toString()).apply();
            out.put(new JSONObject().put("titre", title).put("d", str(a, "publicationDateTime")).put("html", body).put("pj", pj).put("imgs", imgs).put("table", tab).put("ocr", tab.length() > 0).put("diag", tab.length() > 0 ? "" : diag.toString().trim())
                    .put("lien", str(a, "linkedWebSiteUrl").isEmpty() ? str(a, "url") : str(a, "linkedWebSiteUrl")));
        }
        prefs(c).edit().putString("sko_menus", out.toString()).remove("sko_menu_err").apply();
    }

    /** Fichier Skolengo (photo de menu…) avec le jeton ; null si impossible. */
    static final ThreadLocal<String> LAST_DL = new ThreadLocal<>();

    /** Fichier Skolengo (photo, PDF du menu…) avec le jeton ; suit les redirections SANS le jeton
     *  (les fichiers sont souvent servis par un stockage externe qui refuse un en-tête Authorization). null si impossible. */
    private static byte[] bytes(Context c, JSONObject st, String url) {
        LAST_DL.set("");
        try {
            if (!url.startsWith("https://")) {
                LAST_DL.set("adresse non sécurisée");
                return null;
            }
            String u = url;
            boolean auth = true;
            for (int hop = 0; hop < 5; hop++) {
                HttpURLConnection h = (HttpURLConnection) new URL(u).openConnection();
                h.setInstanceFollowRedirects(false);
                h.setConnectTimeout(15000);
                h.setReadTimeout(30000);
                h.setRequestProperty("User-Agent", "Skolengo/Android");
                if (auth) {
                    JSONObject school = st.getJSONObject("school");
                    h.setRequestProperty("Authorization", "Bearer " + access(c, st));
                    h.setRequestProperty("X-Skolengo-Date-Format", "utc");
                    h.setRequestProperty("X-Skolengo-School-Id", school.optString("id"));
                    h.setRequestProperty("X-Skolengo-Ems-Code", school.optString("emsCode"));
                }
                int code = h.getResponseCode();
                if (code / 100 == 3 && h.getHeaderField("Location") != null) {
                    String next = new URL(new URL(u), h.getHeaderField("Location")).toString();
                    if (!new URL(next).getHost().equals(new URL(u).getHost())) auth = false;
                    u = next;
                    h.disconnect();
                    continue;
                }
                if (code != 200) {
                    LAST_DL.set("téléchargement refusé (" + code + ")");
                    return null;
                }
                java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
                try (java.io.InputStream in = h.getInputStream()) {
                    byte[] b = new byte[16384];
                    int n;
                    while ((n = in.read(b)) > 0 && o.size() < 20_000_000) o.write(b, 0, n);
                }
                return o.toByteArray();
            }
            LAST_DL.set("trop de redirections");
            return null;
        } catch (Exception e) {
            LAST_DL.set(String.valueOf(e.getMessage()));
            return null;
        }
    }

    /** Image telle quelle, ou 1re page d'un PDF dessinée en JPEG (menus souvent publiés en PDF). null si ni l'un ni l'autre. */
    static byte[] pictureOf(Context c, byte[] b) {
        if (b == null || b.length < 8) return null;
        if (!(b[0] == '%' && b[1] == 'P' && b[2] == 'D' && b[3] == 'F')) return b;
        java.io.File tmp = null;
        try {
            tmp = java.io.File.createTempFile("menu", ".pdf", c.getCacheDir());
            try (java.io.FileOutputStream o = new java.io.FileOutputStream(tmp)) {
                o.write(b);
            }
            try (android.os.ParcelFileDescriptor fd = android.os.ParcelFileDescriptor.open(tmp, android.os.ParcelFileDescriptor.MODE_READ_ONLY);
                 android.graphics.pdf.PdfRenderer r = new android.graphics.pdf.PdfRenderer(fd)) {
                if (r.getPageCount() == 0) return null;
                try (android.graphics.pdf.PdfRenderer.Page pg = r.openPage(0)) {
                    float scale = 2000f / Math.max(pg.getWidth(), pg.getHeight());
                    android.graphics.Bitmap bm = android.graphics.Bitmap.createBitmap(Math.max(1, (int) (pg.getWidth() * scale)), Math.max(1, (int) (pg.getHeight() * scale)), android.graphics.Bitmap.Config.ARGB_8888);
                    bm.eraseColor(android.graphics.Color.WHITE);
                    pg.render(bm, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                    java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                    bm.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, out);
                    bm.recycle();
                    return out.toByteArray();
                }
            }
        } catch (Throwable e) {
            return null;
        } finally {
            if (tmp != null) tmp.delete();
        }
    }

    /** Photo Skolengo → « data:… » pour l'afficher dans l'appli (gardée en cache). "" si impossible. */
    static synchronized String image(Context c, String url) {
        try {
            java.io.File dir = new java.io.File(c.getCacheDir(), "sko_img");
            if (!dir.exists()) dir.mkdirs();
            int deg = -1;
            try {
                deg = new JSONObject(prefs(c).getString("sko_rot", "{}")).optInt(url, -1);
            } catch (Exception ignored) {
            }
            java.io.File f = new java.io.File(dir, Integer.toHexString(url.hashCode()) + "_" + deg + ".b64");
            if (f.exists() && f.length() > 0) {
                byte[] b = new byte[(int) f.length()];
                try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                    int off = 0, n;
                    while (off < b.length && (n = in.read(b, off, b.length - off)) > 0) off += n;
                }
                return new String(b, "UTF-8");
            }
            JSONObject st = state(c);
            if (st == null) return "";
            byte[] raw = bytes(c, st, url);
            save(c, st);
            byte[] b0 = pictureOf(c, raw);
            if (b0 == null) return "";
            byte[] b = MenuOcr.rotate(b0, deg);   // remise droite (sens trouvé à la lecture)
            String type = b != raw ? "image/jpeg" : url.toLowerCase(Locale.ROOT).contains(".png") ? "image/png" : "image/jpeg";
            String data = "data:" + type + ";base64," + android.util.Base64.encodeToString(b, android.util.Base64.NO_WRAP);
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(f)) {
                out.write(data.getBytes("UTF-8"));
            }
            return data;
        } catch (Exception e) {
            return "";
        }
    }

    /** Observations (positives ou non) et punitions de la vie scolaire → sko_evts ; prévient des nouvelles. */
    private static void events(Context c, JSONObject st, String sid, boolean tell) throws Exception {
        JSONObject r = api(c, st, "/schooling-events-wrappers?filter%5Bstudent.id%5D=" + enc(sid)
                + "&include=observations,observations.reason,observations.issuer,punishments,punishments.reason,punishments.issuer,punishments.category");
        Map<String, JSONObject> inc = included(r);
        JSONArray d = r.optJSONArray("data");
        JSONObject w = d != null && d.length() > 0 ? d.optJSONObject(0) : r.optJSONObject("data");
        JSONArray obs = new JSONArray(), pun = new JSONArray();
        SimpleDateFormat day = new SimpleDateFormat("yyyy-MM-dd", Locale.FRANCE), hm = new SimpleDateFormat("HH:mm", Locale.FRANCE);
        TimeZone paris = TimeZone.getTimeZone("Europe/Paris");
        day.setTimeZone(paris);
        hm.setTimeZone(paris);
        JSONObject wa = w == null ? null : w.optJSONObject("attributes");
        JSONObject rels = w == null ? null : w.optJSONObject("relationships");
        for (String kind : new String[]{"observations", "punishments"}) {
            JSONArray links = rels == null || rels.optJSONObject(kind) == null ? null : rels.getJSONObject(kind).optJSONArray("data");
            if (links == null) continue;
            for (int i = 0; i < links.length(); i++) {
                JSONObject e = inc.get(links.getJSONObject(i).optString("type") + "/" + links.getJSONObject(i).optString("id"));
                JSONObject a = e == null ? null : e.optJSONObject("attributes");
                if (a == null) continue;
                JSONObject reason = rel1(e, "reason", inc), ra = reason == null ? null : reason.optJSONObject("attributes");
                String motif = str(ra, "longLabel").isEmpty() ? str(ra, "label") : str(ra, "longLabel");
                JSONObject iss = rel1(e, "issuer", inc), ia = iss == null ? null : iss.optJSONObject("attributes");
                String de = ia == null ? "" : (str(ia, "title") + " " + str(ia, "firstName") + " " + str(ia, "lastName")).trim().replaceAll("\\s+", " ");
                String when = "";
                for (String k : new String[]{"eventDateTime", "scheduledDateTime", "startDateTime", "dueDateTime"})
                    if (when.isEmpty()) when = str(a, k);
                Date dt = iso(when);
                JSONObject x = new JSONObject().put("id", e.optString("id")).put("d", dt == null ? "" : day.format(dt)).put("h", dt == null ? "" : hm.format(dt))
                        .put("motif", motif).put("de", de).put("comment", str(a, "comment"));
                if ("observations".equals(kind)) {
                    x.put("ton", str(ra, "tone"));
                    obs.put(x);
                } else {
                    JSONObject cat = rel1(e, "category", inc), ca = cat == null ? null : cat.optJSONObject("attributes");
                    Date due = iso(str(a, "dueDateTime"));
                    x.put("cat", str(ca, "longLabel").isEmpty() ? str(ca, "label") : str(ca, "longLabel"))
                            .put("echeance", due == null ? "" : day.format(due)).put("travail", str(a, "assignedWork"));
                    pun.put(x);
                }
            }
        }
        java.util.Comparator<JSONObject> recent = (x, y) -> (y.optString("d") + y.optString("h")).compareTo(x.optString("d") + x.optString("h"));
        List<JSONObject> lo = new ArrayList<>(), lp = new ArrayList<>();
        for (int i = 0; i < obs.length(); i++) lo.add(obs.getJSONObject(i));
        for (int i = 0; i < pun.length(); i++) lp.add(pun.getJSONObject(i));
        java.util.Collections.sort(lo, recent);
        java.util.Collections.sort(lp, recent);
        int pos = 0, neg = 0;
        for (JSONObject o : lo) {
            if ("POSITIVE".equalsIgnoreCase(o.optString("ton"))) pos++;
            else if ("NEGATIVE".equalsIgnoreCase(o.optString("ton"))) neg++;
        }
        JSONObject out = new JSONObject().put("obs", new JSONArray(lo)).put("pun", new JSONArray(lp))
                .put("pos", wa != null && !wa.isNull("positiveObservations") ? wa.optInt("positiveObservations", pos) : pos)
                .put("neg", wa != null && !wa.isNull("negativeObservations") ? wa.optInt("negativeObservations", neg) : neg)
                .put("todo", wa != null && !wa.isNull("punishmentsToRealize") ? wa.optInt("punishmentsToRealize", -1) : -1);
        // nouveautés
        JSONObject seen;
        try {
            seen = new JSONObject(prefs(c).getString("sko_evt_seen", "{}"));
        } catch (Exception ex) {
            seen = new JSONObject();
        }
        boolean first = !prefs(c).contains("sko_evt_seen");
        JSONObject now = new JSONObject();
        List<String> news = new ArrayList<>();
        String kid = Perso.get(c).optString("busKid", "");
        for (JSONObject o : lo) {
            now.put("o" + o.optString("id"), true);
            if (!first && !seen.has("o" + o.optString("id")))
                news.add(("POSITIVE".equalsIgnoreCase(o.optString("ton")) ? "🌟 Observation positive" : "🗒️ Observation") + " " + dayLabel(o.optString("d"))
                        + (o.optString("motif").isEmpty() ? "" : " : " + o.optString("motif")));
        }
        for (JSONObject o : lp) {
            now.put("p" + o.optString("id"), true);
            if (!first && !seen.has("p" + o.optString("id")))
                news.add("⚖️ Punition" + (o.optString("cat").isEmpty() ? "" : " (" + o.optString("cat") + ")") + " " + dayLabel(o.optString("d"))
                        + (o.optString("motif").isEmpty() ? "" : " : " + o.optString("motif")));
        }
        prefs(c).edit().putString("sko_evts", out.toString()).putString("sko_evt_seen", now.toString()).remove("sko_evt_err").apply();
        if (tell && !news.isEmpty()) post(c, NOTIF_ID + 6, "Vie scolaire" + (kid.isEmpty() ? "" : " — " + kid), news, "edt", null);
    }

    /** Absences et retards signalés par la vie scolaire → sko_abs ; prévient des nouveaux. */
    private static void absences(Context c, JSONObject st, String sid, boolean tell) throws Exception {
        // Skolengo répond 500 si on ne filtre pas par type d'absence : une requête par type, réunies ensuite.
        JSONObject r = new JSONObject().put("data", new JSONArray()).put("included", new JSONArray());
        Exception last = null;
        int ok = 0;
        for (String type : new String[]{"ABSENCE", "LATENESS", "DEPARTURE", "EXEMPTION"}) {
            try {
                JSONObject part = api(c, st, "/absence-files?filter%5Bstudent.id%5D=" + enc(sid) + "&filter%5BcurrentState.absenceType%5D=" + type
                        + "&include=currentState,currentState.absenceReason");
                ok++;
                JSONArray pd = part.optJSONArray("data"), pi = part.optJSONArray("included");
                if (pd != null) for (int k = 0; k < pd.length(); k++) r.getJSONArray("data").put(pd.get(k));
                if (pi != null) for (int k = 0; k < pi.length(); k++) r.getJSONArray("included").put(pi.get(k));
            } catch (Exception e) {
                if ("RECONNEXION".equals(e.getMessage())) throw e;
                last = e;
            }
        }
        if (ok == 0) throw new IOException("Skolengo refuse la vie scolaire — " + (last == null ? "" : last.getMessage()) + ". Nouvel essai au prochain contrôle.");
        Map<String, JSONObject> inc = included(r);
        JSONArray data = r.optJSONArray("data"), out = new JSONArray();
        SimpleDateFormat day = new SimpleDateFormat("yyyy-MM-dd", Locale.FRANCE), hm = new SimpleDateFormat("HH:mm", Locale.FRANCE);
        TimeZone paris = TimeZone.getTimeZone("Europe/Paris");
        day.setTimeZone(paris);
        hm.setTimeZone(paris);
        if (data != null) for (int i = 0; i < data.length(); i++) {
            JSONObject f = data.getJSONObject(i);
            JSONObject cs = rel1(f, "currentState", inc);
            JSONObject a = cs == null ? null : cs.optJSONObject("attributes");
            if (a == null) continue;
            JSONObject reason = rel1(cs, "absenceReason", inc);
            String why = reason == null || reason.optJSONObject("attributes") == null ? "" : reason.getJSONObject("attributes").optString("longLabel", reason.getJSONObject("attributes").optString("code", ""));
            Date s0 = iso(a.optString("absenceStartDateTime")), e0 = iso(a.optString("absenceEndDateTime"));
            String type = a.optString("absenceType", "");
            out.put(new JSONObject().put("id", f.optString("id")).put("type", absKind(type))
                    .put("d", s0 == null ? "" : day.format(s0)).put("s", s0 == null ? "" : hm.format(s0)).put("e", e0 == null ? "" : hm.format(e0))
                    .put("motif", why).put("statut", a.optString("absenceFileStatus", "")).put("comment", a.optString("comment", "").equals("null") ? "" : a.optString("comment", "")));
        }
        JSONObject seen;
        try {
            seen = new JSONObject(prefs(c).getString("sko_abs_seen", "{}"));
        } catch (Exception ex) {
            seen = new JSONObject();
        }
        List<JSONObject> sorted = new ArrayList<>();
        for (int i = 0; i < out.length(); i++) sorted.add(out.getJSONObject(i));
        java.util.Collections.sort(sorted, (x, y) -> (y.optString("d") + y.optString("s")).compareTo(x.optString("d") + x.optString("s")));
        out = new JSONArray(sorted);
        boolean first = !prefs(c).contains("sko_abs_seen");
        JSONObject now = new JSONObject();
        List<String> news = new ArrayList<>();
        String kid = Perso.get(c).optString("busKid", "");
        for (int i = 0; i < out.length(); i++) {
            JSONObject x = out.getJSONObject(i);
            now.put(x.optString("id"), true);
            if (seen.has(x.optString("id")) || first) continue;
            String k = x.optString("type");
            boolean late = !"absence".equals(k);
            String what = "retard".equals(k) ? " en retard " : "depart".equals(k) ? " partie plus tôt " : "dispense".equals(k) ? " dispensée " : " absente ";
            news.add(("retard".equals(k) ? "⏰ " : "absence".equals(k) ? "⚠️ " : "📋 ") + (kid.isEmpty() ? "Notée" : kid + " notée") + what + dayLabel(x.optString("d"))
                    + (x.optString("s").isEmpty() ? "" : " " + hfr(x.optString("s")) + (x.optString("e").isEmpty() || late ? "" : "-" + hfr(x.optString("e"))))
                    + (x.optString("motif").isEmpty() ? "" : " (" + x.optString("motif") + ")"));
        }
        prefs(c).edit().putString("sko_abs", out.toString()).putString("sko_abs_seen", now.toString()).remove("sko_abs_err").apply();
        if (tell && !news.isEmpty()) post(c, NOTIF_ID + 5, "Vie scolaire" + (kid.isEmpty() ? "" : " — " + kid), news, "edt",
                "Si c'est une erreur, contacte la vie scolaire du collège.");
    }

    private static boolean hasText(JSONObject r) {
        JSONArray d = r.optJSONArray("data");
        if (d != null) for (int i = 0; i < d.length(); i++) {
            JSONObject a = d.optJSONObject(i) == null ? null : d.optJSONObject(i).optJSONObject("attributes");
            if (!str(a, "content").isEmpty() || !str(a, "contentWithoutHtml").isEmpty()) return true;
        }
        return false;
    }

    /** Noms des champs (renseignés ou vides) d'un objet, pour le diagnostic. */
    private static String keys(JSONObject o) {
        StringBuilder b = new StringBuilder();
        java.util.Iterator<String> it = o.keys();
        while (it.hasNext()) {
            String k = it.next();
            b.append(b.length() == 0 ? "" : ", ").append(k).append(o.isNull(k) || o.optString(k).isEmpty() ? " (vide)" : "");
        }
        return b.toString();
    }

    /** Texte d'un champ JSON ; "" si absent ou nul (optString renverrait « null »). */
    private static String str(JSONObject o, String k) {
        if (o == null || o.isNull(k)) return "";
        String v = o.optString(k, "");
        return "null".equals(v) ? "" : v;
    }

    private static String absKind(String t) {
        String u = t.toUpperCase(Locale.ROOT);
        return u.contains("LATE") ? "retard" : u.contains("DEPART") ? "depart" : u.contains("EXEMPT") ? "dispense" : "absence";
    }

    private static String hfr(String hm) {
        return hm.replace(":", "h");
    }

    private static String dayLabel(String ymd) {
        try {
            SimpleDateFormat day = new SimpleDateFormat("yyyy-MM-dd", Locale.FRANCE), lib = new SimpleDateFormat("EEEE d MMMM", Locale.FRANCE);
            return lib.format(day.parse(ymd));
        } catch (Exception e) {
            return ymd;
        }
    }

    /** Fin normale / fin réelle de chaque jour ; prévient une fois par jour concerné. */
    private static void earlyExit(Context c, JSONArray out, boolean tell, boolean first) throws Exception {
        Map<String, String[]> ends = new HashMap<>();   // jour -> {fin normale, fin réelle}
        for (int i = 0; i < out.length(); i++) {
            JSONObject l = out.getJSONObject(i);
            String d = l.optString("d"), e = l.optString("e");
            if (e.isEmpty()) continue;
            String[] v = ends.get(d);
            if (v == null) v = new String[]{"", ""};
            if (e.compareTo(v[0]) > 0) v[0] = e;
            if (!l.optBoolean("x") && e.compareTo(v[1]) > 0) v[1] = e;
            ends.put(d, v);
        }
        Calendar k = Calendar.getInstance();
        String today = ymd(k);
        JSONObject seen;
        try {
            seen = new JSONObject(prefs(c).getString("sko_early", "{}"));
        } catch (Exception ex) {
            seen = new JSONObject();
        }
        JSONObject keep = new JSONObject();
        List<String> lines = new ArrayList<>();
        String kid = Perso.get(c).optString("busKid", "");
        for (Map.Entry<String, String[]> en : ends.entrySet()) {
            String d = en.getKey(), norm = en.getValue()[0], real = en.getValue()[1];
            if (d.compareTo(today) < 0 || real.equals(norm)) continue;
            String key = d + "@" + real;
            keep.put(key, true);
            if (seen.has(key) || first) continue;
            lines.add((kid.isEmpty() ? "Sortie" : kid + " sort") + " à " + (real.isEmpty() ? "?? (tous les cours annulés)" : hfr(real)) + " au lieu de " + hfr(norm) + " " + dayLabel(d));
        }
        prefs(c).edit().putString("sko_early", keep.toString()).apply();
        if (!tell || lines.isEmpty()) return;
        post(c, NOTIF_ID + 1, "🎒 Sortie plus tôt", lines, "covoit",
                "Le dernier cours est annulé. Ouvre le covoiturage pour avancer l'heure si besoin (à confirmer avec le collège : permanence possible).");
    }

    /** Devoirs des 14 prochains jours → sko_hw. */
    private static void homework(Context c, JSONObject st, String sid, Calendar from, Calendar to, Map<String, JSONObject> incAll) throws Exception {
        JSONArray outHw = new JSONArray();
        Map<String, JSONObject> inc = new HashMap<>();
        for (int off = 0; off < 200; off += 50) {
            JSONObject r = api(c, st, "/homework-assignments?include=subject,teacher,teacher.person"
                    + "&filter%5Bstudent.id%5D=" + enc(sid)
                    + "&filter%5BdueDate%5D%5BGE%5D=" + ymd(from) + "&filter%5BdueDate%5D%5BLE%5D=" + ymd(to)
                    + "&fields%5Bhomework%5D=title,done,dueDateTime,html&fields%5Bsubject%5D=label,color"
                    + "&page%5Blimit%5D=50&page%5Boffset%5D=" + off);
            JSONArray in = r.optJSONArray("included");
            if (in != null) for (int i = 0; i < in.length(); i++) inc.put(in.getJSONObject(i).optString("type") + "/" + in.getJSONObject(i).optString("id"), in.getJSONObject(i));
            JSONArray data = r.optJSONArray("data");
            if (data == null) break;
            SimpleDateFormat day = new SimpleDateFormat("yyyy-MM-dd", Locale.FRANCE);
            day.setTimeZone(TimeZone.getTimeZone("Europe/Paris"));
            for (int i = 0; i < data.length(); i++) {
                JSONObject h = data.getJSONObject(i), a = h.optJSONObject("attributes");
                if (a == null) continue;
                Date due = iso(a.optString("dueDateTime"));
                String subj = "";
                JSONObject rel = h.optJSONObject("relationships");
                if (rel != null && rel.optJSONObject("subject") != null && rel.getJSONObject("subject").optJSONObject("data") != null) {
                    JSONObject sd = rel.getJSONObject("subject").getJSONObject("data");
                    JSONObject sj = inc.get(sd.optString("type") + "/" + sd.optString("id"));
                    if (sj != null && sj.optJSONObject("attributes") != null) subj = sj.getJSONObject("attributes").optString("label", "");
                }
                String txt = Notif.html(a.optString("html", "")).replaceAll("\\s+", " ").trim();
                if (txt.length() > 400) txt = txt.substring(0, 400) + "…";
                outHw.put(new JSONObject().put("id", h.optString("id")).put("d", due == null ? "" : day.format(due)).put("t", subj)
                        .put("titre", a.optString("title", "")).put("txt", txt).put("fait", a.optBoolean("done", false)));
            }
            if (data.length() < 50) break;
        }
        prefs(c).edit().putString("sko_hw", outHw.toString()).remove("sko_hw_err").apply();
    }

    /** Le soir (à partir de 18 h), une fois par jour : devoirs pour le prochain jour de classe. */
    private static void homeworkReminder(Context c) throws Exception {
        Calendar now = Calendar.getInstance();
        if (now.get(Calendar.HOUR_OF_DAY) < 18) return;
        String today = ymd(now);
        if (today.equals(prefs(c).getString("sko_hw_told", ""))) return;
        Calendar next = (Calendar) now.clone();
        do next.add(Calendar.DAY_OF_MONTH, 1); while (next.get(Calendar.DAY_OF_WEEK) == Calendar.SATURDAY || next.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY);
        String nd = ymd(next);
        JSONArray hw = new JSONArray(prefs(c).getString("sko_hw", "[]"));
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < hw.length(); i++) {
            JSONObject h = hw.getJSONObject(i);
            if (!nd.equals(h.optString("d")) || h.optBoolean("fait")) continue;
            String t = h.optString("titre");
            lines.add("📚 " + (h.optString("t").isEmpty() ? "" : h.optString("t") + " : ") + (t.isEmpty() ? h.optString("txt") : t));
        }
        prefs(c).edit().putString("sko_hw_told", today).apply();
        if (lines.isEmpty()) return;
        String kid = Perso.get(c).optString("busKid", "");
        post(c, NOTIF_ID + 2, "Devoirs pour " + dayLabel(nd) + (kid.isEmpty() ? "" : " — " + kid), lines, "edt", null);
    }

    /** Messagerie : derniers messages de la boîte de réception ; prévient des nouveaux. */
    private static void messages(Context c, JSONObject st, boolean tell) throws Exception {
        String inbox = prefs(c).getString("sko_inbox", "");
        if (inbox.isEmpty()) {
            JSONObject r = api(c, st, "/users-mail-settings/" + enc(st.optString("sub")) + "?include=folders");
            JSONArray in = r.optJSONArray("included");
            if (in != null) for (int i = 0; i < in.length(); i++) {
                JSONObject f = in.getJSONObject(i), a = f.optJSONObject("attributes");
                if (a != null && "INBOX".equalsIgnoreCase(a.optString("folderType", a.optString("type")))) inbox = f.optString("id");
            }
            if (inbox.isEmpty() && in != null) for (int i = 0; i < in.length(); i++) {   // à défaut : le dossier en première position
                JSONObject f = in.getJSONObject(i), a = f.optJSONObject("attributes");
                if (a != null && "folder".equalsIgnoreCase(f.optString("type")) && a.optInt("position", 99) == 0) inbox = f.optString("id");
            }
            if (inbox.isEmpty()) throw new IOException("boîte de réception introuvable");
            prefs(c).edit().putString("sko_inbox", inbox).apply();
        }
        JSONObject r = api(c, st, "/communications?filter%5Bfolders.id%5D=" + enc(inbox)
                + "&include=lastParticipation,lastParticipation.sender,lastParticipation.sender.person&page%5Blimit%5D=15&page%5Boffset%5D=0");
        Map<String, JSONObject> inc = new HashMap<>();
        JSONArray in = r.optJSONArray("included");
        if (in != null) for (int i = 0; i < in.length(); i++) inc.put(in.getJSONObject(i).optString("type") + "/" + in.getJSONObject(i).optString("id"), in.getJSONObject(i));
        JSONArray data = r.optJSONArray("data"), out = new JSONArray();
        JSONObject seen;
        try {
            seen = new JSONObject(prefs(c).getString("sko_msg_seen", "{}"));
        } catch (Exception ex) {
            seen = new JSONObject();
        }
        boolean first = !prefs(c).contains("sko_msg_seen");
        JSONObject now = new JSONObject();
        List<String> news = new ArrayList<>();
        if (data != null) for (int i = 0; i < data.length(); i++) {
            JSONObject m = data.getJSONObject(i), a = m.optJSONObject("attributes");
            if (a == null) continue;
            String when = "", from = "";
            JSONObject rel = m.optJSONObject("relationships");
            JSONObject lp = rel == null || rel.optJSONObject("lastParticipation") == null ? null : rel.getJSONObject("lastParticipation").optJSONObject("data");
            JSONObject p = lp == null ? null : inc.get(lp.optString("type") + "/" + lp.optString("id"));
            if (p != null) {
                JSONObject pa = p.optJSONObject("attributes");
                if (pa != null) when = pa.optString("dateTime");
                JSONObject pr = p.optJSONObject("relationships");
                JSONObject sd = pr == null || pr.optJSONObject("sender") == null ? null : pr.getJSONObject("sender").optJSONObject("data");
                JSONObject snd = sd == null ? null : inc.get(sd.optString("type") + "/" + sd.optString("id"));
                if (snd != null) {
                    JSONObject sr = snd.optJSONObject("relationships");
                    JSONObject pd = sr == null || sr.optJSONObject("person") == null ? null : sr.getJSONObject("person").optJSONObject("data");
                    JSONObject per = pd == null ? null : inc.get(pd.optString("type") + "/" + pd.optString("id"));
                    JSONObject pe = per == null ? null : per.optJSONObject("attributes");
                    if (pe != null) from = (pe.optString("title", "") + " " + pe.optString("firstName", "") + " " + pe.optString("lastName", "")).trim().replaceAll("\\s+", " ");
                    else if (snd.optJSONObject("attributes") != null) from = snd.getJSONObject("attributes").optString("label", "");
                }
            }
            String key = m.optString("id") + "@" + a.optInt("participationsNumber", 0);
            now.put(key, true);
            boolean unread = !a.optBoolean("read", true);
            out.put(new JSONObject().put("id", m.optString("id")).put("sujet", a.optString("subject", "")).put("de", from).put("quand", when).put("lu", !unread));
            if (unread && !seen.has(key) && !first) news.add("✉️ " + a.optString("subject", "(sans objet)") + (from.isEmpty() ? "" : " — " + from));
        }
        prefs(c).edit().putString("sko_msgs", out.toString()).putString("sko_msg_seen", now.toString()).remove("sko_msg_err").apply();
        if (tell && !news.isEmpty()) post(c, NOTIF_ID + 3, news.size() == 1 ? "Nouveau message du collège" : news.size() + " nouveaux messages du collège", news, "edt", null);
    }

    /** Contenu complet d'une conversation : messages (HTML brut, nettoyé côté page), expéditeurs et pièces jointes. */
    static synchronized String readMessage(Context c, String id) {
        try {
            JSONObject st = state(c);
            if (st == null) throw new IOException("Skolengo n'est pas connecté");
            // Skolengo omet parfois le texte si on ne demande pas explicitement les champs (« fields[...] ») : deux formes
            String base = "/communications/" + enc(id) + "/participations?include=sender,sender.person,sender.technicalUser,attachments";
            JSONObject r = null;
            for (String q : new String[]{base + "&fields%5Bparticipation%5D=dateTime,content,contentWithoutHtml,read,sender,attachments"
                    + "&fields%5Battachment%5D=name,mimeType,size,url&fields%5Bperson%5D=title,firstName,lastName&fields%5BtechnicalUser%5D=label", base}) {
                try {
                    JSONObject t = api(c, st, q);
                    if (r == null) r = t;
                    if (hasText(t)) {
                        r = t;
                        break;
                    }
                } catch (Exception e) {
                    if ("RECONNEXION".equals(e.getMessage())) throw e;
                }
            }
            if (r == null) throw new IOException("Skolengo refuse ce message");
            Map<String, JSONObject> inc = included(r);
            JSONArray data = r.optJSONArray("data"), parts = new JSONArray();
            if (data != null) for (int i = 0; i < data.length(); i++) {
                JSONObject p = data.getJSONObject(i), a = p.optJSONObject("attributes");
                if (a == null) continue;
                String from = "";
                JSONObject snd = rel1(p, "sender", inc);
                if (snd != null) {
                    JSONObject per = rel1(snd, "person", inc);
                    JSONObject pe = per == null ? null : per.optJSONObject("attributes");
                    if (pe != null) from = (pe.optString("title", "") + " " + pe.optString("firstName", "") + " " + pe.optString("lastName", "")).replace("null", "").trim().replaceAll("\\s+", " ");
                    if (from.isEmpty() && snd.optJSONObject("attributes") != null) from = str(snd.getJSONObject("attributes"), "label");
                }
                JSONArray pj = new JSONArray();
                JSONObject rels = p.optJSONObject("relationships");
                JSONArray at = rels == null || rels.optJSONObject("attachments") == null ? null : rels.getJSONObject("attachments").optJSONArray("data");
                if (at != null) for (int j = 0; j < at.length(); j++) {
                    JSONObject f = inc.get(at.getJSONObject(j).optString("type") + "/" + at.getJSONObject(j).optString("id"));
                    JSONObject fa = f == null ? null : f.optJSONObject("attributes");
                    if (fa == null || fa.optString("url", "").isEmpty()) continue;
                    pj.put(new JSONObject().put("nom", fa.optString("name", "pièce jointe")).put("url", fa.optString("url")).put("taille", fa.optLong("size", 0)).put("type", fa.optString("mimeType", "")));
                }
                // contenu nul pour certains messages du collège : texte brut, sinon contenu de la conversation (plus bas)
                String html = str(a, "content");
                if (html.isEmpty()) {
                    String txt = str(a, "contentWithoutHtml");
                    if (!txt.isEmpty()) html = txt.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\n", "<br>");
                }
                parts.put(new JSONObject().put("de", from).put("quand", str(a, "dateTime")).put("html", html).put("pj", pj));
            }
            boolean empty = true;
            for (int i = 0; i < parts.length(); i++) if (!parts.getJSONObject(i).optString("html").isEmpty()) empty = false;
            String diag = "";
            if (empty) try {
                JSONObject cr = null;
                for (String q : new String[]{"/communications/" + enc(id) + "?include=lastParticipation&fields%5Bcommunication%5D=subject,firstParticipationContent,lastParticipation&fields%5Bparticipation%5D=content,contentWithoutHtml",
                        "/communications/" + enc(id)}) {
                    try {
                        cr = api(c, st, q);
                        JSONObject a0 = cr.optJSONObject("data") == null ? null : cr.getJSONObject("data").optJSONObject("attributes");
                        if (a0 != null && !str(a0, "firstParticipationContent").isEmpty()) break;
                    } catch (Exception e) {
                        if ("RECONNEXION".equals(e.getMessage())) throw e;
                    }
                }
                JSONObject cm = cr == null ? null : cr.optJSONObject("data");
                JSONObject ca = cm == null ? null : cm.optJSONObject("attributes");
                String first = ca == null ? "" : str(ca, "firstParticipationContent");
                if (first.isEmpty() && cr != null) {   // dernière participation incluse
                    JSONObject lp = rel1(cm, "lastParticipation", included(cr));
                    if (lp != null) first = str(lp.optJSONObject("attributes"), "content");
                }
                // diagnostic : quels champs Skolengo a renvoyés (sans leur contenu)
                JSONArray d0 = r.optJSONArray("data");
                JSONObject pa0 = d0 != null && d0.length() > 0 ? d0.getJSONObject(0).optJSONObject("attributes") : null;
                diag = "participation : " + (pa0 == null ? "aucun champ" : keys(pa0)) + " ; conversation : " + (ca == null ? "aucun champ" : keys(ca));
                if (!first.isEmpty()) {
                    if (parts.length() == 0) parts.put(new JSONObject().put("de", "").put("quand", "").put("pj", new JSONArray()));
                    parts.getJSONObject(0).put("html", first);
                }
            } catch (Exception ignored) {
            }
            // réponse autorisée ? (réglage de l'expéditeur dans Skolengo)
            boolean reply = false;
            try {
                JSONObject cm = api(c, st, "/communications/" + enc(id) + "?fields%5Bcommunication%5D=subject,replyToSenderAllowed,replyToAllAllowed").optJSONObject("data");
                JSONObject ca = cm == null ? null : cm.optJSONObject("attributes");
                reply = ca != null && (ca.optBoolean("replyToSenderAllowed", false) || ca.optBoolean("replyToAllAllowed", false));
            } catch (Exception e) {
                if ("RECONNEXION".equals(e.getMessage())) throw e;
            }
            save(c, st);       // jetons éventuellement rafraîchis
            markRead(c, id);   // Skolengo marque la conversation lue quand on l'ouvre ; on fait pareil dans la liste locale
            return new JSONObject().put("ok", true).put("id", id).put("parts", parts).put("diag", diag).put("reply", reply).toString();
        } catch (Exception e) {
            try {
                return new JSONObject().put("ok", false).put("id", id).put("err", "RECONNEXION".equals(e.getMessage()) ? "reconnecte Skolengo dans les réglages" : String.valueOf(e.getMessage())).toString();
            } catch (Exception ignored) {
                return "{\"ok\":false}";
            }
        }
    }

    private static void markRead(Context c, String id) {
        try {
            JSONArray m = new JSONArray(prefs(c).getString("sko_msgs", "[]"));
            for (int i = 0; i < m.length(); i++) if (id.equals(m.getJSONObject(i).optString("id"))) m.getJSONObject(i).put("lu", true);
            prefs(c).edit().putString("sko_msgs", m.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    /** Répond dans une conversation existante. Renvoie "" si c'est envoyé, sinon l'erreur. */
    static synchronized String reply(Context c, String id, String text) {
        try {
            String t = text == null ? "" : text.trim();
            if (t.isEmpty()) throw new IOException("message vide");
            if (t.length() > 10000) throw new IOException("message trop long");
            JSONObject st = state(c);
            if (st == null) throw new IOException("Skolengo n'est pas connecté");
            StringBuilder html = new StringBuilder();
            for (String line : t.split("\n", -1))
                html.append("<p>").append(line.isEmpty() ? "<br>" : line.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")).append("</p>");
            JSONObject body = new JSONObject().put("data", new JSONObject().put("type", "participation")
                    .put("attributes", new JSONObject().put("content", html.toString()))
                    .put("relationships", new JSONObject().put("communication", new JSONObject().put("data", new JSONObject().put("type", "communication").put("id", id)))));
            for (int attempt = 0; attempt < 2; attempt++) {
                HttpURLConnection h = open(BASE + "/participations");
                h.setRequestMethod("POST");
                h.setDoOutput(true);
                h.setRequestProperty("Content-Type", "application/vnd.api+json");
                h.setRequestProperty("Authorization", "Bearer " + access(c, st));
                JSONObject school = st.getJSONObject("school");
                h.setRequestProperty("X-Skolengo-Date-Format", "utc");
                h.setRequestProperty("X-Skolengo-School-Id", school.optString("id"));
                h.setRequestProperty("X-Skolengo-Ems-Code", school.optString("emsCode"));
                try (java.io.OutputStream os = h.getOutputStream()) {
                    os.write(body.toString().getBytes("UTF-8"));
                }
                int code = h.getResponseCode();
                String resp = read(h);
                if (code == 401 && attempt == 0) {
                    st.getJSONObject("tokens").put("exp", 0);
                    continue;
                }
                save(c, st);
                if (code / 100 != 2) {
                    String detail = "";
                    try {
                        JSONArray es = new JSONObject(resp).optJSONArray("errors");
                        if (es != null && es.length() > 0) detail = " : " + es.getJSONObject(0).optString("title", es.getJSONObject(0).optString("detail"));
                    } catch (Exception ignored) {
                    }
                    throw new IOException("Skolengo a répondu " + code + detail);
                }
                return "";
            }
            throw new IOException("reconnecte Skolengo dans les réglages");
        } catch (Exception e) {
            return String.valueOf(e.getMessage());
        }
    }

    /** Télécharge une pièce jointe dans « Téléchargements » (avec le jeton Skolengo), via le gestionnaire de téléchargements d'Android. */
    static synchronized String download(Context c, String url, String name) {
        try {
            if (!url.startsWith("https://")) throw new IOException("adresse refusée");
            JSONObject st = state(c);
            if (st == null) throw new IOException("Skolengo n'est pas connecté");
            String tok = access(c, st);
            String safe = name.replaceAll("[\\\\/:*?\"<>|]", "_");
            if (safe.isEmpty()) safe = "piece-jointe";
            android.app.DownloadManager dm = (android.app.DownloadManager) c.getSystemService(Context.DOWNLOAD_SERVICE);
            android.app.DownloadManager.Request rq = new android.app.DownloadManager.Request(android.net.Uri.parse(url))
                    .addRequestHeader("Authorization", "Bearer " + tok)
                    .addRequestHeader("X-Skolengo-School-Id", st.getJSONObject("school").optString("id"))
                    .addRequestHeader("X-Skolengo-Ems-Code", st.getJSONObject("school").optString("emsCode"))
                    .setTitle(safe).setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalPublicDir(android.os.Environment.DIRECTORY_DOWNLOADS, safe);
            dm.enqueue(rq);
            save(c, st);
            return "";
        } catch (Exception e) {
            return String.valueOf(e.getMessage());
        }
    }

    private static void post(Context c, int id, String title, List<String> lines, String page, String extra) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        PendingIntent pi = PendingIntent.getActivity(c, 11 + id - NOTIF_ID, new Intent(c, MainActivity.class).putExtra("page", page).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String big = android.text.TextUtils.join("\n", lines) + (extra == null ? "" : "\n" + extra);
        try {
            nm.notify(id, Notif.builder(c, CANAL, "Cours annulés (Skolengo)", NotificationManager.IMPORTANCE_HIGH).setSmallIcon(R.drawable.ic_notif).setContentTitle(title).setContentText(lines.get(0))
                    .setStyle(new Notification.BigTextStyle().bigText(big)).setContentIntent(pi).setAutoCancel(true).build());
        } catch (SecurityException ignored) {
        }
    }

    private static void notify(Context c, List<String> lines) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        PendingIntent pi = PendingIntent.getActivity(c, 11, new Intent(c, MainActivity.class).putExtra("page", "edt").addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String kid = Perso.get(c).optString("busKid", "");
        try {
            nm.notify(NOTIF_ID, Notif.builder(c, CANAL, "Cours annulés (Skolengo)", NotificationManager.IMPORTANCE_HIGH)
                    .setSmallIcon(R.drawable.ic_notif)
                    .setContentTitle(lines.size() == 1 ? "Professeur absent" + (kid.isEmpty() ? "" : " — " + kid) : lines.size() + " cours annulés" + (kid.isEmpty() ? "" : " — " + kid))
                    .setContentText(lines.get(0))
                    .setStyle(new Notification.BigTextStyle().bigText(android.text.TextUtils.join("\n", lines)))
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
            if (js == null || Notif.pending(js, JOB_ID)) return;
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
