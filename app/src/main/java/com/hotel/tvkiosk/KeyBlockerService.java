package com.hotel.tvkiosk;

import android.accessibilityservice.AccessibilityService;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/** Menangkap tombol remote sebelum sampai ke sistem/app lain, supaya tombol tertentu bisa dimatikan. */
public class KeyBlockerService extends AccessibilityService {

    @Override
    protected boolean onKeyEvent(KeyEvent e) {
        if (e.getAction() == KeyEvent.ACTION_DOWN) Blocked.record(e);
        return Blocked.matches(new Cfg(this), e);
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) { }
    @Override public void onInterrupt() { }
}
