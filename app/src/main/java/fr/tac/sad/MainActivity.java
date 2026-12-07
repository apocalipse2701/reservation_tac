package fr.tac.sad;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

public class MainActivity extends Activity {

    private static final String API_PREFIX = "https://ardenne-metropole-tad.nuamouv.com/api/";
    private WebView web;
    private android.widget.FrameLayout root;
    private SharedPreferences prefs;

    // ------------------------------------------------------------------ verrouillage (empreinte / code du téléphone)
    private boolean unlocked = false, prompting = false;
    private long pausedAt = 0;
    private android.view.View lockView;
    private String pendingProfile, pendingProfilePassword;
    private static final int REQ_UNLOCK = 61, REQ_BACKUP_SAVE = 62, REQ_BACKUP_OPEN = 63, REQ_TEXT_OPEN = 64, REQ_PROFILE_SAVE = 65, REQ_SKOLENGO = 66;
    private String pendingBackupPassword;

    boolean lockOn() {
        return "true".equals(prefs.getString("lock_on", null));
    }

    static boolean deviceSecure(Context c) {
        android.app.KeyguardManager km = (android.app.KeyguardManager) c.getSystemService(KEYGUARD_SERVICE);
        return km != null && km.isDeviceSecure();
    }

    private void showLockScreen(boolean show) {
        if (show) {
            if (lockView == null) {
                android.widget.LinearLayout l = new android.widget.LinearLayout(this);
                l.setOrientation(android.widget.LinearLayout.VERTICAL);
                l.setGravity(android.view.Gravity.CENTER);
                l.setBackgroundColor(android.graphics.Color.parseColor("#0A6E4F"));
                android.widget.TextView t = new android.widget.TextView(this);
                t.setText("🔒\n\nGestion administrative enfants\nest verrouillée");
                t.setTextColor(android.graphics.Color.WHITE);
                t.setTextSize(20);
                t.setGravity(android.view.Gravity.CENTER);
                l.addView(t);
                android.widget.Button b = new android.widget.Button(this);
                b.setText("Déverrouiller");
                b.setOnClickListener(v -> askUnlock(null));
                android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(-2, -2);
                lp.topMargin = (int) (32 * getResources().getDisplayMetrics().density);
                l.addView(b, lp);
                l.setClickable(true);
                lockView = l;
                root.addView(lockView, new android.widget.FrameLayout.LayoutParams(-1, -1));
            }
            lockView.setVisibility(android.view.View.VISIBLE);
            web.setVisibility(android.view.View.INVISIBLE);
        } else {
            if (lockView != null) lockView.setVisibility(android.view.View.GONE);
            web.setVisibility(android.view.View.VISIBLE);
        }
    }

