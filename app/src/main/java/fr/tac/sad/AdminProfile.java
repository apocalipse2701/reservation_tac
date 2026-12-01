package fr.tac.sad;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;

/**
 * Version administrateur : liste des utilisateurs (chiffrée par Android) et fabrication du « fichier de profil »
 * qu'un utilisateur importe dans son appli. Le fichier a le même format chiffré que la sauvegarde des réglages
 * (Backup, « GEB1 ») mais ne contient que les réglages fournis par l'administrateur : l'import les ajoute
 * aux réglages du téléphone sans effacer le reste.
 */
final class AdminProfile {
    private AdminProfile() {
    }

    static final String SECRET = "admin_users";

    static String users(Context c) {
        String s = Vault.getSecret(c, SECRET);
        return s == null ? "[]" : s;
    }

    static void saveUsers(Context c, String json) {
        try {
            new JSONArray(json);   // contrôle
            Vault.putSecret(c, SECRET, json);
        } catch (Exception ignored) {
        }
    }

    /** Réglages de l'administrateur utiles pour préremplir un utilisateur (Synology, code, trajet, enfants). */
    static String defaults(Context c) {
        JSONObject r = new JSONObject();
        try {
            JSONObject cov = Carpool.secret(c);
            if (cov != null) for (String k : new String[]{"adresse", "identifiant", "motDePasse", "dossier", "code"}) r.put("cov_" + k, cov.optString(k));
            JSONObject p = Perso.get(c);
            r.put("busKid", p.optString("busKid")).put("covKids", p.optString("covKids"));
            if (p.optJSONObject("route") != null) r.put("route", p.optJSONObject("route"));
        } catch (Exception ignored) {
        }
        return r.toString();
    }

    private static String randomId() {
        byte[] b = new byte[6];
        new SecureRandom().nextBytes(b);
        StringBuilder s = new StringBuilder("u");
        for (byte x : b) s.append(String.format("%02x", x));
        return s.toString();
    }

    private static boolean has(JSONObject u, String k) {
        return !u.optString(k, "").trim().isEmpty();
    }

    /** Construit le fichier chiffré du profil d'un utilisateur. */
    static byte[] build(Context c, String userJson, String password) throws Exception {
        JSONObject u = new JSONObject(userJson);
        JSONObject prefs = new JSONObject(), secrets = new JSONObject();

        JSONObject perso = new JSONObject();
        if (has(u, "busKid")) perso.put("busKid", u.optString("busKid").trim());
        if (has(u, "covKids")) perso.put("covKids", u.optString("covKids").trim());
        if (u.optJSONObject("route") != null) perso.put("route", u.optJSONObject("route"));

        // empreintes des certificats déjà acceptés par l'administrateur (évite la question « certificat ? » chez l'utilisateur)
        String pins = c.getSharedPreferences("tac_sad", Context.MODE_PRIVATE).getString("tls_pins", null);
        if (pins != null && u.optBoolean("pins", true)) prefs.put("tls_pins", new JSONArray().put("s").put(pins));

        if (has(u, "cov_adresse") && has(u, "cov_identifiant")) {
            JSONObject cov = new JSONObject()
                    .put("id", u.optString("id", "").isEmpty() ? randomId() : u.optString("id"))
                    .put("nom", u.optString("cov_nom", u.optString("nom")).trim())
                    .put("badge", u.optString("cov_badge", "").trim());
            for (String k : new String[]{"adresse", "identifiant", "motDePasse", "dossier", "code"}) cov.put(k, u.optString("cov_" + k, "").trim());
            if (cov.optString("dossier").isEmpty()) cov.put("dossier", "Covoiturage");
            secrets.put("carpool", cov.toString());
        }
        if (has(u, "mail_adresse") && has(u, "mail_motDePasse")) {
            String adr = u.optString("mail_adresse").trim();
            JSONObject m = new JSONObject().put("adresse", adr).put("motDePasse", u.optString("mail_motDePasse"))
                    .put("serveur", has(u, "mail_serveur") ? u.optString("mail_serveur").trim() : BusMail.serverFor(adr))
                    .put("expediteur", has(u, "mail_expediteur") ? u.optString("mail_expediteur").trim() : BusMail.DEFAULT_SENDER);
            secrets.put(BusMail.SECRET, m.toString());
        }
        // portail cantine : seulement l'adresse (la même pour tous) ; les identifiants sont propres à chaque utilisateur
        String portal = Perso.get(c).optString("portal", "");
        if (!portal.isEmpty()) perso.put("portal", portal);
        if (has(u, "plan_adresse") && has(u, "plan_identifiant")) {
            JSONObject pl = new JSONObject();
            for (String k : new String[]{"adresse", "identifiant", "motDePasse", "dossier", "code"}) pl.put(k, u.optString("plan_" + k, "").trim());
            secrets.put("planning_link", pl.toString());
        }

        if (perso.length() > 0) prefs.put("perso", new JSONArray().put("s").put(perso.toString()));
        JSONObject all = new JSONObject().put("v", 1).put("type", "profil").put("at", System.currentTimeMillis())
                .put("pour", u.optString("nom")).put("prefs", prefs).put("secrets", secrets);
        return Backup.encrypt(all.toString().getBytes(StandardCharsets.UTF_8), password);
    }
}
