package fr.tac.sad;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.graphics.Rect;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lit une photo de menu (sur le téléphone, ML Kit) et en tire un tableau jour → plats.
 * La photo est essayée dans les 4 sens ; on garde celui où l'on lit le plus de jours de la semaine.
 * Chaque ligne de plat est rattachée au titre de jour situé juste au-dessus, dans la même colonne.
 */
final class MenuOcr {
    private MenuOcr() {
    }

    private static final Pattern DAY = Pattern.compile("^(lundi|mardi|mercredi|jeudi|vendredi)\\b\\s*(\\d{1,2})?", Pattern.CASE_INSENSITIVE);
    private static final Pattern NOISE = Pattern.compile("(?i)coll[eè]ge|menu|semaine|principal|gestionnaire|ann[ée]e|dragon|charleville|signature|^\\W*$|^\\d+$|repas chinois|r[ée]publique|acad[ée]mie");

    /** Raison du dernier échec, pour l'afficher (modèle absent, aucun jour lu…). */
    static final ThreadLocal<String> LAST = new ThreadLocal<>();
    /** Sens de lecture trouvé (0, 90, 180, 270 : rotation à appliquer pour remettre l'image droite) ; -1 si inconnu. */
    static final ThreadLocal<Integer> DEG = new ThreadLocal<>();

    private static final class Line {
        String t;
        Rect r;
    }

