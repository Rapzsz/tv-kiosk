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

    // Kalau halaman gagal load dan internet sudah balik, coba lagi
    private final Runnable watchdog = new Runnable() {
        @Override public void run() {
            if (failed && isOnline()) loadTarget();
            handler.postDelayed(this, WATCHDOG_MS);
        }
    };

    // Auto reload terjadwal (menit)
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
            @Override @SuppressWarnings("deprecation")
            public void onReceivedError(WebView v, int code, String desc, String url) {
                lastError = code + " " + desc;
                showOffline();
            }
            // Dipanggil untuk klik link/redirect: blokir yang di luar whitelist
            @Override @SuppressWarnings("deprecation")
            public boolean shouldOverrideUrlLoading(WebView v, String url) {
                if (handleExternal(url)) return true;
                return !allowed(url);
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
            // TV hotel: tolak akses kamera/mic dari halaman
            @Override public void onPermissionRequest(PermissionRequest r) { r.deny(); }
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
        handleProvision(intent);
        applyUserAgent();
        loadTarget();
    }

    // ---------- Konfigurasi lewat ADB ----------
    // adb shell am start -n com.hotel.tvkiosk/.MainActivity --es url "https://..." --es name "Kamar 101"
    // Setelah PIN pernah diset, tambahkan: --es auth <PIN>
    private void handleProvision(Intent i) {
        if (i == null || i.getExtras() == null) return;
        String[] keys = {"url", "pin", "name", "reload_min", "whitelist", "auth_user",
                "auth_pass", "server", "server_key", "ua", "livetv", "rules"};
        boolean any = i.hasExtra("ignore_ssl");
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
        if (!cfg.p.contains("pin")) cfg.put("pin", "1234");
    }

    // ---------- Loading ----------
    void loadTarget() {
        tick = 0;
        web.loadUrl(cfg.url());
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

    // ---------- Perintah dari server ----------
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

    // ---------- Device Owner / lock task ----------
    private DevicePolicyManager dpm() {
        return (DevicePolicyManager) getSystemService(Context.DEVICE_POLICY_SERVICE);
    }
    private ComponentName admin() { return new ComponentName(this, AdminReceiver.class); }

    boolean isOwnerSafe() {
        try { return dpm().isDeviceOwnerApp(getPackageName()); } catch (Exception e) { return false; }
    }

    private void enterLockIfOwner() {
        if (!isOwnerSafe()) return;
        try {
            dpm().setLockTaskPackages(admin(), lockPackages());
            if (Build.VERSION.SDK_INT >= 28) dpm().setLockTaskFeatures(admin(), 0);
            startLockTask();
        } catch (Exception ignored) { }
    }

    // ---------- Auto restart kalau crash ----------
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

    // ---------- Jembatan JavaScript: window.Kiosk ----------
    private boolean trusted() {
        try {
            String own = Uri.parse(cfg.url()).getHost();
            return own != null && own.equalsIgnoreCase(currentHost);
        } catch (Exception e) { return false; }
    }

    private void startLater(final Intent i) {
        handler.post(() -> {
            try { startActivity(i); } catch (Exception e) { lastError = "launch: " + e.getMessage(); }
        });
    }

    /** spec = "com.paket" atau "com.paket/.NamaActivity" atau "com.paket/com.paket.NamaActivity" */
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

    boolean openLiveTV() {
        String custom = cfg.livetv().trim();
        if (!custom.isEmpty() && launchSpec(custom)) return true;
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, TvContract.Channels.CONTENT_URI);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (i.resolveActivity(getPackageManager()) != null) { startLater(i); return true; }
        } catch (Exception ignored) { }
        String[] known = {"com.google.android.tv", "com.android.tv"};
        for (String k : known) if (launchSpec(k)) return true;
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
        for (String spec : appMap().keySet()) s.add(spec.substring(0, spec.indexOf('/')));
        return s.toArray(new String[0]);
    }

    /** Tombol/link di dashboard yang menuju app lain: buka app-nya langsung, bukan di WebView. */
    private boolean handleExternal(String url) {
        try {
            if (url == null || !trusted()) return false;
            Uri u = Uri.parse(url);
            String sch = u.getScheme();
            if (sch == null) return false;
            PackageManager pm = getPackageManager();

            // Link khusus: kiosk://livetv  atau  kiosk://app/com.paket[/.Activity]
            if (sch.equals("kiosk")) {
                if ("livetv".equals(u.getHost())) openLiveTV();
                else if ("app".equals(u.getHost())) {
                    String p = u.getPath();
                    launchSpec(p == null ? "" : p.replaceFirst("^/", ""));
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
                            // coba deep link ke dalam app (mis. langsung ke video), kalau tidak bisa buka app-nya saja
                            Intent v = new Intent(Intent.ACTION_VIEW, u);
                            v.setPackage(spec);
                            v.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                            if (v.resolveActivity(pm) != null) { startLater(v); return true; }
                        }
                        return launchSpec(spec);   // gagal (app belum terpasang) = lanjut buka di WebView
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
                i = new Intent(Intent.ACTION_VIEW, u);   // vnd.youtube:, netflix:, dll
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

    // ---------- Lifecycle ----------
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
        web.onPause();
    }

    @Override protected void onResume() {
        super.onResume();
        web.onResume();
        hideSystemUi();
        boolean longPause = pausedAt > 0 && System.currentTimeMillis() - pausedAt > LONG_PAUSE_MS;
        if (failed || longPause) loadTarget();
    }

    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        web.destroy();
        super.onDestroy();
    }

    // ---------- Remote: BACK 5x cepat atau MENU = pengaturan ----------
    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_MENU) { askPin(); return true; }
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (customView != null) { chrome.onHideCustomView(); return true; }
            long now = System.currentTimeMillis();
            backCount = (now - lastBack < 2000) ? backCount + 1 : 1;
            lastBack = now;
            if (backCount >= 5) { backCount = 0; askPin(); return true; }
            if (web.canGoBack()) web.goBack();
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
        final CheckBox cb = new CheckBox(this);
        cb.setText("Abaikan error SSL");
        cb.setChecked(cfg.ignoreSsl());
        box.addView(cb);

        Button apps = new Button(this);
        apps.setText("Daftar app terpasang (cari package)");
        apps.setOnClickListener(v -> showAppList());
        box.addView(apps);

        if (isOwnerSafe()) {
            Button unlock = new Button(this);
            unlock.setText("Lepas kunci kiosk (sementara)");
            unlock.setOnClickListener(v -> { try { stopLockTask(); } catch (Exception ignored) { } });
            box.addView(unlock);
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
                    cfg.putBool("ignore_ssl", cb.isChecked());
                    applyUserAgent();
                    loadTarget();
                })
                .setNeutralButton("Reload", (d, w) -> loadTarget())
                .setNegativeButton("Batal", null)
                .show();
    }
}
