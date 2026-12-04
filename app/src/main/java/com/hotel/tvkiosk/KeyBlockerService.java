package com.hotel.tvkiosk;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;

import java.util.HashSet;
import java.util.Set;

public class KeyBlockerService extends AccessibilityService {
    static volatile String session = "";
    static volatile boolean sawSession = false;
    static volatile long maintenanceUntil = 0;
    static volatile boolean maintSeen = false;
    static volatile String fgPkg = "";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Set<String> systemPkgs = new HashSet<>();
    private final Runnable checkRun = () -> check();
    private final Runnable poll = new Runnable() {
        @Override public void run() {
            check();
            handler.postDelayed(this, 2000);
        }
    };
    private BroadcastReceiver screenReceiver;
    private long lastBounce = 0;
    private long pausedUntil = 0;
    private int failStreak = 0;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        systemPkgs.add("com.android.systemui");
        systemPkgs.add("android");
        systemPkgs.add("com.google.android.permissioncontroller");
        systemPkgs.add("com.android.permissioncontroller");
        try {
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            for (InputMethodInfo m : imm.getInputMethodList()) systemPkgs.add(m.getPackageName());
        } catch (Exception ignored) { }
        if (screenReceiver == null) {
            screenReceiver = new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent i) {
                    session = "";
                    sawSession = false;
                    handler.postDelayed(() -> goKiosk(), 600);
                }
            };
            IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_ON);
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenReceiver, f, Context.RECEIVER_NOT_EXPORTED);
            else registerReceiver(screenReceiver, f);
        }
        handler.removeCallbacks(poll);
        handler.postDelayed(poll, 2000);
    }

    @Override
    public boolean onUnbind(Intent intent) {
        handler.removeCallbacksAndMessages(null);
        if (screenReceiver != null) {
            try { unregisterReceiver(screenReceiver); } catch (Exception ignored) { }
            screenReceiver = null;
        }
        return super.onUnbind(intent);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            handler.removeCallbacks(checkRun);
            handler.postDelayed(checkRun, 400);
        }
    }

    @Override public void onInterrupt() { }

    @Override
    protected boolean onKeyEvent(KeyEvent e) {
        if (e.getAction() == KeyEvent.ACTION_DOWN) Blocked.record(e);
        Cfg cfg = new Cfg(this);
        int k = e.getKeyCode();
        if (k == KeyEvent.KEYCODE_HOME && cfg.guardOn() && System.currentTimeMillis() >= maintenanceUntil
                && getPackageName().equals(fgPkg)) {
            return true;
        }
        // HOME di app lain = langsung ke kiosk.
        // BACK sengaja TIDAK dicegat: biar app (YouTube dll) mengurus back-nya sendiri.
        // Begitu app keluar (back terakhir), check() lewat event window melihat bukan app
        // yang diizinkan / kiosk muncul lagi, dan menarik layar ke kiosk.
        if (k == KeyEvent.KEYCODE_HOME && cfg.guardOn()
                && System.currentTimeMillis() >= maintenanceUntil) {
            String p = fgPkg;
            if (!p.isEmpty() && !p.equals(getPackageName()) && !systemPkgs.contains(p)) {
                if (e.getAction() == KeyEvent.ACTION_DOWN) goKiosk();
                return false;
            }
        }
        return Blocked.matches(cfg, e);
    }

    private String activePkg() {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return "";
            CharSequence cs = root.getPackageName();
            root.recycle();
            return cs == null ? "" : cs.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private boolean ruleAllows(Cfg cfg, String pkg) {
        for (String r : cfg.rules().split(",")) {
            int eq = r.indexOf('=');
            if (eq < 1) continue;
            String spec = r.substring(eq + 1).trim();
            int slash = spec.indexOf('/');
            String p = slash > 0 ? spec.substring(0, slash) : spec;
            if (p.equals(pkg)) return true;
        }
        for (String x : cfg.allowPkgs().split(",")) {
            if (x.trim().equals(pkg)) return true;
        }
        return false;
    }

    private void check() {
        Cfg cfg = new Cfg(this);
        if (!cfg.guardOn()) return;
        String pkg = activePkg();
        if (pkg.isEmpty()) return;
        String own = getPackageName();
        if (pkg.equals(own)) {
            fgPkg = pkg;
            failStreak = 0;
            if (sawSession) {
                session = "";
                sawSession = false;
            }
            if (maintSeen) {
                maintenanceUntil = 0;
                maintSeen = false;
            }
            return;
        }
        if (systemPkgs.contains(pkg)) return;
        fgPkg = pkg;
        if (System.currentTimeMillis() < maintenanceUntil) {
            maintSeen = true;
            return;
        }
        if (pkg.equals(session)) {
            sawSession = true;
            return;
        }
        if (ruleAllows(cfg, pkg)) return;
        goKiosk();
    }

    private boolean goKiosk() {
        Cfg cfg = new Cfg(this);
        if (!cfg.guardOn() || System.currentTimeMillis() < maintenanceUntil) return false;
        long now = SystemClock.uptimeMillis();
        if (now < pausedUntil || now - lastBounce < 1200) return false;
        lastBounce = now;
        if (++failStreak > 8) {
            failStreak = 0;
            pausedUntil = now + 30000;
            return false;
        }
        session = "";
        sawSession = false;
        try {
            Intent i = new Intent(this, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            i.putExtra("from_guard", true);
            startActivity(i);
            fgPkg = getPackageName();
        } catch (Exception ignored) { }
        handler.postDelayed(() -> {
            String p = activePkg();
            if (!p.isEmpty() && !p.equals(getPackageName()) && !systemPkgs.contains(p)) {
                performGlobalAction(GLOBAL_ACTION_HOME);
            }
        }, 700);
        return true;
    }
}
