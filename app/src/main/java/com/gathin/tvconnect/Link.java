package com.gathin.tvconnect;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Scanner;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** The encrypted link with the TV, and the rules the TV's pulses set. */
final class Link {
    static SharedPreferences sp(Context c) { return c.getSharedPreferences("c", 0); }

    private static Cipher cipher(Context c, int mode, byte[] iv) throws Exception {
        Cipher x = Cipher.getInstance("AES/GCM/NoPadding");
        x.init(mode, new SecretKeySpec(Base64.decode(sp(c).getString("key", ""), Base64.URL_SAFE), "AES"), new GCMParameterSpec(128, iv));
        return x;
    }

    /** A command the TV sealed; null when it was not sealed with our key. */
    static JSONObject open(Context c, String body) {
        try {
            byte[] all = Base64.decode(body, Base64.DEFAULT);
            byte[] iv = java.util.Arrays.copyOf(all, 12);
            return new JSONObject(new String(cipher(c, Cipher.DECRYPT_MODE, iv).doFinal(all, 12, all.length - 12), "UTF-8"));
        } catch (Exception bad) {
            return null;
        }
    }

    /** Returns the HTTP code; the reply text goes into "reply" when given. Blocking. */
    static int post(Context c, JSONObject message, StringBuilder reply) throws Exception {
        byte[] iv = new byte[12];
        new SecureRandom().nextBytes(iv);
        message.put("at", System.currentTimeMillis());
        byte[] sealed = cipher(c, Cipher.ENCRYPT_MODE, iv).doFinal(message.toString().getBytes("UTF-8"));
        byte[] all = java.util.Arrays.copyOf(iv, 12 + sealed.length);
        System.arraycopy(sealed, 0, all, 12, sealed.length);
        HttpURLConnection h = (HttpURLConnection) new URL("http://" + sp(c).getString("host", "") + "/e/phone").openConnection();
        try {
            h.setConnectTimeout(4000);
            h.setReadTimeout(4000);
            h.setDoOutput(true);
            try (OutputStream out = h.getOutputStream()) { out.write(Base64.encode(all, Base64.NO_WRAP)); }
            int code = h.getResponseCode();
            if (code == 200 && reply != null) try (Scanner s = new Scanner(h.getInputStream(), "UTF-8")) {
                while (s.hasNext()) reply.append(s.next());
            }
            return code;
        } finally {
            h.disconnect();
        }
    }

    /** Asks the TV which apps its pulses want. False when it cannot be reached; the old list stays. */
    static boolean sync(Context c) {
        try {
            StringBuilder reply = new StringBuilder();
            if (post(c, new JSONObject().put("type", "sync"), reply) != 200) return false;
            byte[] all = Base64.decode(reply.toString(), Base64.DEFAULT);
            byte[] iv = java.util.Arrays.copyOf(all, 12);
            JSONObject o = new JSONObject(new String(cipher(c, Cipher.DECRYPT_MODE, iv).doFinal(all, 12, all.length - 12), "UTF-8"));
            sp(c).edit().putString("apps", o.getJSONArray("apps").toString()).putString("pulses", o.getJSONArray("pulses").toString())
                    .putInt("tv", o.optInt("v", 1)).putLong("synced", System.currentTimeMillis()).apply();
            return true;
        } catch (Exception unreachable) {
            return false;
        }
    }

    /** One pairing attempt. Returns 200, the TV's error code, or -1 when it cannot be reached. Blocking. */
    static int link(Context c) {
        try {
            int code = post(c, new JSONObject().put("type", "hello"), null);
            if (code != 200) return code;
            return sync(c) ? 200 : -1;
        } catch (Exception unreachable) {
            return -1;
        }
    }

    /** Looks for the TV after its address changed. Only the TV holding our key can answer a sync. */
    static synchronized boolean find(Context c) {
        android.net.nsd.NsdManager nsd = (android.net.nsd.NsdManager) c.getSystemService(Context.NSD_SERVICE);
        java.util.concurrent.LinkedBlockingQueue<android.net.nsd.NsdServiceInfo> seen = new java.util.concurrent.LinkedBlockingQueue<>();
        android.net.nsd.NsdManager.DiscoveryListener listener = new android.net.nsd.NsdManager.DiscoveryListener() {
            @Override public void onDiscoveryStarted(String t) { }
            @Override public void onDiscoveryStopped(String t) { }
            @Override public void onStartDiscoveryFailed(String t, int e) { }
            @Override public void onStopDiscoveryFailed(String t, int e) { }
            @Override public void onServiceLost(android.net.nsd.NsdServiceInfo s) { }
            @Override public void onServiceFound(android.net.nsd.NsdServiceInfo s) { seen.add(s); }
        };
        String old = sp(c).getString("host", "");
        try {
            nsd.discoverServices("_mytvlink._tcp", android.net.nsd.NsdManager.PROTOCOL_DNS_SD, listener);
        } catch (RuntimeException e) {
            return false;
        }
        try {
            long end = System.currentTimeMillis() + 5000;
            while (System.currentTimeMillis() < end) {
                android.net.nsd.NsdServiceInfo s = seen.poll(500, java.util.concurrent.TimeUnit.MILLISECONDS);
                if (s == null) continue;
                java.util.concurrent.LinkedBlockingQueue<String> at = new java.util.concurrent.LinkedBlockingQueue<>();
                nsd.resolveService(s, new android.net.nsd.NsdManager.ResolveListener() {
                    @Override public void onResolveFailed(android.net.nsd.NsdServiceInfo x, int e) { at.add(""); }
                    @Override public void onServiceResolved(android.net.nsd.NsdServiceInfo x) {
                        at.add(x.getHost() instanceof java.net.Inet4Address ? x.getHost().getHostAddress() + ":" + x.getPort() : "");
                    }
                });
                String host = at.poll(2, java.util.concurrent.TimeUnit.SECONDS);
                if (host == null || host.isEmpty()) continue;
                sp(c).edit().putString("host", host).commit();
                if (sync(c)) return true;
                sp(c).edit().putString("host", old).commit();
            }
        } catch (InterruptedException stop) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException ignored) {
        } finally {
            try { nsd.stopServiceDiscovery(listener); } catch (RuntimeException ignored) { }
        }
        return false;
    }

    static List<String> list(Context c, String key) {
        List<String> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(sp(c).getString(key, "[]"));
            for (int i = 0; i < a.length(); i++) out.add(a.getString(i));
        } catch (org.json.JSONException ignored) { }
        return out;
    }

    static boolean wanted(Context c, String app, String name) {
        for (String w : list(c, "apps")) {
            String x = w.toLowerCase(Locale.ROOT);
            if (x.equals("*") || app.toLowerCase(Locale.ROOT).equals(x) || (x.indexOf('.') < 0
                    && (app.toLowerCase(Locale.ROOT).contains(x) || name.toLowerCase(Locale.ROOT).contains(x)))) return true;
        }
        return false;
    }
}