    /** Demande l'empreinte (ou le code du téléphone). then : appelé avec true/false (null = déverrouillage de l'appli). */
    private void askUnlock(final java.util.function.Consumer<Boolean> then) {
        if (prompting) return;
        if (!deviceSecure(this)) {   // plus de verrouillage sur le téléphone : on ne bloque pas l'appli
            done(then, true);
            return;
        }
        prompting = true;
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            android.hardware.biometrics.BiometricPrompt.Builder b = new android.hardware.biometrics.BiometricPrompt.Builder(this)
                    .setTitle("Déverrouiller l'appli")
                    .setSubtitle("Empreinte, visage ou code du téléphone");
            if (android.os.Build.VERSION.SDK_INT >= 30)
                b.setAllowedAuthenticators(android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_WEAK
                        | android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL);
            else b.setDeviceCredentialAllowed(true);
            b.build().authenticate(new android.os.CancellationSignal(), getMainExecutor(),
                    new android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                        @Override
                        public void onAuthenticationSucceeded(android.hardware.biometrics.BiometricPrompt.AuthenticationResult r) {
                            prompting = false;
                            done(then, true);
                        }

                        @Override
                        public void onAuthenticationError(int code, CharSequence msg) {
                            prompting = false;
                            done(then, false);
                        }
                    });
        } else {
            android.app.KeyguardManager km = (android.app.KeyguardManager) getSystemService(KEYGUARD_SERVICE);
            Intent i = km.createConfirmDeviceCredentialIntent("Déverrouiller l'appli", "Code ou empreinte du téléphone");
            if (i == null) {
                prompting = false;
                done(then, true);
                return;
            }
            unlockThen = then;
            startActivityForResult(i, REQ_UNLOCK);
        }
    }

    private java.util.function.Consumer<Boolean> unlockThen;

    private void done(java.util.function.Consumer<Boolean> then, boolean ok) {
        if (then != null) {
            then.accept(ok);
            return;
        }
        if (ok) {
            unlocked = true;
            pausedAt = 0;
            showLockScreen(false);
        } else showLockScreen(true);
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        CrashLog.install(getApplicationContext());
        Perso.refresh(this);
        prefs = getSharedPreferences("tac_sad", MODE_PRIVATE);

        web = new WebView(this);
        root = new android.widget.FrameLayout(this);
        root.addView(web);
        setContentView(root);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);

        // Affiche les boîtes de dialogue JavaScript (confirm / prompt)
        // confirmations et saisies : fenêtre sans le titre « La page file:// indique »
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onJsAlert(WebView v, String url, String msg, android.webkit.JsResult r) {
                new android.app.AlertDialog.Builder(MainActivity.this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                        .setMessage(msg).setPositiveButton("OK", (d, w) -> r.confirm())
                        .setOnCancelListener(d -> r.confirm()).show();
                return true;
            }

            @Override
            public boolean onJsConfirm(WebView v, String url, String msg, android.webkit.JsResult r) {
                new android.app.AlertDialog.Builder(MainActivity.this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                        .setMessage(msg).setPositiveButton("OK", (d, w) -> r.confirm())
                        .setNegativeButton("Annuler", (d, w) -> r.cancel())
                        .setOnCancelListener(d -> r.cancel()).show();
                return true;
            }

            @Override
            public boolean onJsPrompt(WebView v, String url, String msg, String def, android.webkit.JsPromptResult r) {
                final android.widget.EditText in = new android.widget.EditText(MainActivity.this);
                in.setText(def == null ? "" : def);
                in.setSelection(in.getText().length());
                android.widget.FrameLayout f = new android.widget.FrameLayout(MainActivity.this);
                int p = (int) (20 * getResources().getDisplayMetrics().density);
                f.setPadding(p, 0, p, 0);
                f.addView(in);
                new android.app.AlertDialog.Builder(MainActivity.this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                        .setMessage(msg).setView(f)
                        .setPositiveButton("OK", (d, w) -> r.confirm(in.getText().toString()))
                        .setNegativeButton("Annuler", (d, w) -> r.cancel())
                        .setOnCancelListener(d -> r.cancel()).show();
                return true;
            }
        });
        // Les liens (ex. règlement PDF) s'ouvrent dans le navigateur du téléphone
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri u = request.getUrl();
                if ("file".equals(u.getScheme())) return false;
                startActivity(new Intent(Intent.ACTION_VIEW, u));
                return true;
            }
        });
        web.addJavascriptInterface(new Bridge(), "Android");

        if (savedInstanceState != null) web.restoreState(savedInstanceState);
        else {
            String page = getIntent() != null ? getIntent().getStringExtra("page") : null;
            web.loadUrl("file:///android_asset/index.html" + ("covoit".equals(page) ? "#covoit" : "cantine".equals(page) ? "#cantine" : "edt".equals(page) ? "#edt" : "ecole".equals(page) ? "#ecole" : ""));
            if (Vault.has(this)) CantineWatch.schedule(this);
            if (Skolengo.state(this) != null) Skolengo.schedule(this);
            if (One.on(this)) One.schedule(this);
            if (Vault.getSecret(this, "carpool") != null) Carpool.schedule(this);  // vérifications du covoiturage
            Updater.check(this, true); // recherche discrète d'une nouvelle version
            Holidays.refreshAsync(this, false); // dates des vacances scolaires (une fois par semaine)
            CrashLog.showIfAny(this);  // plantage précédent : on l'affiche pour pouvoir l'envoyer
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        web.saveState(outState);
    }

    private static final int REQ_LOGIN = 42;

    /** Appli au premier plan (pour afficher une fenêtre plutôt qu'une notification). */
    static volatile MainActivity foreground;

    @Override
    protected void onResume() {
        super.onResume();
        foreground = this;
        if (lockOn() && !prompting && (!unlocked || (pausedAt > 0 && System.currentTimeMillis() - pausedAt > 60_000))) {
            unlocked = false;
            showLockScreen(true);
            askUnlock(null);
        }
        if (web != null) web.evaluateJavascript("window.checkNews && window.checkNews()", null);
        // une demande de bus attend sa réponse : coup d'œil à la boîte mail
        if (BusMail.pending(this).length() > 0 && Vault.getSecret(this, BusMail.SECRET) != null) {
            final android.content.Context c = getApplicationContext();
            new Thread(() -> BusMail.checkAndTell(c)).start();
        }
    }

    @Override
    protected void onPause() {
        foreground = null;
        if (!prompting) pausedAt = System.currentTimeMillis();
        super.onPause();
    }

    void showCantineNews(java.util.List<String> news) {
        final String js = "window.showNews && window.showNews(" + new org.json.JSONArray(news).toString() + ")";
        runOnUiThread(() -> {
            if (web != null) web.evaluateJavascript(js, null);
        });
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        String pg = intent.getStringExtra("page");
        if ("covoit".equals(pg) || "cantine".equals(pg) || "edt".equals(pg) || "ecole".equals(pg)) web.evaluateJavascript("location.hash='" + pg + "'", null);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_LOGIN) web.evaluateJavascript("window.onPortalLogin && window.onPortalLogin()", null);
        if (requestCode == REQ_SKOLENGO) {
            String r = SkolengoLoginActivity.RESULT;
            if (r == null) r = "{\"ok\":false,\"annule\":true}";
            web.evaluateJavascript("window.__skoDone && window.__skoDone(" + JSONObject.quote(r) + ")", null);
        }
        if (requestCode == REQ_PROFILE_SAVE) {
            final String prof = pendingProfile, pwd = pendingProfilePassword;
            pendingProfile = null;
            pendingProfilePassword = null;
            final Uri uri = resultCode == RESULT_OK && data != null ? data.getData() : null;
            final Context app = getApplicationContext();
            new Thread(() -> {
                JSONObject r = new JSONObject();
                try {
                    if (uri == null || prof == null) r.put("ok", false).put("annule", true);
                    else {
                        byte[] b = Profile.build(app, prof, pwd);
                        try (OutputStream o = getContentResolver().openOutputStream(uri, "wt")) {
                            o.write(b);
                        }
                        r.put("ok", true);
                    }
                } catch (Exception e) {
                    try {
                        r.put("ok", false).put("erreur", e.getMessage() == null ? "erreur" : e.getMessage());
                    } catch (Exception ignored) {
                    }
                }
                final String js = "window.__profileDone && window.__profileDone(" + JSONObject.quote(r.toString()) + ")";
                web.post(() -> web.evaluateJavascript(js, null));
            }).start();
            return;
        }
        if (requestCode == REQ_TEXT_OPEN) {
            final Uri uri = resultCode == RESULT_OK && data != null ? data.getData() : null;
            new Thread(() -> {
                String text = null;
                if (uri != null) try (InputStream in = getContentResolver().openInputStream(uri)) {
                    byte[] b = Backup.readAll(in);
                    if (b.length <= 300_000) text = new String(b, StandardCharsets.UTF_8).replace("\uFEFF", "");
                } catch (Exception ignored) {
                }
                final String js = "window.__textFileDone && window.__textFileDone(" + (text == null ? "null" : JSONObject.quote(text)) + ")";
                web.post(() -> web.evaluateJavascript(js, null));
            }).start();
        }
        if (requestCode == REQ_UNLOCK) {
            prompting = false;
            java.util.function.Consumer<Boolean> t = unlockThen;
            unlockThen = null;
            done(t, resultCode == RESULT_OK);
        }
        if ((requestCode == REQ_BACKUP_SAVE || requestCode == REQ_BACKUP_OPEN)) {
            final String pwd = pendingBackupPassword;
            pendingBackupPassword = null;
            if (resultCode != RESULT_OK || data == null || data.getData() == null || pwd == null) {
                backupDone("{\"ok\":false,\"annule\":true}");
                return;
            }
            final Uri uri = data.getData();
            final boolean save = requestCode == REQ_BACKUP_SAVE;
            final Context app = getApplicationContext();
            new Thread(() -> {
                JSONObject r = new JSONObject();
                try {
                    if (save) {
                        byte[] b = Backup.build(app, pwd);
                        try (OutputStream o = getContentResolver().openOutputStream(uri, "wt")) {
                            o.write(b);
                        }
                        prefs.edit().putLong("backup_at", System.currentTimeMillis()).apply();
                        r.put("ok", true).put("fichier", true);
                    } else {
                        byte[] b;
                        try (InputStream in = getContentResolver().openInputStream(uri)) {
                            b = Backup.readAll(in);
                        }
                        r.put("ok", true).put("n", Backup.restore(app, b, pwd)).put("restaure", true);
                    }
                } catch (Exception e) {
                    try {
                        r.put("ok", false).put("erreur", e.getMessage() == null ? "erreur" : e.getMessage());
                    } catch (Exception ignored) {
                    }
                }
                backupDone(r.toString());
            }).start();
        }
        if ((requestCode == REQ_PHOTO_CAM || requestCode == REQ_PHOTO_GAL) && resultCode == RESULT_OK && data != null) {
            final Intent d = data;
            final boolean cam = requestCode == REQ_PHOTO_CAM;
            new Thread(() -> {
                String url = "";
                try {
                    android.graphics.Bitmap bm = cam ? (android.graphics.Bitmap) d.getExtras().get("data") : loadImage(d.getData());
                    if (bm != null) url = "data:image/jpeg;base64," + avatar(bm);
                } catch (Throwable t) {
                    CrashLog.save(getApplicationContext(), t);
                }
                final String js = "window.__photoDone && window.__photoDone(" + JSONObject.quote(url) + ")";
                web.post(() -> web.evaluateJavascript(js, null));
            }).start();
        }
    }

    private static final int REQ_PHOTO_CAM = 51, REQ_PHOTO_GAL = 52;

    private void backupDone(String json) {
        final String js = "window.__backupDone && window.__backupDone(" + JSONObject.quote(json) + ")";
        web.post(() -> web.evaluateJavascript(js, null));
    }

    /** Image de la galerie, réduite et remise à l'endroit (orientation EXIF). */
    private android.graphics.Bitmap loadImage(android.net.Uri uri) throws Exception {
        android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            android.graphics.BitmapFactory.decodeStream(in, null, o);
        }
        int s = 1;
        while (Math.min(o.outWidth, o.outHeight) / (s * 2) >= 400) s *= 2;
        o = new android.graphics.BitmapFactory.Options();
        o.inSampleSize = s;
        android.graphics.Bitmap bm;
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            bm = android.graphics.BitmapFactory.decodeStream(in, null, o);
        }
        int rot = 0;
        if (android.os.Build.VERSION.SDK_INT >= 24) try (InputStream in = getContentResolver().openInputStream(uri)) {
            int or = new android.media.ExifInterface(in).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1);
            rot = or == 6 ? 90 : or == 3 ? 180 : or == 8 ? 270 : 0;
        } catch (Exception ignored) {
        }
        if (bm != null && rot != 0) {
            android.graphics.Matrix m = new android.graphics.Matrix();
            m.postRotate(rot);
            bm = android.graphics.Bitmap.createBitmap(bm, 0, 0, bm.getWidth(), bm.getHeight(), m, true);
        }
        return bm;
    }

    /** Carré centré de 192 px, JPEG, en base64 (quelques Ko). */
    private static String avatar(android.graphics.Bitmap bm) {
        int side = Math.min(bm.getWidth(), bm.getHeight());
        android.graphics.Bitmap sq = android.graphics.Bitmap.createBitmap(bm, (bm.getWidth() - side) / 2, (bm.getHeight() - side) / 2, side, side);
        android.graphics.Bitmap small = android.graphics.Bitmap.createScaledBitmap(sq, 192, 192, true);
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        small.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, out);
        return android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP);
    }

    @Override
    public void onBackPressed() {
        // d'abord fermer une sous-page ouverte (réglages du covoiturage, du planning…)
        web.evaluateJavascript("window.closeTopSheet ? window.closeTopSheet() : false", v -> {
            if ("true".equals(v)) return;
            if (web.canGoBack()) web.goBack();
            else MainActivity.super.onBackPressed();
        });
    }

    /** Pont appelé depuis la page : requêtes réseau (sans restriction CORS) et stockage local. */
    private class Bridge {

        @JavascriptInterface
        public String getPref(String key) {
            return prefs.getString(key, null);
        }

        @JavascriptInterface
        public void setPref(String key, String value) {
            prefs.edit().putString(key, value).apply();
        }

        /** Lien avec Planning Commandes : réglages (sans secrets), enregistrement, lecture du planning partagé. */
        /** Couleur de la barre d'état du téléphone, assortie au thème choisi. */
        @JavascriptInterface
        public void setBarColor(final String hex) {
            runOnUiThread(() -> {
                try {
                    int col = android.graphics.Color.parseColor(hex);
                    getWindow().setStatusBarColor(col);
                    // barre claire (thème Moderne) : icônes sombres pour rester lisibles
                    double lum = (0.299 * android.graphics.Color.red(col) + 0.587 * android.graphics.Color.green(col) + 0.114 * android.graphics.Color.blue(col)) / 255;
                    boolean light = lum > 0.7;
                    if (android.os.Build.VERSION.SDK_INT >= 30) {
                        android.view.WindowInsetsController wic = getWindow().getInsetsController();
                        if (wic != null) wic.setSystemBarsAppearance(light ? android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS : 0,
                                android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS);
                    } else {
                        android.view.View dv = getWindow().getDecorView();
                        int f = dv.getSystemUiVisibility();
                        dv.setSystemUiVisibility(light ? f | android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR : f & ~android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
                    }
                } catch (Exception ignored) {
                }
            });
        }

        // ---------------- Réponses de la compagnie de bus par mail
        @JavascriptInterface
        public void busSent(String day, String aller) {
            BusMail.sent(MainActivity.this, day, aller);
            if (Vault.getSecret(MainActivity.this, BusMail.SECRET) != null) BusMailWatch.schedule(MainActivity.this);
        }

        /** Demandes de bus sans réponse : [{day, aller, at}]. */
        @JavascriptInterface
        public String busPending() {
            return BusMail.pending(MainActivity.this).toString();
        }

        /** Validation (ok) ou refus (ko) à la main. */
        @JavascriptInterface
        public boolean busResolve(String at, String st) {
            try {
                return BusMail.resolve(MainActivity.this, Long.parseLong(at), "ko".equals(st) ? "ko" : "ok");
            } catch (Exception e) {
                return false;
            }
        }

        @JavascriptInterface
        public void busForce(String day, String aller, String st) {
            BusMail.force(MainActivity.this, day, aller, st);
        }

        @JavascriptInterface
        public String mailSettings() {
            return BusMail.settings(MainActivity.this);
        }

        @JavascriptInterface
        public String mailServerFor(String address) {
            return BusMail.serverFor(address);
        }

        @JavascriptInterface
        public void mailSave(String json) {
            BusMail.save(MainActivity.this, json);
            if (BusMail.pending(MainActivity.this).length() > 0) BusMailWatch.schedule(MainActivity.this);
        }

        /** Relève tout de suite ; {ok, news[], erreur}. */
        @JavascriptInterface
        public void mailCheck(final String id) {
            new Thread(() -> {
                JSONObject r = new JSONObject();
                try {
                    r.put("ok", true).put("news", new org.json.JSONArray(BusMail.check(MainActivity.this)));
                } catch (Throwable t) {
                    try {
                        String m = t.getMessage();
                        if (t instanceof java.net.UnknownHostException) m = "serveur de messagerie introuvable";
                        r.put("ok", false).put("erreur", m == null ? t.getClass().getSimpleName() : m);
                    } catch (Exception ignored) {
                    }
                }
                answer("__mailDone", id, r.toString());
            }).start();
        }

        /** Réglages personnels modifiés : adresse du portail, widget. */
        @JavascriptInterface
        public void persoChanged() {
            Perso.refresh(MainActivity.this);
            CalendarWidget.refreshAll(getApplicationContext());
        }

        /** Nombre de widgets posés sur l'écran d'accueil. */
        @JavascriptInterface
        public int widgetCount() {
            return CalendarWidget.widgetIds(MainActivity.this).length;
        }

        /** Ouvre les réglages du widget (le n-ième s'il y en a plusieurs). */
        @JavascriptInterface
        public void configureWidget(int index) {
            int[] ids = CalendarWidget.widgetIds(MainActivity.this);
            if (ids.length == 0) return;
            int id = ids[Math.max(0, Math.min(ids.length - 1, index))];
            runOnUiThread(() -> startActivity(new Intent(MainActivity.this, WidgetConfigActivity.class)
                    .putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, id)));
        }

        /** L'utilisateur fait confiance au certificat de son NAS (empreinte SHA-256). */
        @JavascriptInterface
        public void trustCertificate(String server, String fingerprint) {
            Tls.trust(MainActivity.this, server, fingerprint);
        }

        // ---------------- Covoiturage
        @JavascriptInterface
        public String carpoolSettings() {
            return Carpool.settings(MainActivity.this);
        }

        @JavascriptInterface
        public void carpoolSave(String json) {
            Carpool.save(MainActivity.this, json);
        }

        /** Code du covoiturage de CE téléphone (pour le comparer avec celui des autres). */
        @JavascriptInterface
        public String carpoolShowCode() {
            try {
                org.json.JSONObject o = Carpool.secret(MainActivity.this);
                return o == null ? "" : o.optString("code");
            } catch (Exception e) {
                return "";
            }
        }

        @JavascriptInterface
        public String carpoolNewCode() {
            return Carpool.newCode();
        }

        @JavascriptInterface
        public void carpoolSeen(String at) {
            try {
                Carpool.markSeen(MainActivity.this, Long.parseLong(at));
            } catch (Exception ignored) {
            }
        }

        @JavascriptInterface
        public void carpoolFetch(final String id, final String unused) {
            new Thread(() -> answer("__carpoolDone", id, Carpool.fetch(MainActivity.this))).start();
        }

        @JavascriptInterface
        public void carpoolPut(final String id, final String arg) {
            new Thread(() -> answer("__carpoolDone", id, Carpool.put(MainActivity.this, arg))).start();
        }

        /** Autorisation d'afficher les notifications (Android 13 et plus). */
        @JavascriptInterface
        public void askNotifications() {
            if (android.os.Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                runOnUiThread(() -> requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 5));
            }
        }

        @JavascriptInterface
        public boolean hasPlanningLink() {
            return BuildConfig.PLANNING;
        }

        // ---- verrouillage
        @JavascriptInterface
        public String lockState() {
            try {
                return new JSONObject().put("on", lockOn()).put("possible", deviceSecure(MainActivity.this)).toString();
            } catch (Exception e) {
                return "{}";
            }
        }

        /** Active / désactive : demande d'abord l'empreinte pour vérifier que ça marche. */
        @JavascriptInterface
        public void lockSet(final boolean on) {
            runOnUiThread(() -> askUnlock(ok -> {
                if (ok) {
                    prefs.edit().putString("lock_on", on ? "true" : "false").apply();
                    unlocked = true;
                }
                web.evaluateJavascript("window.__lockDone && window.__lockDone(" + ok + ")", null);
            }));
        }

        // ---- sauvegarde des réglages
        @JavascriptInterface
        public void backupSynology(final String mode, final String password) {
            new Thread(() -> backupDone("save".equals(mode) ? Backup.toSynology(MainActivity.this, password) : Backup.fromSynology(MainActivity.this, password))).start();
        }

        /** État de l'appli : permissions Android et dernières réussites / erreurs de chaque service. */
        @JavascriptInterface
        public String appHealth() {
            try {
                JSONObject h = new JSONObject();
                android.app.NotificationManager nm = (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                h.put("notif", nm == null || android.os.Build.VERSION.SDK_INT < 24 || nm.areNotificationsEnabled());
                h.put("exact", android.os.Build.VERSION.SDK_INT < 31 || ((android.app.AlarmManager) getSystemService(ALARM_SERVICE)).canScheduleExactAlarms());
                android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
                h.put("battery", pm == null || pm.isIgnoringBatteryOptimizations(getPackageName()));
                h.put("covOn", Carpool.secret(MainActivity.this) != null).put("cov401", prefs.getBoolean("carpool_401", false))
                        .put("covOk", prefs.getLong("health_cov_ok", 0)).put("covErr", prefs.getString("health_cov_err", ""));
                h.put("portalLogin", Vault.has(MainActivity.this)).put("cantOk", prefs.getLong("health_cantine_ok", 0)).put("cantKo", prefs.getLong("health_cantine_ko", 0));
                h.put("busPending", BusMail.pending(MainActivity.this).length()).put("busOk", prefs.getLong("health_busmail_ok", 0)).put("busErr", prefs.getString("health_busmail_err", ""));
                h.put("skoOn", Skolengo.state(MainActivity.this) != null).put("skoAt", prefs.getLong("sko_at", 0)).put("skoErr", prefs.getString("sko_err", ""));
                h.put("planning401", prefs.getBoolean("planning_401", false));
                h.put("backupAt", prefs.getLong("backup_at", 0)).put("backupAuto", Vault.getSecret(MainActivity.this, Backup.AUTO_KEY) != null)
                        .put("backupErr", prefs.getString("backup_auto_err", ""));
                h.put("crash", prefs.getString("last_crash", "").isEmpty() ? "" : "oui");
                return h.toString();
            } catch (Exception e) {
                return "{}";
            }
        }

        /** Ouvre le bon écran des réglages Android : "notif", "exact" (heure exacte des réveils) ou "battery". */
        @JavascriptInterface
        public void openSystem(String kind) {
            runOnUiThread(() -> {
                Intent i;
                if ("notif".equals(kind)) i = new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName());
                else if ("exact".equals(kind) && android.os.Build.VERSION.SDK_INT >= 31) i = new Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + getPackageName()));
                else if ("battery".equals(kind)) i = new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName()));
                else i = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()));
                try {
                    startActivity(i);
                } catch (Exception e) {
                    try {
                        startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
                    } catch (Exception ignored) {
                    }
                }
            });
        }

        /** Sauvegarde automatique hebdomadaire : password vide = désactivée. */
        @JavascriptInterface
        public void backupAuto(String password) {
            if (password == null || password.isEmpty()) Vault.removeSecret(MainActivity.this, Backup.AUTO_KEY);
            else {
                Vault.putSecret(MainActivity.this, Backup.AUTO_KEY, password);
                prefs.edit().putLong("backup_auto_try", 0).apply();
                new Thread(() -> Backup.autoMaybe(MainActivity.this)).start();
            }
        }

        @JavascriptInterface
        public boolean backupAutoOn() {
            String v = Vault.getSecret(MainActivity.this, Backup.AUTO_KEY);
            return v != null && !v.isEmpty();
        }

        @JavascriptInterface
        public void backupFile(final String mode, final String password) {
            runOnUiThread(() -> {
                pendingBackupPassword = password;
                Intent i;
                if ("save".equals(mode)) {
                    i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/octet-stream")
                            .putExtra(Intent.EXTRA_TITLE, "sauvegarde-gestion-enfants.bin");
                    startActivityForResult(i, REQ_BACKUP_SAVE);
                } else {
                    i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
                    startActivityForResult(i, REQ_BACKUP_OPEN);
                }
            });
        }

        // ---- réveil avant d'aller chercher les enfants
        @JavascriptInterface
        public String alarmSettings() {
            try {
                long next = 0;
                JSONObject a = new JSONObject(prefs.getString("alarms", "{}"));
                for (java.util.Iterator<String> it = a.keys(); it.hasNext(); ) {
                    long t = a.optLong(it.next());
                    if (t > System.currentTimeMillis() && (next == 0 || t < next)) next = t;
                }
                boolean exact = android.os.Build.VERSION.SDK_INT < 31
                        || ((android.app.AlarmManager) getSystemService(ALARM_SERVICE)).canScheduleExactAlarms();
                org.json.JSONArray list = new org.json.JSONArray();
                for (int n = 0; n < 2; n++)
                    list.put(new JSONObject().put("on", PickupAlarm.on(MainActivity.this, n)).put("min", PickupAlarm.minutes(MainActivity.this, n))
                            .put("lvl", PickupAlarm.level(MainActivity.this, n)));
                return new JSONObject().put("list", list).put("next", next).put("exact", exact).toString();
            } catch (Exception e) {
                return "{}";
            }
        }

        @JavascriptInterface
        public void alarmSave(int n, boolean on, int min, String lvl) {
            if (n < 0 || n > 1) return;
            prefs.edit().putString(PickupAlarm.P[n] + "_on", on ? "true" : "false").putString(PickupAlarm.P[n] + "_min", String.valueOf(min))
                    .putString(PickupAlarm.P[n] + "_lvl", lvl).apply();
            PickupAlarm.syncFromCache(MainActivity.this);
        }

        @JavascriptInterface
        public void alarmTest(int n) {
            PickupAlarm.test(MainActivity.this, n < 0 || n > 1 ? 0 : n);
        }

        // ---- version administrateur (étape 1 : test de la connexion au NAS)
        @JavascriptInterface
        public boolean isAdmin() {
            return BuildConfig.ADMIN;
        }

        /** Test de connexion administrateur à DSM ; résultat (avec journal) dans window.__synoTest(json). */
        @JavascriptInterface
        public void synoTest(final String argsJson) {
            if (!BuildConfig.ADMIN) return;
            new Thread(() -> {
                String r;
                try {
                    JSONObject a = new JSONObject(argsJson);
                    r = SynoAdmin.test(MainActivity.this, a.optString("dsm"), a.optString("admin"), a.optString("motDePasse"), a.optString("otp"));
                } catch (Exception e) {
                    r = "{\"ok\":false,\"erreur\":\"paramètres incorrects\"}";
                }
                final String js = "window.__synoTest && window.__synoTest(" + JSONObject.quote(r) + ")";
                web.post(() -> web.evaluateJavascript(js, null));
            }).start();
        }

        /** Réglages de l'administration (adresse DSM, compte admin, adresse WebDAV, dossier, groupe, code de partage), chiffrés par Android. */
        @JavascriptInterface
        public String synoCfgGet() {
            if (!BuildConfig.ADMIN) return "{}";
            String v = Vault.getSecret(MainActivity.this, "admin_cfg");
            return v == null ? "{}" : v;
        }

        @JavascriptInterface
        public void synoCfgSave(String json) {
            if (!BuildConfig.ADMIN) return;
            try {
                new JSONObject(json);
                Vault.putSecret(MainActivity.this, "admin_cfg", json);
            } catch (Exception ignored) {
            }
        }

        /** Une connexion administrateur est-elle encore ouverte (15 min) pour cette adresse et ce compte ? */
        @JavascriptInterface
        public boolean synoHasSession(String dsm, String admin) {
            return BuildConfig.ADMIN && SynoAdmin.hasSession(dsm, admin);
        }

        @JavascriptInterface
        public void synoLogout() {
            if (!BuildConfig.ADMIN) return;
            new Thread(() -> SynoAdmin.forget(MainActivity.this)).start();
        }

        /** Étape 5c : comptes du covoiturage (liste, mot de passe, suppression) ; résultat dans window.__synoManage(json). */
        @JavascriptInterface
        public void synoManage(final String argsJson) {
            if (!BuildConfig.ADMIN) return;
            new Thread(() -> {
                String r;
                try {
                    JSONObject a = new JSONObject(argsJson);
                    r = SynoAdmin.manage(MainActivity.this, a.optString("dsm"), a.optString("admin"), a.optString("motDePasse"), a.optString("otp"),
                            a.optString("op"), a.optString("compte"), a.optString("compteMdp"), a.optString("groupe"), a.optString("dossier"), a.optString("davAdresse"));
                    r = new JSONObject(r).put("op", a.optString("op")).toString();
                } catch (Exception e) {
                    r = "{\"ok\":false,\"erreur\":\"paramètres incorrects\"}";
                }
                final String js = "window.__synoManage && window.__synoManage(" + JSONObject.quote(r) + ")";
                web.post(() -> web.evaluateJavascript(js, null));
            }).start();
        }

        /** Étape 5b : enregistre le fichier de profil chiffré d'un membre (choix de l'emplacement par Android). */
        @JavascriptInterface
        public void profileExport(final String json, final String password, final String fileName) {
            if (!BuildConfig.ADMIN) return;
            runOnUiThread(() -> {
                pendingProfile = json;
                pendingProfilePassword = password;
                startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE, fileName), REQ_PROFILE_SAVE);
            });
        }

        /** Étape 4 : création complète d'un compte ; résultat dans window.__synoProvision(json). */
        @JavascriptInterface
        public void synoProvision(final String argsJson) {
            if (!BuildConfig.ADMIN) return;
            new Thread(() -> {
                String r;
                try {
                    JSONObject a = new JSONObject(argsJson);
                    String davAddr = a.optString("davAdresse");
                    if (davAddr.isEmpty()) { JSONObject cv = Carpool.secret(MainActivity.this); if (cv != null) davAddr = cv.optString("adresse"); }
                    r = SynoAdmin.provision(MainActivity.this, a.optString("dsm"), a.optString("admin"), a.optString("motDePasse"), a.optString("otp"),
                            a.optString("compte"), a.optString("compteMdp"), a.optString("description"), a.optString("dossier"), a.optString("groupe"), davAddr, a.optBoolean("restreindre"));
                } catch (Exception e) {
                    r = "{\"ok\":false,\"erreur\":\"paramètres incorrects\"}";
                }
                final String js = "window.__synoProvision && window.__synoProvision(" + JSONObject.quote(r) + ")";
                web.post(() -> web.evaluateJavascript(js, null));
            }).start();
        }

        /** Étape 2 : droits réels d'un compte (lecture seule) ; résultat dans window.__synoInspect(json). */
        @JavascriptInterface
        public void synoInspect(final String argsJson) {
            if (!BuildConfig.ADMIN) return;
            new Thread(() -> {
                String r;
                try {
                    JSONObject a = new JSONObject(argsJson);
                    String davAddr = a.optString("davAdresse");
                    if (davAddr.isEmpty() && a.optBoolean("davMesReglages")) { JSONObject cv = Carpool.secret(MainActivity.this); if (cv != null) davAddr = cv.optString("adresse"); }
                    r = SynoAdmin.inspect(MainActivity.this, a.optString("dsm"), a.optString("admin"), a.optString("motDePasse"), a.optString("otp"),
                            a.optString("compte"), a.optString("dossier"), davAddr, a.optString("davMotDePasse"), a.optBoolean("ecriture"),
                            a.optBoolean("corriger"), a.optString("groupe"), a.optBoolean("restreindre"));
                } catch (Exception e) {
                    r = "{\"ok\":false,\"erreur\":\"paramètres incorrects\"}";
                }
                final String js = "window.__synoInspect && window.__synoInspect(" + JSONObject.quote(r) + ")";
                web.post(() -> web.evaluateJavascript(js, null));
            }).start();
        }

        // ---- Skolengo (cours annulés)
        @JavascriptInterface
        public void skoSearch(final String text) {
            new Thread(() -> {
                final String js = "window.__skoSchools && window.__skoSchools(" + JSONObject.quote(Skolengo.searchSchools(text)) + ")";
                web.post(() -> web.evaluateJavascript(js, null));
            }).start();
        }

        @JavascriptInterface
        public void skoLogin(final String schoolJson) {
            runOnUiThread(() -> startActivityForResult(new Intent(MainActivity.this, SkolengoLoginActivity.class).putExtra("school", schoolJson), REQ_SKOLENGO));
        }

        /** État : connecté ?, établissement, enfant, dernière lecture, cours des 14 jours. */
        @JavascriptInterface
        public String skoState() {
            try {
                JSONObject st = Skolengo.state(MainActivity.this), r = new JSONObject();
                r.put("on", st != null);
                if (st != null) {
                    r.put("school", st.optJSONObject("school") == null ? "" : st.getJSONObject("school").optString("name"));
                    r.put("student", st.optJSONObject("student"));
                    r.put("students", st.optJSONArray("students"));
                }
                r.put("at", prefs.getLong("sko_at", 0)).put("err", prefs.getString("sko_err", ""))
                        .put("notif", !"false".equals(prefs.getString("sko_notif", null)));
                r.put("lessons", new org.json.JSONArray(prefs.getString("sko_lessons", "[]")));
                r.put("hw", new org.json.JSONArray(prefs.getString("sko_hw", "[]"))).put("hwErr", prefs.getString("sko_hw_err", ""));
                r.put("msgs", new org.json.JSONArray(prefs.getString("sko_msgs", "[]"))).put("msgErr", prefs.getString("sko_msg_err", ""));
                r.put("moys", new org.json.JSONArray(prefs.getString("sko_moys", "[]")));
                r.put("notes", new org.json.JSONArray(prefs.getString("sko_notes", "[]"))).put("noteErr", prefs.getString("sko_note_err", "")).put("notePeriod", prefs.getString("sko_note_period", ""));
                try { r.put("hist", new org.json.JSONArray(prefs.getString("sko_hist", "[]"))); } catch (Exception ignored) { }
                r.put("abs", new org.json.JSONArray(prefs.getString("sko_abs", "[]"))).put("absErr", prefs.getString("sko_abs_err", ""));
                try { r.put("evts", new JSONObject(prefs.getString("sko_evts", "{}"))).put("evtErr", prefs.getString("sko_evt_err", "")); } catch (Exception ignored) { }
                try { r.put("menus", new org.json.JSONArray(prefs.getString("sko_menus", "[]"))).put("menuErr", prefs.getString("sko_menu_err", "")); } catch (Exception ignored) { }
                return r.toString();
            } catch (Exception e) {
                return "{}";
            }
        }

        @JavascriptInterface
        public void skoRead(final String id) {
            new Thread(() -> {
                final String js = "window.__skoRead && window.__skoRead(" + JSONObject.quote(Skolengo.readMessage(MainActivity.this, id)) + ")";
                web.post(() -> web.evaluateJavascript(js, null));
            }).start();
        }

        /* ---------- ONE (école primaire) ---------- */
        private void oneAsync(final String cb, final java.util.concurrent.Callable<String> job) {
            new Thread(() -> {
                String r;
                try {
                    r = job.call();
                } catch (Exception e) {
                    r = String.valueOf(e.getMessage());
                }
                final String js = "window." + cb + " && window." + cb + "(" + JSONObject.quote(r) + ")";
                web.post(() -> web.evaluateJavascript(js, null));
            }).start();
        }

        @JavascriptInterface
        public String oneState() {
            return One.state(MainActivity.this);
        }

        @JavascriptInterface
        public void oneConnect(final String url, final String login, final String pwd) {
            oneAsync("__oneConnected", () -> One.connect(MainActivity.this, url, login, pwd));
        }

        @JavascriptInterface
        public void oneCheck() {
            oneAsync("__oneChecked", () -> One.check(MainActivity.this, false));
        }

        @JavascriptInterface
        public void oneLogout() {
            One.logout(MainActivity.this);
        }

        @JavascriptInterface
        public void oneNotif(boolean on) {
            One.prefs(MainActivity.this).edit().putBoolean("notif", on).apply();
        }

        @JavascriptInterface
        public void oneRead(final String id) {
            oneAsync("__skoRead", () -> One.read(MainActivity.this, id));
        }

        @JavascriptInterface
        public void oneReply(final String id, final String text) {
            new Thread(() -> {
                final String js = "window.__skoReplied && window.__skoReplied(" + JSONObject.quote(id) + "," + JSONObject.quote(One.reply(MainActivity.this, id, text)) + ")";
                web.post(() -> web.evaluateJavascript(js, null));
            }).start();
        }

        /* ---------- Site public du collège (menus) ---------- */
        @JavascriptInterface
        public String siteState() {
            return CollegeSite.state(MainActivity.this);
        }

        @JavascriptInterface
        public void siteSet(final String url) {
            CollegeSite.setUrl(MainActivity.this, url);
            oneAsync("__siteDone", () -> CollegeSite.refresh(MainActivity.this));
        }

        /** PDF du menu sur le site du collège : ouvert dans l'appli de lecture du téléphone. */
        @JavascriptInterface
        public void siteOpen(String url) {
            String b = CollegeSite.base(MainActivity.this);
            if (url == null || b.isEmpty() || !url.startsWith(b + "/")) return;
            runOnUiThread(() -> {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)));
                } catch (Exception ignored) {
                }
            });
        }

        @JavascriptInterface
        public void siteRefresh() {
            oneAsync("__siteDone", () -> CollegeSite.refresh(MainActivity.this));
        }

        @JavascriptInterface
        public void oneImage(final String url) {
            new Thread(() -> {
                final String js = "window.__oneImg && window.__oneImg(" + JSONObject.quote(url) + "," + JSONObject.quote(One.image(MainActivity.this, url)) + ")";
                web.post(() -> web.evaluateJavascript(js, null));
            }).start();
        }

        @JavascriptInterface
        public void oneSign(final String wordId, final String childId) {
            oneAsync("__oneSigned", () -> One.sign(MainActivity.this, wordId, childId));
        }

        @JavascriptInterface
        public String oneDownload(String url, String name) {
            return One.download(MainActivity.this, url, name);
        }

        @JavascriptInterface
        public void oneOpen(String uri) {
            if (uri == null) return;
            final String u = uri.startsWith("http") ? uri : One.base(MainActivity.this) + (uri.startsWith("/") ? "" : "/") + uri;
            if (!u.startsWith(One.base(MainActivity.this))) return;
            // ouverte dans l'appli, avec la session ONE (rouverte si besoin)
            new Thread(() -> {
                try {
                    One.ensureSession(MainActivity.this);
                } catch (Exception ignored) {
                }
                runOnUiThread(() -> startActivity(new Intent(MainActivity.this, OneWebActivity.class).putExtra("url", u)));
            }).start();
        }

        @JavascriptInterface
        public void skoReply(final String id, final String text) {
            new Thread(() -> {
                final String js = "window.__skoReplied && window.__skoReplied(" + JSONObject.quote(id) + "," + JSONObject.quote(Skolengo.reply(MainActivity.this, id, text)) + ")";
                web.post(() -> web.evaluateJavascript(js, null));
            }).start();
        }

        /** Pièce jointe d'un message Skolengo → Téléchargements. Renvoie "" si lancé, sinon l'erreur. */
        @JavascriptInterface
        public String skoDownload(String url, String name) {
            return Skolengo.download(MainActivity.this, url, name);
        }

        @JavascriptInterface
        public void skoCheck() {
            new Thread(() -> {
                final String js = "window.__skoChecked && window.__skoChecked(" + JSONObject.quote(Skolengo.checkNow(MainActivity.this)) + ")";
                web.post(() -> web.evaluateJavascript(js, null));
            }).start();
        }

        @JavascriptInterface
        public void skoStudent(String id) {
            try {
                JSONObject st = Skolengo.state(MainActivity.this);
                if (st == null || st.optJSONArray("students") == null) return;
                org.json.JSONArray ks = st.getJSONArray("students");
                for (int i = 0; i < ks.length(); i++) if (ks.getJSONObject(i).optString("id").equals(id)) st.put("student", ks.getJSONObject(i));
                Skolengo.save(MainActivity.this, st);
                prefs.edit().remove("sko_seen").apply();
            } catch (Exception ignored) {
            }
        }

        @JavascriptInterface
        public void skoNotif(boolean on) {
            prefs.edit().putString("sko_notif", on ? "true" : "false").apply();
        }

        @JavascriptInterface
        public void skoLogout() {
            Skolengo.forget(MainActivity.this);
        }

        /** Choisir un fichier texte sur le téléphone (ex. emploi du temps) ; résultat dans window.__textFileDone(texte). */
        @JavascriptInterface
        public void openTextFile() {
            runOnUiThread(() -> {
                try {
                    startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                            .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"text/*", "application/octet-stream"}), REQ_TEXT_OPEN);
                } catch (Exception e) {
                    web.evaluateJavascript("window.__textFileDone && window.__textFileDone(null)", null);
                }
            });
        }

        @JavascriptInterface
        public long backupAt() {
            return prefs.getLong("backup_at", 0);
        }

        @JavascriptInterface
        public void reloadApp() {
            runOnUiThread(() -> web.loadUrl("file:///android_asset/index.html#reglages"));
        }

        /** Ouvre une page du portail famille (ex. menus) dans l'appli, avec la session en cours. */
        @JavascriptInterface
        public void openPortalPage(final String url) {
            if (!PortalPageActivity.allowed(url)) return;
            runOnUiThread(() -> startActivity(new Intent(MainActivity.this, PortalPageActivity.class)
                    .putExtra("url", url).putExtra("title", "Menus de la cantine")));
        }

        /** Vacances scolaires à jour : [[du, au, nom], …] et date de la dernière mise à jour. */
        @JavascriptInterface
        public String holidays() {
            try {
                return new JSONObject().put("list", new org.json.JSONArray(Holidays.list(MainActivity.this)))
                        .put("at", prefs.getLong(Holidays.PREF_AT, 0)).toString();
            } catch (Exception e) {
                return "{}";
            }
        }

        @JavascriptInterface
        public void holidaysRefresh(final String id) {
            new Thread(() -> {
                boolean ok = Holidays.refresh(MainActivity.this);
                final String js = "window.__holidaysDone && window.__holidaysDone(" + ok + ")";
                web.post(() -> web.evaluateJavascript(js, null));
            }).start();
        }

        @JavascriptInterface
        public String planningSettings() {
            return PlanningLink.settings(MainActivity.this);
        }

        /** Photo de profil : « camera » (appareil photo) ou « gallery » (images du téléphone). */
        @JavascriptInterface
        public void pickPhoto(final String source) {
            runOnUiThread(() -> {
                try {
                    if ("camera".equals(source)) {
                        Intent i = new Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE);
                        i.putExtra("android.intent.extras.CAMERA_FACING", 1);          // caméra avant si possible
                        i.putExtra("android.intent.extras.LENS_FACING_FRONT", 1);
                        i.putExtra("android.intent.extra.USE_FRONT_CAMERA", true);
                        startActivityForResult(i, REQ_PHOTO_CAM);
                    } else {
                        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                        i.setType("image/*");
                        startActivityForResult(Intent.createChooser(i, "Choisir une photo"), REQ_PHOTO_GAL);
                    }
                } catch (Exception e) {
                    android.widget.Toast.makeText(MainActivity.this, "Impossible d'ouvrir l'appareil photo ou la galerie", android.widget.Toast.LENGTH_LONG).show();
                }
            });
        }

        /** Copie un texte dans le presse-papiers du téléphone. */
        @JavascriptInterface
        public void copyText(String text) {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("Code", text));
        }

        /** Code de partage du planning enregistré sur ce téléphone. */
        @JavascriptInterface
        public String planningShowCode() {
            try {
                String s = Vault.getSecret(MainActivity.this, "planning_link");
                return s == null ? "" : new JSONObject(s).optString("code");
            } catch (Exception e) {
                return "";
            }
        }

        @JavascriptInterface
        public void planningSave(String json) {
            PlanningLink.save(MainActivity.this, json);
        }

        @JavascriptInterface
        public void planningFetch(final String id) {
            if (!BuildConfig.PLANNING) return;
            new Thread(() -> {
                String res = PlanningLink.fetch(MainActivity.this);
                final String js = "window.__planningDone(" + JSONObject.quote(id) + "," + JSONObject.quote(res) + ")";
                web.post(() -> web.evaluateJavascript(js, null));
            }).start();
        }

        /** Identifiant du portail retenu (jamais le mot de passe). */
        @JavascriptInterface
        public String savedLoginName() {
            String[] l = Vault.load(MainActivity.this);
            return l == null ? "" : l[0];
        }

        /** Enregistre l'identifiant et le mot de passe du portail (mot de passe vide = garder l'ancien). */
        @JavascriptInterface
        public boolean saveLogin(String login, String password) {
            String[] old = Vault.load(MainActivity.this);
            String p = (password == null || password.isEmpty()) && old != null ? old[1] : password;
            if (login == null || login.trim().isEmpty() || p == null || p.isEmpty()) return false;
            boolean ok = Vault.save(MainActivity.this, login.trim(), p);
            if (ok) CantineWatch.schedule(MainActivity.this);
            return ok;
        }

        /** La page signale les créneaux de cantine lus : renvoie les réponses (acceptée / refusée) détectées. */
        @JavascriptInterface
        public String cantineObserve(String json) {
            java.util.List<JSONObject> evs = new java.util.ArrayList<>();
            try {
                org.json.JSONArray a = new org.json.JSONArray(json);
                for (int i = 0; i < a.length(); i++) evs.add(a.getJSONObject(i));
            } catch (Exception ignored) {
            }
            return new org.json.JSONArray(CantineWatch.observe(MainActivity.this, evs)).toString();
        }

        /** Réponses trouvées en arrière-plan pendant que l'appli était fermée. */
        @JavascriptInterface
        public String cantineNews() {
            return CantineWatch.takeNews(MainActivity.this);
        }

        @JavascriptInterface
        public boolean hasSavedLogin() {
            return Vault.has(MainActivity.this);
        }

        @JavascriptInterface
        public void forgetLogin() {
            Vault.clear(MainActivity.this);
        }

        @JavascriptInterface
        public int appVersion() {
            return Updater.currentVersion(MainActivity.this);
        }

        @JavascriptInterface
        public String appVersionName() {
            return Updater.versionName(MainActivity.this);
        }

        @JavascriptInterface
        public void showWhatsNew() {
            runOnUiThread(() -> Updater.showNotes(MainActivity.this));
        }

        @JavascriptInterface
        public void olderVersions() {
            new Thread(() -> {
                final String js = "window.__olderVersions && window.__olderVersions(" + JSONObject.quote(Updater.olderVersions(MainActivity.this)) + ")";
                web.post(() -> web.evaluateJavascript(js, null));
            }).start();
        }

        /** "" = téléchargement lancé ; "PERM" = autorisation de stockage demandée (Android 6 à 9), à réessayer. */
        @JavascriptInterface
        public String downloadOld(String url, String v) {
            if (android.os.Build.VERSION.SDK_INT < 29 && checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                runOnUiThread(() -> requestPermissions(new String[]{android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, 71));
                return "PERM";
            }
            return Updater.downloadOld(MainActivity.this, url, v);
        }

        /** Ouvre la désinstallation de l'appli (nécessaire avant d'installer une version plus ancienne). */
        @JavascriptInterface
        public void uninstallSelf() {
            runOnUiThread(() -> {
                try {
                    startActivity(new Intent(Intent.ACTION_DELETE, android.net.Uri.parse("package:" + getPackageName())));
                } catch (Exception e) {
                    startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:" + getPackageName())));
                }
            });
        }

        @JavascriptInterface
        public void checkUpdate() {
            runOnUiThread(() -> Updater.check(MainActivity.this, false));
        }

        /** Met à jour le widget d'écran d'accueil. */
        @JavascriptInterface
        public void updateWidget() {
            CalendarWidget.refreshAll(getApplicationContext());
        }

        /** Ouvre l'écran de connexion au portail famille (cantine). */
        @JavascriptInterface
        public void portalLogin() {
            runOnUiThread(() -> startActivityForResult(new Intent(MainActivity.this, LoginActivity.class), REQ_LOGIN));
        }

        /** Requête vers le portail famille avec les cookies de connexion de l'appli. */
        @JavascriptInterface
        public void portal(final String id, final String method, final String path, final String body,
                           final String contentType, final String csrf) {
            new Thread(() -> {
                String[] r = Portal.request(method, path, body, contentType, csrf);
                final String js = "window.__portalDone(" + JSONObject.quote(id) + "," + r[0] + ","
                        + JSONObject.quote(r[1]) + "," + JSONObject.quote(r[2]) + ")";
                web.post(() -> web.evaluateJavascript(js, null));
            }).start();
        }

        @JavascriptInterface
        public void request(final String id, final String method, final String url, final String body) {
            new Thread(() -> {
                int status = 0;
                String text = "";
                // Sécurité : uniquement l'API du service TAC
                if (url != null && url.startsWith(API_PREFIX)) {
                    HttpURLConnection c = null;
                    try {
                        c = (HttpURLConnection) new URL(url).openConnection();
                        c.setConnectTimeout(15000);
                        c.setReadTimeout(30000);
                        c.setRequestMethod(method);
                        c.setRequestProperty("Accept", "application/json");
                        if (body != null && !body.isEmpty()) {
                            c.setDoOutput(true);
                            c.setRequestProperty("Content-Type", "application/json");
                            try (OutputStream os = c.getOutputStream()) {
                                os.write(body.getBytes(StandardCharsets.UTF_8));
                            }
                        }
                        status = c.getResponseCode();
                        InputStream is = status >= 400 ? c.getErrorStream() : c.getInputStream();
                        text = readAll(is);
                    } catch (Exception e) {
                        status = 0;
                        text = "";
                    } finally {
                        if (c != null) c.disconnect();
                    }
                }
                final String js = "window.__httpDone(" + JSONObject.quote(id) + "," + status + "," + JSONObject.quote(text) + ")";
                web.post(() -> web.evaluateJavascript(js, null));
            }).start();
        }
    }

    private void answer(String fn, String id, String res) {
        final String js = "window." + fn + "(" + JSONObject.quote(id) + "," + JSONObject.quote(res) + ")";
        web.post(() -> web.evaluateJavascript(js, null));
    }

    private static String readAll(InputStream is) throws java.io.IOException {
        if (is == null) return "";
        try (InputStream in = is) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
