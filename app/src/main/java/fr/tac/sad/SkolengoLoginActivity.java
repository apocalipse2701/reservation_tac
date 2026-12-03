package fr.tac.sad;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

/** Connexion à Skolengo par la page de l'établissement (le mot de passe est saisi sur leur site, jamais lu par l'appli). */
public class SkolengoLoginActivity extends Activity {
    static volatile String RESULT;
    private WebView web;
    private boolean done = false;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        final String school = getIntent().getStringExtra("school");
        RESULT = null;
        int pad = (int) (12 * getResources().getDisplayMetrics().density);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(pad, pad, pad, pad);
        bar.setBackgroundColor(Color.parseColor("#0A6E4F"));
        Button back = new Button(this);
        back.setText("‹ Retour");
        back.setOnClickListener(v -> finish());
        bar.addView(back);
        final TextView t = new TextView(this);
        t.setText("Connexion à Skolengo");
        t.setTextColor(Color.WHITE);
        t.setTextSize(18);
        t.setPadding(pad, 0, 0, 0);
        bar.addView(t);
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        CookieManager.getInstance().setAcceptCookie(true);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                return handle(req.getUrl(), school, t);
            }

            @Override
            @SuppressWarnings("deprecation")
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return handle(Uri.parse(url), school, t);
            }
        });
        root.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(web, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
        new Thread(() -> {
            try {
                JSONObject sc = new JSONObject(school);
                final String url = Skolengo.authUrl(Skolengo.discovery(sc.optString("wellKnown")));
                runOnUiThread(() -> web.loadUrl(url));
            } catch (Exception e) {
                RESULT = "{\"ok\":false,\"erreur\":\"page de connexion de l'établissement introuvable\"}";
                runOnUiThread(this::finish);
            }
        }).start();
    }

    private boolean handle(Uri u, final String school, TextView t) {
        if (u == null || !"skoapp-prod".equalsIgnoreCase(u.getScheme())) return false;
        if (done) return true;
        done = true;
        final String code = u.getQueryParameter("code");
        if (code == null) {
            RESULT = "{\"ok\":false,\"erreur\":\"connexion annulée\"}";
            finish();
            return true;
        }
        t.setText("Connexion… un instant");
        new Thread(() -> {
            RESULT = Skolengo.finishLogin(getApplicationContext(), school, code);
            runOnUiThread(this::finish);
        }).start();
        return true;
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }
}
