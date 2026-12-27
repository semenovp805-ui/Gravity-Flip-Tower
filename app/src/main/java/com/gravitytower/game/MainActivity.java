package com.gravitytower.game;

import android.app.Activity;
import android.content.Context;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

public class MainActivity extends Activity {
    private WebView web;
    private NetCore net;
    private WifiManager.MulticastLock multicast;

    /** Вибрация из JS: window.Android.vibrate(ms) */
    public class Bridge {
        @JavascriptInterface
        public void vibrate(int ms) {
            Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
            if (v == null) return;
            if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
            else v.vibrate(ms);
        }

        /* Мультиплеер: window.Android.netHost() и т.д. Ответы приходят в window.__gftNet(json). */
        @JavascriptInterface public void netHost() { multicastLock(true); net.host(); }
        @JavascriptInterface public void netInfo(String name, int count, boolean busy) { net.info(name, count, busy); }
        @JavascriptInterface public void netFind() { net.find(); }
        @JavascriptInterface public void netStopFind() { net.stopFind(); }
        @JavascriptInterface public void netJoin(String ip, int port) { net.join(ip, port); }
        @JavascriptInterface public void netSend(int id, String text) { net.send(id, text); }
        @JavascriptInterface public void netClose() { net.close(); multicastLock(false); }
    }

    /** Некоторые телефоны не принимают широковещательные пакеты без этой блокировки. */
    private synchronized void multicastLock(boolean on) {
        try {
            if (on) {
                if (multicast == null) {
                    WifiManager w = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                    if (w == null) return;
                    multicast = w.createMulticastLock("gft");
                    multicast.setReferenceCounted(false);
                }
                multicast.acquire();
            } else if (multicast != null && multicast.isHeld()) multicast.release();
        } catch (RuntimeException e) { /* без поиска всё равно можно войти по IP */ }
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        web = new WebView(this);
        web.setBackgroundColor(0xFF000000);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowContentAccess(false);
        s.setAllowFileAccess(false);                 // assets всё равно доступны
        s.setAllowFileAccessFromFileURLs(false);
        s.setAllowUniversalAccessFromFileURLs(false);
        s.setUserAgentString(s.getUserAgentString() + " GravityFlipApp");
        // если системный WebView упал (нехватка памяти) — перезапускаем экран, а не вылетаем
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
                recreate();
                return true;
            }
        });
        net = new NetCore(json -> {
            final WebView w = web;
            if (w != null) w.post(() -> { if (web != null) w.evaluateJavascript("window.__gftNet&&window.__gftNet(" + JSONObject.quote(json) + ")", null); });
        });
        web.addJavascriptInterface(new Bridge(), "Android");
        setContentView(web);
        web.loadUrl("file:///android_asset/index.html");
        hideBars();
    }

    private void hideBars() {
        getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }
    @Override public void onWindowFocusChanged(boolean f) { super.onWindowFocusChanged(f); if (f) hideBars(); }
    @Override protected void onPause() { super.onPause(); web.onPause(); }
    @Override protected void onResume() { super.onResume(); web.onResume(); }
    /** «Назад»: сначала спрашиваем игру (пауза / выход из экрана), в главном меню — сворачиваем. */
    @Override public void onBackPressed() {
        web.evaluateJavascript("window.__gftBack ? window.__gftBack() : false", value -> {
            if (!"true".equals(value)) moveTaskToBack(true);
        });
    }

    @Override protected void onDestroy() {
        if (net != null) net.close();
        multicastLock(false);
        if (web != null) { WebView w = web; web = null; w.removeJavascriptInterface("Android"); w.destroy(); }
        super.onDestroy();
    }
}
