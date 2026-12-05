package fr.tac.sad;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;

/**
 * Version administrateur, étape 5b : « fichier de profil » d'un membre du covoiturage. Même format chiffré que la
 * sauvegarde (Backup, « GEB1 ») ; il ne contient que les réglages du covoiturage (adresse, compte, mot de passe,
 * dossier, code de partage), l'adresse du portail cantine, l'établissement Skolengo (sans aucun identifiant) et les
 * empreintes de certificats déjà acceptées. À l'import, ces réglages complètent
 * ceux du téléphone sans effacer le reste (Backup.restore, type « profil »).
 */
final class Profile {
    private Profile() {
    }

    static byte[] build(Context c, String json, String password) throws Exception {
        JSONObject u = new JSONObject(json);
        JSONObject cov = new JSONObject()
                .put("nom", u.optString("nom").trim())
                .put("adresse", u.optString("adresse").trim())
                .put("identifiant", u.optString("identifiant").trim())
                .put("motDePasse", u.optString("motDePasse"))
                .put("dossier", u.optString("dossier", "Covoiturage").trim().isEmpty() ? "Covoiturage" : u.optString("dossier").trim())
                .put("code", u.optString("code").trim());
        if (cov.optString("adresse").isEmpty() || cov.optString("identifiant").isEmpty() || cov.optString("motDePasse").isEmpty())
            throw new IllegalArgumentException("adresse, compte et mot de passe obligatoires");
        JSONObject prefs = new JSONObject(), secrets = new JSONObject().put("carpool", cov.toString());
        String pins = c.getSharedPreferences("tac_sad", Context.MODE_PRIVATE).getString("tls_pins", null);
        if (pins != null) prefs.put("tls_pins", new JSONArray().put("s").put(pins));
        JSONObject extra = new JSONObject();
        if (!u.optString("portail").trim().isEmpty()) extra.put("portail", u.optString("portail").trim());
        if (u.optJSONObject("skolengo") != null) extra.put("skolengo", u.optJSONObject("skolengo"));
        JSONObject all = new JSONObject().put("v", 1).put("type", "profil").put("at", System.currentTimeMillis())
                .put("pour", u.optString("nom")).put("prefs", prefs).put("secrets", secrets).put("extra", extra);
        return Backup.encrypt(all.toString().getBytes(StandardCharsets.UTF_8), password);
    }
}
