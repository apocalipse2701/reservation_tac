package fr.tac.sad;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.CookieManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

/** Page de l'ENT ONE affichée dans l'appli, avec la session déjà ouverte (pas de nouvelle connexion). */
public class OneWebActivity extends Activity {
    private WebView web;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        final String base = One.base(this);
        String url = getIntent().getStringExtra("url");
        if (url == null || !url.startsWith(base)) url = base + "/";
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        try {
            JSONObject jar = new JSONObject(One.prefs(this).getString("cookies", "{}"));
            java.util.Iterator<String> it = jar.keys();
            while (it.hasNext()) {
                String k = it.next();
                cm.setCookie(base, k + "=" + jar.optString(k) + "; path=/; secure");
            }
            cm.flush();
        } catch (Exception ignored) {
        }
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return outside(r.getUrl().toString());
            }

            @SuppressWarnings("deprecation")
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, String u) {
                return outside(u);
            }

            private boolean outside(String u) {
                if (u.startsWith(base)) return false;
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(u)));
                } catch (Exception ignored) {
                }
                return true;
            }
        });
        // barre du haut : retour à l'appli
        android.widget.LinearLayout root = new android.widget.LinearLayout(this);
        root.setOrientation(android.widget.LinearLayout.VERTICAL);
        android.widget.Button back = new android.widget.Button(this);
        back.setText("‹ Retour à l'appli");
        back.setAllCaps(false);
        back.setOnClickListener(v -> finish());
        root.addView(back, new android.widget.LinearLayout.LayoutParams(-1, -2));
        root.addView(web, new android.widget.LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(root);
        web.loadUrl(url);
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        if (web != null) web.destroy();
        super.onDestroy();
    }
}
