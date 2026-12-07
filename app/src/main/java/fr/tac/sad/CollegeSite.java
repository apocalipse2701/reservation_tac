package fr.tac.sad;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Menus publiés sur le site public du collège (sites « monbureaunumerique » et semblables) :
 * repère les actualités « Menu … », en lit le titre, la date, le texte et les photos.
 * Si le texte contient les plats jour par jour, il est découpé en tableau ; sinon la photo suffit.
 */
final class CollegeSite {
    private CollegeSite() {
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("college_site", Context.MODE_PRIVATE);
    }

    /** Adresse du site (racine), réglée par l'utilisateur ; "" si absente. */
    static String base(Context c) {
        String u = prefs(c).getString("url", "").trim();
        Matcher m = Pattern.compile("^(https?://[^/]+)").matcher(u);
        return m.find() ? m.group(1).replace("http://", "https://") : "";
    }

    static void setUrl(Context c, String url) {
        prefs(c).edit().putString("url", url == null ? "" : url.trim()).remove("menus").remove("err").apply();
    }

    private static String get(String url) throws IOException {
        for (int hop = 0; hop < 4; hop++) {
            HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
            h.setInstanceFollowRedirects(false);
            h.setConnectTimeout(15000);
            h.setReadTimeout(25000);
            h.setRequestProperty("User-Agent", "Mozilla/5.0 (Android) GestionEnfants");
            h.setRequestProperty("Accept-Language", "fr-FR,fr");
            int code = h.getResponseCode();
            if (code / 100 == 3 && h.getHeaderField("Location") != null) {
                url = new URL(new URL(url), h.getHeaderField("Location")).toString();
                h.disconnect();
                continue;
            }
            if (code != 200) throw new IOException("le site du collège a répondu " + code);
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            try (InputStream in = h.getInputStream()) {
                byte[] b = new byte[16384];
                int n;
                while ((n = in.read(b)) > 0 && o.size() < 3_000_000) o.write(b, 0, n);
            }
            return o.toString("UTF-8");
        }
        throw new IOException("trop de redirections");
    }

