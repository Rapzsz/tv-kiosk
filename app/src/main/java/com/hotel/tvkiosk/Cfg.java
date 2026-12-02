package com.hotel.tvkiosk;

import android.content.Context;
import android.content.SharedPreferences;

public class Cfg {
    final SharedPreferences p;

    Cfg(Context c) { p = c.getSharedPreferences("kiosk", Context.MODE_PRIVATE); }

    String s(String k, String d) { return p.getString(k, d); }
    void put(String k, String v) { p.edit().putString(k, v).apply(); }
    void putBool(String k, boolean v) { p.edit().putBoolean(k, v).apply(); }

    String url() { return s("url", "https://10.44.20.213/nextview/TV/?room=101"); }
    String pin() { return s("pin", "979797"); }
    String name() { return s("name", "101"); }
    String whitelist() { return s("whitelist", ""); }
    String server() { return s("server", ""); }
    String serverKey() { return s("server_key", ""); }
    String ua() { return s("ua", ""); }
    String livetv() { return s("livetv", "com.mediatek.wwtv.tvcenter"); }
    String tvPin() { return s("tv_pin", "989898"); }
    String blockedKeys() {
        return s("blocked", "178,176,219,231,84,284,288,183,184,185,186,172,82");
    }
    String rules() {
        return s("rules", "youtube.com=com.google.android.youtube.tv,youtu.be=com.google.android.youtube.tv,netflix.com=com.netflix.ninja");
    }
    boolean ignoreSsl() { return p.getBoolean("ignore_ssl", true); }
    boolean guardOn() { return p.getBoolean("guard", true); }
    String allowPkgs() { return s("allow_pkgs", ""); }
    String allowKeys() { return s("allow_keys", ""); }
    String backMode() {
        String v = s("back_mode", "backspace").trim().toLowerCase();
        return v.isEmpty() ? "backspace" : v;
    }
    boolean swapLR() { return p.getBoolean("swap_lr", false); }
    boolean blockAll() { return p.getBoolean("block_all", true); }
    int reloadMin() {
        try { return Math.max(0, Integer.parseInt(s("reload_min", "0").trim())); }
        catch (Exception e) { return 0; }
    }
}
