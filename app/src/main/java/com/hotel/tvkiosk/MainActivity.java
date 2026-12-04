package com.hotel.tvkiosk;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.HttpAuthHandler;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.SslErrorHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.media.tv.TvContract;
import android.webkit.JavascriptInterface;
import org.json.JSONArray;
import org.json.JSONObject;

public class MainActivity extends Activity {
    private static final long WATCHDOG_MS = 15000;
    private static final long LONG_PAUSE_MS = 5 * 60 * 1000;
    private static boolean crashHandlerSet = false;

    Cfg cfg;
    volatile boolean failed = false;
    volatile String lastError = "";
    private volatile String currentHost = "";

    private boolean errorThisLoad = false;
    private WebView web;
    private FrameLayout root;
    private View customView;
    private WebChromeClient.CustomViewCallback customCb;
    private WebChromeClient chrome;
    private int backCount = 0, tick = 0;
    private long lastBack = 0, pausedAt = 0;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable watchdog = new Runnable() {
        @Override public void run() {
            if (failed && isOnline()) loadTarget();
            handler.postDelayed(this, WATCHDOG_MS);
        }
    };

    private final Runnable minuteTick = new Runnable() {
        @Override public void run() {
            tick++;
            int m = cfg.reloadMin();
            if (m > 0 && tick >= m) loadTarget();
            handler.postDelayed(this, 60000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        cfg = new Cfg(this);
        handleProvision(getIntent());
        installCrashHandler();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        root.addView(web, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        applyUserAgent();
        try {
            android.webkit.CookieManager cm = android.webkit.CookieManager.getInstance();
            cm.setAcceptCookie(true);
            cm.setAcceptThirdPartyCookies(web, true);
        } catch (Exception ignored) { }

        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageStarted(WebView v, String url, Bitmap f) {
                if (url != null && !url.startsWith("data:")) {
                    errorThisLoad = false;
                    try { currentHost = Uri.parse(url).getHost(); } catch (Exception ignored) { }
                }
            }
            @Override public void onPageFinished(WebView v, String url) {
                if (!errorThisLoad && url != null && !url.startsWith("data:")) {
                    failed = false;
                    lastError = "";
                }
            }
            // Layar "Menghubungkan kembali" hanya untuk kegagalan halaman utama.
            // Gagal memuat gambar/iklan/skrip pihak ketiga tidak boleh menutupi halaman yang jalan.
            @Override
            public void onReceivedError(WebView v, android.webkit.WebResourceRequest r, android.webkit.WebResourceError e) {
                if (r == null || !r.isForMainFrame()) return;
                pageError(e == null ? 0 : e.getErrorCode(), e == null ? "" : String.valueOf(e.getDescription()));
            }

            @Override @SuppressWarnings("deprecation")
            public void onReceivedError(WebView v, int code, String desc, String url) {
                if (Build.VERSION.SDK_INT >= 23) return;
                String cur = v.getUrl();
                if (url == null || (cur != null && !url.equals(cur) && !url.equals(v.getOriginalUrl()))) return;
                pageError(code, desc);
            }

            @Override @SuppressWarnings("deprecation")
            public boolean shouldOverrideUrlLoading(WebView v, String url) {
                if (handleExternal(url)) return true;
                boolean ok = allowed(url);
                if (ok) setUaForUrl(url);
                return !ok;
            }
            @Override public void onReceivedHttpAuthRequest(WebView v, HttpAuthHandler h, String host, String realm) {
                String u = cfg.s("auth_user", "");
                if (u.isEmpty()) h.cancel(); else h.proceed(u, cfg.s("auth_pass", ""));
            }
            @Override public void onReceivedSslError(WebView v, SslErrorHandler h, SslError e) {
                if (cfg.ignoreSsl()) { h.proceed(); }
                else { h.cancel(); lastError = "SSL error"; showOffline(); }
            }
            @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
                lastError = "renderer crash";
                handler.post(() -> recreate());
                return true;
            }
        });

        chrome = new WebChromeClient() {
            @Override public void onShowCustomView(View view, CustomViewCallback cb) {
                if (customView != null) { cb.onCustomViewHidden(); return; }
                customView = view;
                customCb = cb;
                root.addView(view, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                web.setVisibility(View.INVISIBLE);
            }
            @Override public void onHideCustomView() {
                if (customView == null) return;
                root.removeView(customView);
                customView = null;
                web.setVisibility(View.VISIBLE);
                if (customCb != null) customCb.onCustomViewHidden();
            }

            // Hanya izinkan DRM (Widevine) untuk video berlangganan; kamera/mikrofon tetap ditolak.
            @Override public void onPermissionRequest(PermissionRequest r) {
                String[] res = r.getResources();
                boolean drmOnly = res != null && res.length > 0;
                if (res != null) for (String x : res) if (!PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID.equals(x)) drmOnly = false;
                if (drmOnly) r.grant(res); else r.deny();
            }
        };
        web.setWebChromeClient(chrome);
        web.addJavascriptInterface(new Bridge(), "Kiosk");

        enterLockIfOwner();
        loadTarget();
        handler.postDelayed(watchdog, WATCHDOG_MS);
        handler.postDelayed(minuteTick, 60000);
        new Agent(this).start();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent.getBooleanExtra("from_guard", false)) {
            if (!atDashboard()) loadTarget();
            return;
        }
        handleProvision(intent);
        applyUserAgent();
        loadTarget();
    }