    private static byte[] bytes(String url) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(15000);
        h.setReadTimeout(30000);
        h.setRequestProperty("User-Agent", "Mozilla/5.0 (Android) GestionEnfants");
        if (h.getResponseCode() != 200) return null;
        String type = h.getContentType() == null ? "" : h.getContentType();
        if (!type.startsWith("image/")) return null;
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        try (InputStream in = h.getInputStream()) {
            byte[] b = new byte[16384];
            int n;
            while ((n = in.read(b)) > 0 && o.size() < 15_000_000) o.write(b, 0, n);
        }
        return o.toByteArray();
    }

    private static String text(String html) {
        return Notif.html(html.replaceAll("(?is)<(script|style)[^>]*>.*?</\\1>", "")).replace(' ', ' ').replaceAll("[ \\t]+", " ").trim();
    }

    private static final Pattern LINK = Pattern.compile("(?is)<a[^>]+href=\"([^\"]+)\"[^>]*>(.*?)</a>");
    private static final Pattern MENU = Pattern.compile("(?i)menu|cantine|restauration|repas");

    /** Met à jour la liste des menus (4 derniers). "" si c'est fait, sinon l'erreur. */
    static synchronized String refresh(Context c) {
        String base = base(c);
        if (base.isEmpty()) return "";
        try {
            // actualités : page dédiée, sinon page d'accueil ; on garde les liens « menu »
            LinkedHashMap<String, String> found = new LinkedHashMap<>();
            for (String page : new String[]{base + "/l-etablissement/actualites/", base + "/"}) {
                String html;
                try {
                    html = get(page);
                } catch (IOException e) {
                    continue;
                }
                Matcher m = LINK.matcher(html);
                while (m.find()) {
                    String href = m.group(1).replace("&amp;", "&"), label = text(m.group(2));
                    if (!href.contains(".htm") || href.startsWith("#")) continue;
                    if (!MENU.matcher(label).find() && !MENU.matcher(href).find()) continue;
                    String abs = new URL(new URL(page), href).toString().split("#")[0];
                    if (!abs.startsWith(base)) continue;
                    if (!found.containsKey(abs)) found.put(abs, label);
                }
                if (found.size() >= 4) break;
            }
            // les plus récentes d'abord : numéro d'article le plus grand (…-3249.htm)
            List<Map.Entry<String, String>> list = new ArrayList<>(found.entrySet());
            java.util.Collections.sort(list, (a, b) -> Long.compare(num(b.getKey()), num(a.getKey())));
            JSONArray out = new JSONArray();
            for (int i = 0; i < list.size() && out.length() < 4; i++) {
                try {
                    out.put(article(c, list.get(i).getKey(), list.get(i).getValue()));
                } catch (Exception ignored) {
                }
            }
            if (out.length() == 0 && list.isEmpty()) throw new IOException("aucune actualité « menu » trouvée sur le site");
            prefs(c).edit().putString("menus", out.toString()).remove("err").putLong("at", System.currentTimeMillis()).apply();
            return "";
        } catch (Exception e) {
            prefs(c).edit().putString("err", String.valueOf(e.getMessage())).apply();
            return String.valueOf(e.getMessage());
        }
    }

    private static long num(String url) {
        Matcher m = Pattern.compile("-(\\d+)\\.htm").matcher(url);
        return m.find() ? Long.parseLong(m.group(1)) : 0;
    }

    /** Une actualité : titre, date, texte, photos (et PDF), plus un tableau si le texte donne les plats par jour. */
    private static JSONObject article(Context c, String url, String label) throws Exception {
        String html = get(url);
        Matcher t = Pattern.compile("(?is)<h1[^>]*>(.*?)</h1>").matcher(html);
        String title = t.find() ? text(t.group(1)) : label;
        if (title.isEmpty()) title = label;
        Matcher d = Pattern.compile("(?i)publi[ée] le ([^<-]{6,60}?\\d{4})").matcher(text(html));
        String date = d.find() ? d.group(1).trim() : "";
        // contenu principal : à partir du titre, sans en-tête ni pied de page
        int start = t.find(0) ? t.start() : 0;
        int end = html.length();
        for (String stop : new String[]{"<footer", "id=\"footer\"", "class=\"footer"}) {
            int k = html.indexOf(stop, start);
            if (k > 0 && k < end) end = k;
        }
        String body = html.substring(start, end);
        LinkedHashSet<String> imgs = new LinkedHashSet<>(), pdfs = new LinkedHashSet<>();
        Matcher im = Pattern.compile("(?is)<(?:img[^>]+(?:data-src|src)|a[^>]+href)=\"([^\"]+)\"").matcher(body);
        while (im.find()) {
            String u = im.group(1).replace("&amp;", "&");
            String low = u.toLowerCase();
            if (low.startsWith("data:") || low.contains("logo") || low.contains("picto") || low.contains("icon") || low.contains("/theme") || low.contains("avatar")) continue;
            String abs = new URL(new URL(url), u).toString();
            if (low.contains(".pdf")) pdfs.add(abs);
            else if (low.matches(".*\\.(jpe?g|png|webp|gif)(\\?.*)?$") || low.contains("lecturefichier") || low.contains("download")) imgs.add(abs);
        }
        // une image peut être citée deux fois (vignette + grande) : on garde les adresses distinctes, 6 au plus
        JSONArray ji = new JSONArray();
        for (String s : imgs) if (ji.length() < 6) ji.put(s);
        JSONArray jp = new JSONArray();
        for (String s : pdfs) if (jp.length() < 4) jp.put(s);
        String plain = text(body.replaceAll("(?i)<br\\s*/?>", "\n").replaceAll("(?i)</(p|div|li|h\\d|tr)>", "\n"));
        JSONArray tab = table(plain);
        boolean ocr = false;
        // menu en photo : lu sur le téléphone (une seule fois par photo, résultat gardé)
        if (tab.length() == 0) for (int i = 0; i < ji.length() && i < 3 && tab.length() == 0; i++) {
            String u = ji.getString(i);
            JSONObject cache;
            try {
                cache = new JSONObject(prefs(c).getString("ocr", "{}"));
            } catch (Exception e) {
                cache = new JSONObject();
            }
            if (cache.has(u)) tab = cache.getJSONArray(u);
            else {
                try {
                    byte[] b = bytes(u);
                    if (b != null) tab = MenuOcr.read(c, b);
                } catch (Exception ignored) {
                }
                if (tab.length() > 0) cache.put(u, tab);   // échec (modèle pas encore prêt…) : nouvel essai au prochain passage
                java.util.Iterator<String> it = cache.keys();
                while (cache.length() > 20 && it.hasNext()) {   // on n'en garde qu'une vingtaine
                    it.next();
                    it.remove();
                }
                prefs(c).edit().putString("ocr", cache.toString()).apply();
            }
            ocr = tab.length() > 0;
        }
        return new JSONObject().put("titre", title).put("d", date).put("url", url).put("imgs", ji).put("pdfs", jp).put("table", tab).put("ocr", ocr);
    }

    private static final String[] DAYS = {"lundi", "mardi", "mercredi", "jeudi", "vendredi"};

    /** Plats par jour si le texte les contient (« LUNDI 12 … », puis une ligne par plat) ; [] sinon. */
    static JSONArray table(String plain) throws Exception {
        JSONArray out = new JSONArray();
        String[] lines = plain.split("\\n");
        JSONObject cur = null;
        for (String raw : lines) {
            String l = raw.trim();
            if (l.isEmpty()) continue;
            String low = l.toLowerCase(java.util.Locale.FRANCE);
            String day = null;
            for (String dn : DAYS) if (low.startsWith(dn)) day = dn;
            if (day != null && l.length() < 40) {
                cur = new JSONObject().put("jour", l).put("plats", new JSONArray());
                out.put(cur);
                continue;
            }
            if (cur != null && l.length() < 80 && !low.contains("publié") && !low.contains("principal") && !low.contains("gestionnaire"))
                cur.getJSONArray("plats").put(l);
        }
        JSONArray keep = new JSONArray();
        for (int i = 0; i < out.length(); i++) if (out.getJSONObject(i).getJSONArray("plats").length() > 0) keep.put(out.getJSONObject(i));
        return keep.length() >= 2 ? keep : new JSONArray();
    }

    static String state(Context c) {
        try {
            SharedPreferences p = prefs(c);
            return new JSONObject().put("url", p.getString("url", "")).put("err", p.getString("err", "")).put("at", p.getLong("at", 0))
                    .put("menus", new JSONArray(p.getString("menus", "[]"))).toString();
        } catch (Exception e) {
            return "{}";
        }
    }
}
