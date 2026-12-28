package com.fanmade.tkfmdefense;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;

public class MainActivity extends Activity {
    /** 업데이트 서버 (게임 파일은 GitHub inittt/tkfm-defense 의 update/ 를 이 서버가 전달) */
    static final String UPDATE_SERVER = "https://port-0-tenkafuma-assistant-server-1272llx2xidhk.sel5.cloudtype.app/tkfm/update";

    private WebView web;
    private Updater updater;
    private SharedPreferences prefs;
    /** 지금 화면에 열린 내용의 build */
    private volatile long loadedBuild = -1;
    /** 게임 화면에 알려 줄 업데이트 안내 (페이지가 열릴 때마다 다시 전달) */
    private volatile String apkNotice, contentNotice;
    private volatile long contentNoticeBuild = -1;
    /** 지금 열린 게임 코드(index.html)의 sha256과 그 build (서명용, 열 때마다 다시 계산) */
    private volatile String indexHash;
    private volatile long indexHashBuild = -2;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window w = getWindow();
        w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= 28) {
            w.getAttributes().layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        web = new WebView(this);
        web.setBackgroundColor(Color.rgb(11, 11, 20));
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(true);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        prefs = getSharedPreferences("tkfm_save", MODE_PRIVATE);
        updater = new Updater(new File(getFilesDir(), "game"), new Updater.Assets() {
            @Override
            public java.io.InputStream open(String path) throws java.io.IOException { return getAssets().open(path); }
        }, UPDATE_SERVER);
        web.addJavascriptInterface(new Bridge(), "TkfmApp");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) { deliverNotices(); }
        });
        web.setVerticalScrollBarEnabled(false);
        web.setHorizontalScrollBarEnabled(false);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        setContentView(web);
        hideBars();
        openGame(); // 받아 둔 새 내용이 있으면 그것, 없으면 apk 안의 기본 내용
        checkUpdateInBackground();
    }

    private void openGame() {
        loadedBuild = updater.activeBuild();
        indexHash = null;
        web.loadUrl(updater.entryUrl());
    }

    private volatile long lastCheck = 0;
    private volatile boolean checking = false;

    /** 서버에서 새 앱·새 내용 확인 (실패해도 게임은 그대로). 게임이 부를 때는 30초에 한 번까지 */
    private void checkUpdateInBackground() {
        if (checking) return;
        checking = true; lastCheck = System.currentTimeMillis();
        new Thread(new Runnable() { @Override public void run() {
            int code = 0;
            try { code = getPackageManager().getPackageInfo(getPackageName(), 0).versionCode; } catch (Exception ignored) {}
            Updater.Result r = updater.check(code);
            try {
                if (r.apk != null) {
                    JSONObject n = new JSONObject();
                    n.put("type", "apk");
                    n.put("version", r.apk.optString("name", ""));
                    n.put("url", r.apk.optString("url", ""));
                    if (r.apk.has("urlCn")) n.put("urlCn", r.apk.optString("urlCn"));
                    apkNotice = n.toString();
                }
                if (r.contentVersion != null) {
                    JSONObject n = new JSONObject();
                    n.put("type", "content");
                    n.put("version", r.contentVersion);
                    contentNotice = n.toString();
                    contentNoticeBuild = r.contentBuild;
                }
            } catch (Exception ignored) {}
            checking = false;
            runOnUiThread(new Runnable() { @Override public void run() { deliverNotices(); } });
        } }, "tkfm-update").start();
    }

    private void deliverNotices() {
        if (web == null) return;
        // 이미 새 내용으로 열려 있으면 "적용하기" 안내는 필요 없음
        if (contentNotice != null && loadedBuild >= contentNoticeBuild) contentNotice = null;
        for (String n : new String[]{contentNotice, apkNotice}) {
            if (n != null) web.evaluateJavascript("window.__tkfmNative && window.__tkfmNative(" + JSONObject.quote(n) + ")", null);
        }
    }

    /** 게임(자바스크립트)에서 부르는 기능: 저장 데이터 보관, 새 내용으로 다시 열기, 링크 열기 */
    private class Bridge {
        @JavascriptInterface
        public String load(String key) { return prefs.getString(key, null); }

        @JavascriptInterface
        public void save(String key, String value) { prefs.edit().putString(key, value).apply(); }

        /**
         * 계정 서버 요청 서명. 서버는 이 앱 버전의 키로 같은 계산을 해 보고, 게임 코드 해시가 배포된 것과 같은지도 확인한다.
         * 반환: X-Tkfm-App 헤더 값 "a=앱버전;b=build;t=시각;s=서명"
         */
        @JavascriptInterface
        public String sign(String method, String path, String body, String ts) {
            try {
                int code = getPackageManager().getPackageInfo(getPackageName(), 0).versionCode;
                long build = loadedBuild;
                String ih = indexHash;
                if (ih == null || indexHashBuild != build) {
                    byte[] b = updater.activeIndexBytes();
                    if (b == null) return "";
                    ih = Updater.sha256(b); indexHash = ih; indexHashBuild = build;
                }
                long t = Long.parseLong(ts);
                byte[] mac = AppSign.mac(AppKey.get(), code, build, t, method, path,
                        Updater.sha256((body == null ? "" : body).getBytes(StandardCharsets.UTF_8)), ih);
                String sig = android.util.Base64.encodeToString(mac,
                        android.util.Base64.URL_SAFE | android.util.Base64.NO_PADDING | android.util.Base64.NO_WRAP);
                return "a=" + code + ";b=" + build + ";t=" + t + ";s=" + sig;
            } catch (Exception e) {
                return "";
            }
        }

        /** 게임이 서버 응답에서 새 버전을 봤을 때: 업데이트를 다시 확인 (새 내용은 받아 두고 안내) */
        @JavascriptInterface
        public void checkUpdate() {
            if (System.currentTimeMillis() - lastCheck < 30_000) return;
            runOnUiThread(new Runnable() { @Override public void run() { checkUpdateInBackground(); } });
        }

        @JavascriptInterface
        public int appCode() {
            try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionCode; } catch (Exception e) { return 0; }
        }

        @JavascriptInterface
        public void restart() {
            runOnUiThread(new Runnable() { @Override public void run() { if (web != null) { contentNotice = null; openGame(); } } });
        }

        @JavascriptInterface
        public void openUrl(String url) {
            if (url == null || !url.startsWith("https://")) return; // 안전한 주소만
            runOnUiThread(new Runnable() { @Override public void run() {
                try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Exception ignored) {}
            } });
        }
    }

    @SuppressWarnings("deprecation")
    private void hideBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideBars();
    }

    @Override
    protected void onPause() { super.onPause(); if (web != null) { web.onPause(); web.pauseTimers(); } }

    @Override
    protected void onResume() { super.onResume(); if (web != null) { web.onResume(); web.resumeTimers(); } }

    @Override
    protected void onDestroy() { if (web != null) { web.destroy(); web = null; } super.onDestroy(); }
}