    private void handleProvision(Intent i) {
        if (i == null || i.getExtras() == null) return;
        String[] keys = {"url", "pin", "name", "reload_min", "whitelist", "auth_user",
                "auth_pass", "server", "server_key", "ua", "livetv", "rules", "blocked", "tv_pin", "allow_pkgs", "allow_keys", "back_mode"};
        boolean any = i.hasExtra("ignore_ssl") || i.hasExtra("guard") || i.hasExtra("block_all");
        for (String k : keys) if (i.hasExtra(k)) any = true;
        if (!any) return;
        boolean ok = !cfg.p.contains("pin")
                || (i.hasExtra("auth") && cfg.pin().equals(i.getStringExtra("auth")));
        if (!ok) return;
        for (String k : keys) {
            if (i.hasExtra(k)) {
                String v = i.getStringExtra(k);
                if (v != null) cfg.put(k, v);
            }
        }
        if (i.hasExtra("ignore_ssl")) cfg.putBool("ignore_ssl", i.getBooleanExtra("ignore_ssl", false));
        if (i.hasExtra("guard")) cfg.putBool("guard", i.getBooleanExtra("guard", true));
        if (i.hasExtra("block_all")) cfg.putBool("block_all", i.getBooleanExtra("block_all", true));
        if (!cfg.p.contains("pin")) cfg.put("pin", "979797");
    }

    void loadTarget() {
        tick = 0;
        applyUserAgent();
        web.loadUrl(cfg.url());
    }

    private void pageError(int code, String desc) {
        if (code == WebViewClient.ERROR_UNSUPPORTED_SCHEME) return;
        lastError = code + " " + desc;
        showOffline();
    }

    private void showOffline() {
        errorThisLoad = true;
        failed = true;
        web.loadDataWithBaseURL(null,
                "<html><body style='background:#000;color:#fff;font-family:sans-serif;"
                + "display:flex;align-items:center;justify-content:center;height:100vh;margin:0'>"
                + "<h1>Menghubungkan kembali...</h1></body></html>",
                "text/html", "utf-8", null);
    }

    // Situs di luar dashboard dibuka dengan UA mirip Chrome (tanpa tanda "wv" WebView),
    // karena sebagian situs streaming menolak / menurunkan fitur untuk WebView.
    private void setUaForUrl(String url) {
        try {
            if (!cfg.ua().trim().isEmpty()) return;
            String own = Uri.parse(cfg.url()).getHost();
            String h = Uri.parse(url).getHost();
            if (own != null && own.equalsIgnoreCase(h)) { applyUserAgent(); return; }
            String d = WebSettings.getDefaultUserAgent(this);
            web.getSettings().setUserAgentString(d.replace("; wv)", ")").replace(" Version/4.0", ""));
        } catch (Exception ignored) { }
    }

    private void applyUserAgent() {
        String ua = cfg.ua().trim();
        web.getSettings().setUserAgentString(ua.isEmpty() ? null : ua);
    }

    private boolean allowed(String url) {
        try {
            Uri u = Uri.parse(url);
            String sch = u.getScheme();
            if (sch == null || !(sch.equals("http") || sch.equals("https"))) return false;
            String wl = cfg.whitelist().trim();
            if (wl.isEmpty()) return true;
            String host = u.getHost();
            if (host == null) return false;
            host = host.toLowerCase();
            String own = Uri.parse(cfg.url()).getHost();
            if (own != null && host.equals(own.toLowerCase())) return true;
            for (String d : wl.split(",")) {
                d = d.trim().toLowerCase();
                if (d.isEmpty()) continue;
                if (host.equals(d) || host.endsWith("." + d)) return true;
            }
        } catch (Exception ignored) { }
        return false;
    }

    private boolean isOnline() {
        ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        NetworkInfo ni = cm == null ? null : cm.getActiveNetworkInfo();
        return ni != null && ni.isConnected();
    }

    void applyRemote(String url, String reload, String reboot) {
        boolean changed = false;
        if (!url.isEmpty() && !url.equals(cfg.url())) { cfg.put("url", url); changed = true; }

        String oldR = cfg.s("rt", null);
        cfg.put("rt", reload);
        if (oldR != null && !oldR.equals(reload)) { web.clearCache(true); changed = true; }

        String oldB = cfg.s("bt", null);
        cfg.put("bt", reboot);
        if (oldB != null && !oldB.equals(reboot) && isOwnerSafe() && Build.VERSION.SDK_INT >= 24) {
            try { dpm().reboot(admin()); } catch (Exception ignored) { }
        }
        if (changed) loadTarget();
    }

