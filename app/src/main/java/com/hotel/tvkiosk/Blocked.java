package com.hotel.tvkiosk;

import android.view.KeyEvent;

import java.util.HashSet;
import java.util.Set;

/** Daftar tombol remote yang diblokir. Tombol navigasi penting tidak pernah ikut diblokir. */
final class Blocked {
    private static final Set<Integer> NEVER = new HashSet<>();
    static {
        int[] k = {KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT,
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_VOLUME_UP,
                KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE, KeyEvent.KEYCODE_POWER};
        for (int x : k) NEVER.add(x);
    }

    // Tombol terakhir yang ditekan (dipakai layar "Tes & blokir tombol")
    static volatile int candKey = -1;
    static volatile int candScan = 0;
    static volatile String candText = "";

    static boolean isNever(int keyCode) { return NEVER.contains(keyCode); }

    static void record(KeyEvent e) {
        if (isNever(e.getKeyCode())) return;
        candKey = e.getKeyCode();
        candScan = e.getScanCode();
        candText = "keyCode=" + candKey + " (" + KeyEvent.keyCodeToString(candKey) + ") scanCode=" + candScan;
    }

    /** Format daftar: "178,176" = keyCode; "s116" = scanCode (untuk tombol vendor). */
    static boolean matches(Cfg cfg, KeyEvent e) {
        String list = cfg.blockedKeys();
        if (list.isEmpty() || NEVER.contains(e.getKeyCode())) return false;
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
}
