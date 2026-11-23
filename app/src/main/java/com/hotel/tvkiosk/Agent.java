package com.hotel.tvkiosk;

import android.provider.Settings;

import org.json.JSONObject;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Scanner;

/** Heartbeat ke server manajemen tiap 60 detik; server membalas URL + token reload/reboot. */
class Agent extends Thread {
    private final MainActivity a;

    Agent(MainActivity a) { this.a = a; setDaemon(true); }

    @Override public void run() {
        while (true) {
            try { beat(); } catch (Exception ignored) { }
            try { Thread.sleep(60000); } catch (InterruptedException e) { return; }
        }
    }

    private void beat() throws Exception {
        Cfg c = a.cfg;
        String server = c.server().trim();
        if (server.isEmpty()) return;
        if (server.endsWith("/")) server = server.substring(0, server.length() - 1);

        JSONObject o = new JSONObject();
        o.put("id", Settings.Secure.getString(a.getContentResolver(), Settings.Secure.ANDROID_ID));
        o.put("name", c.name());
        o.put("url", c.url());
        o.put("ok", !a.failed);
        o.put("err", a.lastError);
        o.put("owner", a.isOwnerSafe());
        o.put("ver", "1.3");

        HttpURLConnection h = (HttpURLConnection) new URL(server + "/api/hb").openConnection();
        h.setRequestMethod("POST");
        h.setConnectTimeout(8000);
        h.setReadTimeout(8000);
        h.setDoOutput(true);
        h.setRequestProperty("Content-Type", "application/json");
        h.setRequestProperty("X-Key", c.serverKey());
        OutputStream os = h.getOutputStream();
        os.write(o.toString().getBytes("UTF-8"));
        os.close();
        if (h.getResponseCode() != 200) return;

        InputStream is = h.getInputStream();
        Scanner sc = new Scanner(is, "UTF-8").useDelimiter("\\A");
        String body = sc.hasNext() ? sc.next() : "{}";
        is.close();
        JSONObject r = new JSONObject(body);
        final String url = r.optString("url", "");
        final String reload = String.valueOf(r.optLong("reload", 0));
        final String reboot = String.valueOf(r.optLong("reboot", 0));
        a.runOnUiThread(() -> a.applyRemote(url, reload, reboot));
    }
}