    private DevicePolicyManager dpm() {
        return (DevicePolicyManager) getSystemService(Context.DEVICE_POLICY_SERVICE);
    }
    private ComponentName admin() { return new ComponentName(this, AdminReceiver.class); }

    boolean isOwnerSafe() {
        try { return dpm().isDeviceOwnerApp(getPackageName()); } catch (Exception e) { return false; }
    }

    private void enterLockIfOwner() {
        if (!isOwnerSafe()) return;
        applyOwnerPolicies();
        try {
            dpm().setLockTaskPackages(admin(), lockPackages());
            if (Build.VERSION.SDK_INT >= 28) dpm().setLockTaskFeatures(admin(), 0);
            startLockTask();
        } catch (Exception ignored) { }
    }

    private void installCrashHandler() {
        if (crashHandlerSet) return;
        crashHandlerSet = true;
        final Context app = getApplicationContext();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try {
                Intent i = new Intent(app, MainActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                PendingIntent pi = PendingIntent.getActivity(app, 0, i,
                        PendingIntent.FLAG_ONE_SHOT | PendingIntent.FLAG_IMMUTABLE);
                ((AlarmManager) app.getSystemService(Context.ALARM_SERVICE))
                        .set(AlarmManager.RTC, System.currentTimeMillis() + 2000, pi);
            } catch (Throwable ignored) { }
            android.os.Process.killProcess(android.os.Process.myPid());
            System.exit(10);
        });
    }

    private boolean trusted() {
        try {
            String own = Uri.parse(cfg.url()).getHost();
            return own != null && own.equalsIgnoreCase(currentHost);
        } catch (Exception e) { return false; }
    }

    private void toast(final String m) {
        handler.post(() -> Toast.makeText(this, m, Toast.LENGTH_LONG).show());
    }

    private void markSession(Intent i) {
        try {
            String pkg = null;
            if (i.getComponent() != null) pkg = i.getComponent().getPackageName();
            else if (i.getPackage() != null) pkg = i.getPackage();
            else {
                ResolveInfo r = getPackageManager().resolveActivity(i, 0);
                if (r != null && r.activityInfo != null) pkg = r.activityInfo.packageName;
            }
            if (pkg != null) {
                KeyBlockerService.session = pkg;
                KeyBlockerService.sawSession = false;
            }
        } catch (Exception ignored) { }
    }

    private void startLater(final Intent i) {
        markSession(i);
        handler.post(() -> {
            try { startActivity(i); } catch (Exception e) { lastError = "launch: " + e.getMessage(); toast("Gagal membuka: " + e.getMessage()); }
        });
    }

    boolean launchSpec(String spec) {
        try {
            if (spec == null || spec.trim().isEmpty()) return false;
            spec = spec.trim();
            Intent i;
            if (spec.contains("/")) {
                String pkg = spec.substring(0, spec.indexOf('/'));
                String cls = spec.substring(spec.indexOf('/') + 1);
                if (cls.startsWith(".")) cls = pkg + cls;
                i = new Intent(Intent.ACTION_MAIN);
                i.setComponent(new ComponentName(pkg, cls));
            } else {
                PackageManager pm = getPackageManager();
                i = pm.getLeanbackLaunchIntentForPackage(spec);
                if (i == null) i = pm.getLaunchIntentForPackage(spec);
                if (i == null) return false;
            }
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startLater(i);
            return true;
        } catch (Exception e) { lastError = "launch: " + e.getMessage(); return false; }
    }

    private String liveRoute = "";

    boolean openLiveTV() {
        String custom = cfg.livetv().trim();
        if (!custom.isEmpty() && launchSpec(custom)) { liveRoute = custom; return true; }

        String[] known = {"com.google.android.tv", "com.android.tv", "com.mediatek.wwtv.tvcenter",
                "com.droidlogic.tvsource", "com.sony.dtv.tvx"};
        for (String k : known) if (launchSpec(k)) { liveRoute = k; return true; }

        for (java.util.Map.Entry<String, String> e : appMap().entrySet()) {
            String l = e.getValue().trim().toLowerCase();
            if (l.equals("tv") || l.equals("live tv") || l.equals("livetv") || l.equals("live channels")
                    || l.equals("tv tuner") || l.equals("tuner") || l.equals("antenna tv") || l.equals("televisi")) {
                if (launchSpec(e.getKey())) { liveRoute = e.getKey(); return true; }
            }
        }

        try {
            Intent i = new Intent(Intent.ACTION_VIEW, TvContract.Channels.CONTENT_URI);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (i.resolveActivity(getPackageManager()) != null) { liveRoute = "sistem TV"; startLater(i); return true; }
        } catch (Exception ignored) { }
        return false;
    }

    private java.util.LinkedHashMap<String, String> appMap() {
        PackageManager pm = getPackageManager();
        java.util.LinkedHashMap<String, String> m = new java.util.LinkedHashMap<>();
        String[] cats = {Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER};
        for (String cat : cats) {
            for (ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(cat), 0)) {
                String spec = r.activityInfo.packageName + "/" + r.activityInfo.name;
                if (!m.containsKey(spec)) m.put(spec, String.valueOf(r.loadLabel(pm)));
            }
        }
        return m;
    }

    private String[] lockPackages() {
        java.util.LinkedHashSet<String> s = new java.util.LinkedHashSet<>();
        s.add(getPackageName());

        String[] deny = {"com.android.vending", "com.android.settings", "com.android.tv.settings",
                "com.google.android.katniss", "com.google.android.googlequicksearchbox"};
        for (String spec : appMap().keySet()) {
            String pk = spec.substring(0, spec.indexOf('/'));
            boolean denied = false;
            for (String x : deny) if (pk.equals(x)) denied = true;
            if (!denied) s.add(pk);
        }
        return s.toArray(new String[0]);
    }

    private boolean handleExternal(String url) {
        try {
            if (url == null || !trusted()) return false;
            Uri u = Uri.parse(url);
            String sch = u.getScheme();
            if (sch == null) return false;
            PackageManager pm = getPackageManager();

            if (sch.equals("kiosk")) {
                if ("livetv".equals(u.getHost())) {
                    if (openLiveTV()) toast("Live TV: " + liveRoute);
                    else toast("Live TV tidak ditemukan. Isi kolom Live TV di Pengaturan.");
                }
                else if ("app".equals(u.getHost())) {
                    String p = u.getPath();
                    String spec = p == null ? "" : p.replaceFirst("^/", "");
                    if (!launchSpec(spec)) toast("App tidak ditemukan: " + spec);
                }
                return true;
            }

            if (sch.equals("http") || sch.equals("https")) {
                String host = u.getHost();
                if (host == null) return false;
                host = host.toLowerCase();
                for (String r : cfg.rules().split(",")) {
                    int eq = r.indexOf('=');
                    if (eq < 1) continue;
                    String d = r.substring(0, eq).trim().toLowerCase();
                    String spec = r.substring(eq + 1).trim();
                    if (d.isEmpty() || spec.isEmpty()) continue;
                    if (host.equals(d) || host.endsWith("." + d)) {
                        if (!spec.contains("/")) {
                            Intent v = new Intent(Intent.ACTION_VIEW, u);
                            v.setPackage(spec);
                            v.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                            if (v.resolveActivity(pm) != null) { startLater(v); return true; }
                        }
                        if (launchSpec(spec)) return true;
                    }
                }
                return false;
            }

            if (sch.equals("about") || sch.equals("data") || sch.equals("javascript")) return false;

            Intent i;
            if (sch.equals("intent")) {
                i = Intent.parseUri(url, Intent.URI_INTENT_SCHEME);
                i.addCategory(Intent.CATEGORY_BROWSABLE);
                i.setComponent(null);
                i.setSelector(null);
            } else {
                i = new Intent(Intent.ACTION_VIEW, u);
            }
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (i.resolveActivity(pm) != null) { startLater(i); return true; }
        } catch (Exception ignored) { }
        return false;
    }

    private class Bridge {
        @JavascriptInterface public boolean openApp(String spec) { return trusted() && launchSpec(spec); }
        @JavascriptInterface public boolean openLiveTV() { return trusted() && MainActivity.this.openLiveTV(); }
        @JavascriptInterface public String listApps() {
            if (!trusted()) return "[]";
            try {
                JSONArray a = new JSONArray();
                for (java.util.Map.Entry<String, String> e : appMap().entrySet()) {
                    JSONObject o = new JSONObject();
                    o.put("label", e.getValue());
                    o.put("spec", e.getKey());
                    a.put(o);
                }
                return a.toString();
            } catch (Exception e) { return "[]"; }
        }
    }

    private void showAppList() {
        final java.util.LinkedHashMap<String, String> m = appMap();
        final String[] specs = m.keySet().toArray(new String[0]);
        String[] items = new String[specs.length];
        for (int k = 0; k < specs.length; k++) items[k] = m.get(specs[k]) + "\n" + specs[k];
        builder().setTitle("App terpasang (pilih = coba buka)")
                .setItems(items, (d, which) -> {
                    Toast.makeText(this, specs[which], Toast.LENGTH_LONG).show();
                    launchSpec(specs[which]);
                })
                .setNegativeButton("Tutup", null).show();
    }

    private void hideSystemUi() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemUi();
    }

    @Override protected void onPause() {
        super.onPause();
        pausedAt = System.currentTimeMillis();
        try { android.webkit.CookieManager.getInstance().flush(); } catch (Exception ignored) { }
        web.onPause();
    }

    @Override protected void onResume() {
        super.onResume();
        web.onResume();
        hideSystemUi();
        boolean longPause = pausedAt > 0 && System.currentTimeMillis() - pausedAt > LONG_PAUSE_MS;
        enterLockIfOwner();
        if (failed || longPause) loadTarget();
    }

    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        web.destroy();
        super.onDestroy();
    }

    static volatile String lastKey = "";
    private final StringBuilder digitBuf = new StringBuilder();
    private long lastDigit = 0;

    private boolean codeMode() { return cfg.pin().matches("\\d{4,}"); }

    private void checkSecretCode(KeyEvent e) {
        if (e.getRepeatCount() != 0) return;
        int k = e.getKeyCode();
        int d = -1;
        if (k >= KeyEvent.KEYCODE_0 && k <= KeyEvent.KEYCODE_9) d = k - KeyEvent.KEYCODE_0;
        else if (k >= KeyEvent.KEYCODE_NUMPAD_0 && k <= KeyEvent.KEYCODE_NUMPAD_9) d = k - KeyEvent.KEYCODE_NUMPAD_0;
        if (d < 0) { digitBuf.setLength(0); return; }
        long now = System.currentTimeMillis();
        if (now - lastDigit > 3000) digitBuf.setLength(0);
        lastDigit = now;
        digitBuf.append(d);
        String pin = codeMode() ? cfg.pin() : "";
        String tv = cfg.tvPin().matches("\\d{4,}") ? cfg.tvPin() : "";
        if (tv.equals(pin)) tv = "";
        int max = Math.max(pin.length(), tv.length());
        if (max == 0) return;
        if (digitBuf.length() > max) digitBuf.delete(0, digitBuf.length() - max);
        String cur = digitBuf.toString();

        if (tv.length() > pin.length()) {
            if (cur.endsWith(tv)) { digitBuf.setLength(0); openTvSettings(); }
            else if (!pin.isEmpty() && cur.endsWith(pin)) { digitBuf.setLength(0); showSettings(); }
        } else {
            if (!pin.isEmpty() && cur.endsWith(pin)) { digitBuf.setLength(0); showSettings(); }
            else if (!tv.isEmpty() && cur.endsWith(tv)) { digitBuf.setLength(0); openTvSettings(); }
        }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            lastKey = "keyCode=" + e.getKeyCode() + " (" + KeyEvent.keyCodeToString(e.getKeyCode())
                    + ") scanCode=" + e.getScanCode();
        }
        if (Blocked.matches(cfg, e)) return true;
        if (e.getAction() == KeyEvent.ACTION_DOWN) checkSecretCode(e);
        return super.dispatchKeyEvent(e);
    }

    private void openTvSettings() {
        try {
            startMaintenance();
            if (isOwnerSafe()) { try { stopLockTask(); } catch (Exception ignored) { } }
            Intent i = new Intent(android.provider.Settings.ACTION_SETTINGS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (i.resolveActivity(getPackageManager()) != null) startActivity(i);
            else if (!launchSpec("com.android.tv.settings") && !launchSpec("com.android.settings"))
                toast("Settings TV tidak ditemukan");
        } catch (Exception e) { toast("Tidak bisa membuka Settings TV: " + e.getMessage()); }
    }

    private String[] restrictedPackages() {
        java.util.LinkedHashSet<String> s = new java.util.LinkedHashSet<>(java.util.Arrays.asList(
                "com.android.vending", "com.android.tv.settings", "com.android.settings",
                "com.google.android.katniss", "com.google.android.googlequicksearchbox"));
        try {
            ResolveInfo r = getPackageManager().resolveActivity(new Intent(android.provider.Settings.ACTION_SETTINGS), 0);
            if (r != null && r.activityInfo != null) s.add(r.activityInfo.packageName);
        } catch (Exception ignored) { }
        s.remove(getPackageName());
        s.remove("android");
        s.remove("com.android.systemui");
        return s.toArray(new String[0]);
    }

    private void suspendRestricted(boolean suspend) {
        if (!isOwnerSafe() || Build.VERSION.SDK_INT < 24) return;
        try {
            dpm().setPackagesSuspended(admin(), restrictedPackages(), suspend);
        } catch (Exception ignored) { }
    }

    private void applyOwnerPolicies() {
        try {
            android.content.IntentFilter f = new android.content.IntentFilter(Intent.ACTION_MAIN);
            f.addCategory(Intent.CATEGORY_HOME);
            f.addCategory(Intent.CATEGORY_DEFAULT);
            dpm().addPersistentPreferredActivity(admin(), f, new ComponentName(this, MainActivity.class));
        } catch (Exception ignored) { }
        suspendRestricted(true);
        try {
            String svc = getPackageName() + "/" + KeyBlockerService.class.getName();
            String cur = android.provider.Settings.Secure.getString(getContentResolver(),
                    android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (cur == null || !cur.contains(svc)) {
                dpm().setSecureSetting(admin(), android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, svc);
                dpm().setSecureSetting(admin(), android.provider.Settings.Secure.ACCESSIBILITY_ENABLED, "1");
            }
        } catch (Exception ignored) { }
    }

    private void releaseOwner() {
        if (!isOwnerSafe()) return;
        try { stopLockTask(); } catch (Exception ignored) { }
        suspendRestricted(false);
        try { dpm().clearPackagePersistentPreferredActivities(admin(), getPackageName()); } catch (Exception ignored) { }
        try {
            dpm().clearDeviceOwnerApp(getPackageName());
            toast("Device Owner dilepas");
        } catch (Exception e) {
            toast("Gagal melepas: " + e.getMessage());
        }
    }

    private boolean onDashboardHost() {
        try {
            String cur = web.getUrl();
            String own = Uri.parse(cfg.url()).getHost();
            String h = cur == null ? null : Uri.parse(cur).getHost();
            return own != null && own.equalsIgnoreCase(h);
        } catch (Exception e) {
            return false;
        }
    }

    private void sendBackToPage() {
        if (!onDashboardHost()) {
            // Halaman web di luar dashboard (app belum terpasang -> link dibuka di WebView):
            // mundur dulu per halaman, baru ke dashboard kalau sudah tidak ada riwayat / halaman error.
            if (!failed && web.canGoBack()) web.goBack();
            else loadTarget();
            return;
        }
        String mode = cfg.backMode();
        if (mode.equals("dashboard")) {
            if (!atDashboard()) loadTarget();
            return;
        }
        int code = mode.equals("escape") ? KeyEvent.KEYCODE_ESCAPE : KeyEvent.KEYCODE_DEL;
        long t = android.os.SystemClock.uptimeMillis();
        web.dispatchKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0));
        web.dispatchKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0));
    }

    private void startMaintenance() {
        suspendRestricted(false);
        KeyBlockerService.maintSeen = false;
        KeyBlockerService.maintenanceUntil = System.currentTimeMillis() + 10 * 60 * 1000;
    }

    private void chooseHome() {
        startMaintenance();
        Intent i = new Intent(android.provider.Settings.ACTION_HOME_SETTINGS);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (i.resolveActivity(getPackageManager()) == null) {
            i = new Intent(Intent.ACTION_MAIN);
            i.addCategory(Intent.CATEGORY_HOME);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        try {
            startActivity(i);
        } catch (Exception e) {
            toast("Tidak bisa membuka pilihan Home");
        }
    }

    private void openAccessibility() {
        startMaintenance();
        Intent i = new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(i);
        } catch (Exception e) {
            toast("Pengaturan Aksesibilitas tidak ditemukan");
        }
    }

    private static String stripUrl(String u) {
        int h = u.indexOf('#');
        if (h >= 0) u = u.substring(0, h);
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        return u.toLowerCase();
    }

    private boolean atDashboard() {
        String c = web.getUrl();
        return c != null && stripUrl(c).equals(stripUrl(cfg.url()));
    }

    private String candidateToken() {
        if (Blocked.candKey < 0) return "";
        if (Blocked.candKey != 0) return String.valueOf(Blocked.candKey);
        if (Blocked.candScan != 0) return "s" + Blocked.candScan;
        return "";
    }

    private String tokenLabel(String t) {
        try {
            if (t.startsWith("s")) return "scancode " + t.substring(1);
            return t + " (" + KeyEvent.keyCodeToString(Integer.parseInt(t)) + ")";
        } catch (Exception e) { return t; }
    }

    private java.util.List<String> blockedList() {
        java.util.List<String> l = new java.util.ArrayList<>();
        for (String t : cfg.blockedKeys().split(",")) {
            t = t.trim();
            if (!t.isEmpty()) l.add(t);
        }
        return l;
    }

    private void saveBlocked(java.util.List<String> l) {
        cfg.put("blocked", android.text.TextUtils.join(",", l));
    }

    private void showBlockedList() {
        final java.util.List<String> l = blockedList();
        if (l.isEmpty()) { Toast.makeText(this, "Daftar kosong", Toast.LENGTH_SHORT).show(); return; }
        String[] items = new String[l.size()];
        for (int k = 0; k < items.length; k++) items[k] = tokenLabel(l.get(k));
        builder().setTitle("Tombol diblokir (pilih = hapus dari daftar)")
                .setItems(items, (d, which) -> {
                    String removed = l.remove(which);
                    saveBlocked(l);
                    Toast.makeText(this, "Dihapus: " + tokenLabel(removed), Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Tutup", null).show();
    }

    private void showKeyTester() {
        final TextView tv = new TextView(this);
        tv.setPadding(40, 30, 40, 30);
        tv.setTextSize(18);
        final String[] shown = {null};
        final Runnable refresh = new Runnable() {
            @Override public void run() {
                String tok = candidateToken();
                String text = tok.isEmpty()
                        ? "Tekan tombol di remote yang mau diblokir...\n\nKalau tidak ada yang muncul, tombol itu dipegang sistem TV: aktifkan Aksesibilitas (lihat README)."
                        : "Tombol terakhir: " + Blocked.candText + "\n\nAkan ditulis di daftar: " + tokenLabel(tok)
                          + "\n\nPilih \"Blokir tombol ini\" untuk mematikannya.";
                if (!Blocked.lastAny.isEmpty()) text += "\n\nTekanan terakhir (termasuk panah): " + Blocked.lastAny;
                if (!text.equals(shown[0])) { shown[0] = text; tv.setText(text); }
                handler.postDelayed(this, 300);
            }
        };
        Blocked.candKey = -1;
        Blocked.candScan = 0;
        Blocked.candText = "";
        final AlertDialog dlg = builder().setTitle("Tes & blokir tombol remote").setView(tv)
                .setPositiveButton("Blokir tombol ini", null)
                .setNeutralButton("Lihat daftar", null)
                .setNegativeButton("Tutup", null)
                .setOnKeyListener((d, code, ev) -> {
                    if (ev.getAction() == KeyEvent.ACTION_DOWN) Blocked.record(ev);
                    return !Blocked.isNever(code);
                })
                .setOnDismissListener(d -> handler.removeCallbacks(refresh))
                .create();
        dlg.show();

        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String tok = candidateToken();
            if (tok.isEmpty()) {
                Toast.makeText(this, "Tekan dulu tombol di remote", Toast.LENGTH_SHORT).show();
                return;
            }
            java.util.List<String> l = blockedList();
            if (!l.contains(tok)) l.add(tok);
            saveBlocked(l);
            Toast.makeText(this, "Diblokir: " + tokenLabel(tok), Toast.LENGTH_SHORT).show();
        });
        dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> showBlockedList());
        handler.post(refresh);
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_MENU) { askPin(); return true; }
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (customView != null) { chrome.onHideCustomView(); return true; }
            long now = System.currentTimeMillis();
            backCount = (now - lastBack < 2000) ? backCount + 1 : 1;
            lastBack = now;
            if (backCount >= 5 && !codeMode()) { backCount = 0; askPin(); return true; }

            sendBackToPage();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    private AlertDialog.Builder builder() {
        return new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert);
    }

    private void askPin() {
        final String pin = cfg.pin();
        if (pin.isEmpty()) { showSettings(); return; }
        final EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        builder().setTitle("PIN").setView(e)
                .setPositiveButton("OK", (d, w) -> {
                    if (pin.equals(e.getText().toString())) showSettings();
                    else Toast.makeText(this, "PIN salah", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Batal", null).show();
    }

    private EditText field(LinearLayout box, String label, String value) {
        TextView t = new TextView(this);
        t.setText(label);
        box.addView(t);
        EditText e = new EditText(this);
        e.setSingleLine(true);
        e.setText(value);
        box.addView(e);
        return e;
    }

    private void showSettings() {
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(40, 20, 40, 20);
        sv.addView(box);

        final EditText fUrl = field(box, "URL website", cfg.url());
        final EditText fName = field(box, "Nama TV (mis. Kamar 101)", cfg.name());
        final EditText fPin = field(box, "PIN pengaturan (kosong = tanpa PIN)", cfg.pin());
        final EditText fRel = field(box, "Auto reload tiap berapa menit (0 = mati)", String.valueOf(cfg.reloadMin()));
        final EditText fWl = field(box, "Whitelist domain, pisah koma (kosong = bebas)", cfg.whitelist());
        final EditText fAu = field(box, "HTTP auth user", cfg.s("auth_user", ""));
        final EditText fAp = field(box, "HTTP auth password", cfg.s("auth_pass", ""));
        final EditText fSrv = field(box, "Server manajemen (mis. http://192.168.1.10:3000)", cfg.server());
        final EditText fKey = field(box, "Kunci server", cfg.serverKey());
        final EditText fUa = field(box, "User agent (kosong = default)", cfg.ua());
        final EditText fLive = field(box, "Live TV: package atau package/activity (opsional)", cfg.livetv());
        final EditText fRules = field(box, "Link ke app: domain=package, pisah koma", cfg.rules());
        final EditText fBlk = field(box, "Tombol diblokir: kode, pisah koma (sNNN = scancode)", cfg.blockedKeys());
        final EditText fTv = field(box, "Kode buka Settings TV: angka min. 4 digit, beda dari PIN (kosong = mati)", cfg.tvPin());
        final EditText fAllow = field(box, "Package tambahan yang boleh dibuka, pisah koma (opsional)", cfg.allowPkgs());
        final CheckBox cbGuard = new CheckBox(this);
        cbGuard.setText("Penjaga kiosk: balik ke kiosk bila app lain terbuka");
        cbGuard.setChecked(cfg.guardOn());
        box.addView(cbGuard);
        final CheckBox cbAll = new CheckBox(this);
        cbAll.setText("Blokir semua tombol kecuali panah, OK, Back, volume, angka, media");
        cbAll.setChecked(cfg.blockAll());
        box.addView(cbAll);
        final EditText fAllowKeys = field(box, "Tombol tambahan yang boleh: kode, pisah koma (kosong = tidak ada)", cfg.allowKeys());
        final EditText fBack = field(box, "Tombol Back dikirim ke web sebagai: backspace, escape, atau dashboard", cfg.backMode());
        final CheckBox cb = new CheckBox(this);
        cb.setText("Abaikan error SSL");
        cb.setChecked(cfg.ignoreSsl());
        box.addView(cb);

        Button apps = new Button(this);
        apps.setText("Daftar app terpasang (cari package)");
        apps.setOnClickListener(v -> showAppList());
        box.addView(apps);
        Button tester = new Button(this);
        tester.setText("Tes & blokir tombol remote");
        tester.setOnClickListener(v -> showKeyTester());
        box.addView(tester);
        Button homeBtn = new Button(this);
        homeBtn.setText("Jadikan app ini Home (pilih Selalu)");
        homeBtn.setOnClickListener(v -> chooseHome());
        box.addView(homeBtn);
        Button a11yBtn = new Button(this);
        a11yBtn.setText("Buka pengaturan Aksesibilitas");
        a11yBtn.setOnClickListener(v -> openAccessibility());
        box.addView(a11yBtn);

        if (isOwnerSafe()) {
            Button unlock = new Button(this);
            unlock.setText("Lepas kunci kiosk (sementara)");
            unlock.setOnClickListener(v -> { try { stopLockTask(); } catch (Exception ignored) { } });
            box.addView(unlock);
            Button release = new Button(this);
            release.setText("Lepas Device Owner (kembali ke TV biasa)");
            release.setOnClickListener(v -> builder().setTitle("Lepas Device Owner?")
                    .setMessage("Kunci kiosk dan pembatasan dicabut, TV kembali normal.")
                    .setPositiveButton("Lepas", (d, w) -> releaseOwner())
                    .setNegativeButton("Batal", null).show());
            box.addView(release);
            if (Build.VERSION.SDK_INT >= 24) {
                Button reboot = new Button(this);
                reboot.setText("Reboot TV");
                reboot.setOnClickListener(v -> { try { dpm().reboot(admin()); } catch (Exception ignored) { } });
                box.addView(reboot);
            }
        }

        builder().setTitle("Pengaturan TV Kiosk").setView(sv)
                .setPositiveButton("Simpan", (d, w) -> {
                    String u = fUrl.getText().toString().trim();
                    if (!u.startsWith("http://") && !u.startsWith("https://")) u = "http://" + u;
                    cfg.put("url", u);
                    cfg.put("name", fName.getText().toString().trim());
                    cfg.put("pin", fPin.getText().toString());
                    cfg.put("reload_min", fRel.getText().toString().trim());
                    cfg.put("whitelist", fWl.getText().toString().trim());
                    cfg.put("auth_user", fAu.getText().toString());
                    cfg.put("auth_pass", fAp.getText().toString());
                    cfg.put("server", fSrv.getText().toString().trim());
                    cfg.put("server_key", fKey.getText().toString().trim());
                    cfg.put("ua", fUa.getText().toString().trim());
                    cfg.put("livetv", fLive.getText().toString().trim());
                    cfg.put("rules", fRules.getText().toString().trim());
                    cfg.put("blocked", fBlk.getText().toString().trim());
                    cfg.put("tv_pin", fTv.getText().toString().trim());
                    if (!fTv.getText().toString().trim().isEmpty()
                            && fTv.getText().toString().trim().equals(fPin.getText().toString().trim()))
                        Toast.makeText(this, "Kode Settings TV harus beda dari PIN", Toast.LENGTH_LONG).show();
                    cfg.putBool("ignore_ssl", cb.isChecked());
                    cfg.put("allow_pkgs", fAllow.getText().toString().trim());
                    cfg.putBool("guard", cbGuard.isChecked());
                    cfg.putBool("block_all", cbAll.isChecked());
                    cfg.put("allow_keys", fAllowKeys.getText().toString().trim());
                    cfg.put("back_mode", fBack.getText().toString().trim().toLowerCase());
                    applyUserAgent();
                    loadTarget();
                })
                .setNeutralButton("Reload", (d, w) -> loadTarget())
                .setNegativeButton("Batal", null)
                .show();
    }
}
