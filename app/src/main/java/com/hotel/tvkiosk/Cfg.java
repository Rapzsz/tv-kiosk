package com.hotel.tvkiosk;

import android.content.Context;
import android.content.SharedPreferences;

public class Cfg {
    final SharedPreferences p;

    Cfg(Context c) { p = c.getSharedPreferences("kiosk", Context.MODE_PRIVATE); }

    String s(String k, String d) { return p.getString(k, d); }
    void put(String k, String v) { p.edit().putString(k, v).apply(); }
    void putBool(String k, boolean v) { p.edit().putBoolean(k, v).apply(); }

    String url() { return s("url", "https://10.1.50.49/nextview/TV/?room=101"); }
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
    static final String DEFAULT_RULES = "youtube.com=com.google.android.youtube.tv,youtu.be=com.google.android.youtube.tv,netflix.com=com.netflix.ninja,"
            + "vidio.com=com.vidio.android.tv,vidio.com=com.vidio.android,wetv.vip=com.tencent.qqlivei18n,"
            + "viu.com=com.vuclip.viu,disneyplus.com=com.disney.disneyplus";

    // Aturan tersimpan dipakai apa adanya, lalu aturan bawaan untuk domain yang belum ada ditambahkan.
    // Aturan boleh ganda per domain (dicoba berurutan); kalau app tidak terpasang, link dibuka di WebView.
    String rules() {
        String saved = s("rules", null);
        if (saved == null) return DEFAULT_RULES;
        if (saved.trim().isEmpty()) return "";
        java.util.Set<String> have = new java.util.HashSet<>();
        for (String r : saved.split(",")) {
            int eq = r.indexOf('=');
            if (eq > 0) have.add(r.substring(0, eq).trim().toLowerCase());
        }
        StringBuilder sb = new StringBuilder(saved);
        for (String r : DEFAULT_RULES.split(",")) {
            int eq = r.indexOf('=');
            if (eq > 0 && !have.contains(r.substring(0, eq).trim().toLowerCase())) sb.append(',').append(r);
        }
        return sb.toString();
    }
    boolean ignoreSsl() { return p.getBoolean("ignore_ssl", true); }
    boolean guardOn() { return p.getBoolean("guard", true); }
    String allowPkgs() { return s("allow_pkgs", ""); }
    String allowKeys() { return s("allow_keys", ""); }
    String backMode() {
        String v = s("back_mode", "backspace").trim().toLowerCase();
        return v.isEmpty() ? "backspace" : v;
    }
    boolean blockAll() { return p.getBoolean("block_all", true); }
    int reloadMin() {
        try { return Math.max(0, Integer.parseInt(s("reload_min", "0").trim())); }
        catch (Exception e) { return 0; }
    }
}