    /** Tableau [{jour, plats:[…]}] lu sur l'image ; [] si moins de 2 jours reconnus. */
    static JSONArray read(Context c, byte[] img) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(img, 0, img.length, o);
            int s = 1;
            while (Math.max(o.outWidth, o.outHeight) / s > 2400) s *= 2;
            o = new BitmapFactory.Options();
            o.inSampleSize = s;
            Bitmap src = BitmapFactory.decodeByteArray(img, 0, img.length, o);
            if (src == null) {
                LAST.set("image illisible");
                return new JSONArray();
            }
            TextRecognizer rec = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
            DEG.set(-1);
            List<Line> best = null;
            int bestDays = 0, bestDeg = -1;
            int[] words = new int[4];
            String bestHeader = "";
            for (int deg : new int[]{0, 90, 270, 180}) {
                Bitmap b = src;
                if (deg != 0) {
                    Matrix m = new Matrix();
                    m.postRotate(deg);
                    b = Bitmap.createBitmap(src, 0, 0, src.getWidth(), src.getHeight(), m, true);
                }
                Text t = Tasks.await(rec.process(InputImage.fromBitmap(b, 0)));
                List<Line> lines = new ArrayList<>();
                int days = 0;
                StringBuilder header = new StringBuilder();
                for (Text.TextBlock bl : t.getTextBlocks())
                    for (Text.Line ln : bl.getLines()) {
                        if (ln.getBoundingBox() == null) continue;
                        Line l = new Line();
                        l.t = ln.getText().trim();
                        l.r = ln.getBoundingBox();
                        lines.add(l);
                        if (DAY.matcher(l.t).find()) days++;
                        if (l.t.toLowerCase(Locale.FRANCE).contains("semaine")) header.append(l.t);
                    }
                int wcount = 0;   // mots lisibles : sert à trouver le bon sens même sans jours de la semaine
                for (Line l : lines) if (l.t.matches(".*[A-Za-zÀ-ÿ]{4,}.*")) wcount++;
                if (days > bestDays || (days == bestDays && bestDays == 0 && wcount > words[0])) {
                    if (days == 0) words[0] = wcount;
                    bestDays = days;
                    best = lines;
                    bestDeg = deg;
                    bestHeader = header.toString();
                }
                if (b != src) b.recycle();
                if (days >= 4) break;
            }
            rec.close();
            src.recycle();
            DEG.set(bestDeg);
            if (best == null || bestDays < 2) {
                LAST.set("jours de la semaine non trouvés : " + bestDays);
                return new JSONArray();
            }
            JSONArray t = table(best, bestHeader);
            if (t.length() == 0) LAST.set("plats non rattachés aux jours");
            return t;
        } catch (Throwable e) {
            String m = String.valueOf(e.getMessage());
            LAST.set(m.toLowerCase(Locale.ROOT).contains("download") || m.toLowerCase(Locale.ROOT).contains("model") ? "modèle de lecture en cours de téléchargement par les services Google, nouvel essai plus tard" : "lecture impossible : " + m);
            return new JSONArray();
        }
    }

    private static JSONArray table(List<Line> lines, String header) throws Exception {
        List<Line> heads = new ArrayList<>();
        for (Line l : lines) if (DAY.matcher(l.t).find() && l.t.length() < 30) heads.add(l);
        List<List<String>> dishes = new ArrayList<>();
        for (int i = 0; i < heads.size(); i++) dishes.add(new ArrayList<>());
        List<Line> rest = new ArrayList<>(lines);
        rest.removeAll(heads);
        java.util.Collections.sort(rest, (a, b) -> a.r.top - b.r.top);
        for (Line l : rest) {
            if (NOISE.matcher(l.t).find() || l.t.length() < 3) continue;
            // titre de jour au-dessus de la ligne, dont la colonne recouvre la ligne ; le plus proche
            int pick = -1;
            double bestD = Double.MAX_VALUE;
            for (int i = 0; i < heads.size(); i++) {
                Rect h = heads.get(i).r;
                if (h.top > l.r.top) continue;
                int hw = Math.max(h.width(), 1);
                int left = h.left - hw, right = h.right + hw;   // colonnes un peu plus larges que le titre
                int cx = l.r.centerX();
                if (cx < left || cx > right) continue;
                double d = (l.r.top - h.bottom) + Math.abs(cx - h.centerX()) * 0.5;
                if (d < bestD) {
                    bestD = d;
                    pick = i;
                }
            }
            if (pick >= 0 && bestD < heads.get(pick).r.height() * 14) dishes.get(pick).add(clean(l.t));
        }
        // ordre de la semaine
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < heads.size(); i++) order.add(i);
        String[] week = {"lundi", "mardi", "mercredi", "jeudi", "vendredi"};
        java.util.Collections.sort(order, (a, b) -> idx(week, heads.get(a).t) - idx(week, heads.get(b).t));
        JSONArray out = new JSONArray();
        for (int i : order) {
            if (dishes.get(i).isEmpty()) continue;
            Matcher m = DAY.matcher(heads.get(i).t);
            String jour = m.find() ? cap(m.group(1)) + (m.group(2) == null ? "" : " " + m.group(2)) : heads.get(i).t;
            // un plat coupé sur deux lignes (« Pêche au thon / Tomate au » + « thon ») est recollé
            List<String> merged = new ArrayList<>();
            for (String d : dishes.get(i)) {
                if (!merged.isEmpty() && (Character.isLowerCase(d.charAt(0)) || merged.get(merged.size() - 1).matches(".*\\b(au|aux|à|a|de|du|des|et|en|/|-)$")))
                    merged.set(merged.size() - 1, merged.get(merged.size() - 1) + " " + d);
                else merged.add(d);
            }
            String extra = heads.get(i).t.length() > m.end() ? heads.get(i).t.substring(m.end()).trim() : "";
            JSONObject row = new JSONObject().put("jour", jour).put("plats", new JSONArray(merged));
            if (!extra.isEmpty()) row.put("note", extra);
            out.put(row);
        }
        for (int i = 0; i < out.length(); i++)
            if (out.getJSONObject(i).getJSONArray("plats").length() > 8) return new JSONArray();   // grille d'un mois entier : pas fiable
        return out.length() >= 2 ? out : new JSONArray();
    }

    /** Image tournée de « deg » degrés (JPEG) ; l'original si deg vaut 0 ou -1. */
    static byte[] rotate(byte[] img, int deg) {
        if (deg <= 0 || img == null) return img;
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(img, 0, img.length, o);
            int s = 1;
            while (Math.max(o.outWidth, o.outHeight) / s > 2600) s *= 2;
            o = new BitmapFactory.Options();
            o.inSampleSize = s;
            Bitmap b = BitmapFactory.decodeByteArray(img, 0, img.length, o);
            if (b == null) return img;
            Matrix m = new Matrix();
            m.postRotate(deg);
            Bitmap r = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            r.compress(Bitmap.CompressFormat.JPEG, 88, out);
            if (r != b) r.recycle();
            b.recycle();
            return out.toByteArray();
        } catch (Throwable e) {
            return img;
        }
    }

    private static int idx(String[] week, String t) {
        String l = t.toLowerCase(Locale.FRANCE);
        for (int i = 0; i < week.length; i++) if (l.startsWith(week[i])) return i;
        return 9;
    }

    private static String cap(String s) {
        return s.substring(0, 1).toUpperCase(Locale.FRANCE) + s.substring(1).toLowerCase(Locale.FRANCE);
    }

    private static String clean(String s) {
        String t = s.replaceAll("\\s+", " ").trim();
        // MAJUSCULES → Majuscule initiale
        if (t.equals(t.toUpperCase(Locale.FRANCE)) && t.length() > 3) t = cap(t);
        return t;
    }
}
