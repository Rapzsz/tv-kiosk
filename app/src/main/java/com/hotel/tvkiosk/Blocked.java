package com.hotel.tvkiosk;

import android.view.KeyEvent;

import java.util.HashSet;
import java.util.Set;

final class Blocked {
    private static final Set<Integer> NEVER = new HashSet<>();
    static {
        int[] k = {KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT,
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_VOLUME_UP,
                KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE, KeyEvent.KEYCODE_POWER};
        for (int x : k) NEVER.add(x);
    }

    static volatile int candKey = -1;
    static volatile int candScan = 0;
    static volatile String candText = "";
    static volatile String lastAny = "";

    static boolean isNever(int keyCode) { return NEVER.contains(keyCode); }

    static void record(KeyEvent e) {
        lastAny = "keyCode=" + e.getKeyCode() + " (" + KeyEvent.keyCodeToString(e.getKeyCode()) + ") scanCode=" + e.getScanCode();
        if (isNever(e.getKeyCode())) return;
        candKey = e.getKeyCode();
        candScan = e.getScanCode();
        candText = "keyCode=" + candKey + " (" + KeyEvent.keyCodeToString(candKey) + ") scanCode=" + candScan;
    }

    private static boolean inList(String list, KeyEvent e) {
        if (list == null || list.isEmpty()) return false;
        for (String t : list.split(",")) {
            t = t.trim();
            if (t.isEmpty()) continue;
            try {
                if (t.startsWith("s")) {
                    int sc = Integer.parseInt(t.substring(1));
                    if (sc != 0 && e.getScanCode() == sc) return true;
                } else if (e.getKeyCode() == Integer.parseInt(t)) {
                    return true;
                }
            } catch (NumberFormatException ignored) { }
        }
        return false;
    }

    private static boolean allowedByDefault(int k) {
        if (k >= KeyEvent.KEYCODE_0 && k <= KeyEvent.KEYCODE_9) return true;
        if (k >= KeyEvent.KEYCODE_A && k <= KeyEvent.KEYCODE_Z) return true;
        if (k >= KeyEvent.KEYCODE_NUMPAD_0 && k <= KeyEvent.KEYCODE_NUMPAD_ENTER) return true;
        switch (k) {
            case KeyEvent.KEYCODE_MENU:
            case KeyEvent.KEYCODE_SPACE:
            case KeyEvent.KEYCODE_DEL:
            case KeyEvent.KEYCODE_FORWARD_DEL:
            case KeyEvent.KEYCODE_ESCAPE:
            case KeyEvent.KEYCODE_TAB:
            case KeyEvent.KEYCODE_PERIOD:
            case KeyEvent.KEYCODE_COMMA:
            case KeyEvent.KEYCODE_MINUS:
            case KeyEvent.KEYCODE_SLASH:
            case KeyEvent.KEYCODE_AT:
            case KeyEvent.KEYCODE_SHIFT_LEFT:
            case KeyEvent.KEYCODE_SHIFT_RIGHT:
            case KeyEvent.KEYCODE_PAGE_UP:
            case KeyEvent.KEYCODE_PAGE_DOWN:
            case KeyEvent.KEYCODE_CHANNEL_UP:
            case KeyEvent.KEYCODE_CHANNEL_DOWN:
            case KeyEvent.KEYCODE_MEDIA_PLAY:
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_STOP:
            case KeyEvent.KEYCODE_MEDIA_NEXT:
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
            case KeyEvent.KEYCODE_MEDIA_REWIND:
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                return true;
            default:
                return false;
        }
    }

    static boolean matches(Cfg cfg, KeyEvent e) {
        if (System.currentTimeMillis() < KeyBlockerService.maintenanceUntil) return false;
        if (NEVER.contains(e.getKeyCode())) return false;
        if (inList(cfg.allowKeys(), e)) return false;
        if (cfg.blockAll() && !allowedByDefault(e.getKeyCode())) return true;
        return inList(cfg.blockedKeys(), e);
    }
}
