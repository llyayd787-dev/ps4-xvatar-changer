package com.gathin.tvconnect;

import android.app.Notification;
import android.content.SharedPreferences;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Base64;

import org.json.JSONObject;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.SecureRandom;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Sends the chosen apps' notifications to the TV, encrypted. Nothing is stored. */
public class ForwardService extends NotificationListenerService {
    private final ThreadPoolExecutor queue = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(30), new ThreadPoolExecutor.DiscardOldestPolicy());
    private final java.util.Map<String, String> previous = new java.util.HashMap<>();

    @Override public void onNotificationPosted(StatusBarNotification n) { forward(n, "notification"); }

    @Override public void onNotificationRemoved(StatusBarNotification n) { forward(n, "removed"); }

    private void forward(StatusBarNotification n, String type) {
        SharedPreferences sp = getSharedPreferences("c", 0);
        Notification x = n.getNotification();
        if (!sp.getStringSet("apps", new java.util.HashSet<>()).contains(n.getPackageName())
                || (x.flags & Notification.FLAG_GROUP_SUMMARY) != 0 || !sp.contains("host")) return;
        String title = cut(x.extras.getCharSequence(Notification.EXTRA_TITLE), 100);
        String text = cut(x.extras.getCharSequence(Notification.EXTRA_TEXT), 500);
        int max = x.extras.getInt(Notification.EXTRA_PROGRESS_MAX);
        int progress = max > 0 ? (int) (100L * x.extras.getInt(Notification.EXTRA_PROGRESS) / max) : -1;
        boolean ongoing = n.isOngoing();
        if (type.equals("removed")) previous.remove(n.getKey());
        else {   // an ongoing one updates all the time: send it again only every ten percent or on new words
            String same = ongoing && progress >= 0 ? title + progress / 10 : title + text;
            if (same.equals(previous.put(n.getKey(), same))) return;
        }
        String app = n.getPackageName(), name = app;
        try {
            name = getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(app, 0)).toString();
        } catch (android.content.pm.PackageManager.NameNotFoundException ignored) { }
        String host = sp.getString("host", ""), key = sp.getString("key", "");
        JSONObject o = new JSONObject();
        try {
            o.put("app", app).put("appName", name).put("title", title).put("text", text).put("type", type)
                    .put("category", x.category == null ? "" : x.category).put("ongoing", String.valueOf(ongoing))
                    .put("progress", progress < 0 ? "" : String.valueOf(progress)).put("at", System.currentTimeMillis());
        } catch (org.json.JSONException impossible) { return; }
        byte[] message = o.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        queue.execute(() -> send(host, key, message));
    }

    private static String cut(CharSequence s, int max) {
        String v = s == null ? "" : s.toString();
        return v.length() > max ? v.substring(0, max) : v;
    }

    /** A few tries, so a TV that is waking up still gets it. */
    private static void send(String host, String key, byte[] message) {
        for (int i = 0; i < 6; i++) {
            HttpURLConnection h = null;
            try {
                byte[] iv = new byte[12];
                new SecureRandom().nextBytes(iv);
                Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
                c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(Base64.decode(key, Base64.URL_SAFE), "AES"), new GCMParameterSpec(128, iv));
                byte[] sealed = c.doFinal(message);
                byte[] all = new byte[12 + sealed.length];
                System.arraycopy(iv, 0, all, 0, 12);
                System.arraycopy(sealed, 0, all, 12, sealed.length);
                h = (HttpURLConnection) new URL("http://" + host + "/e/phone").openConnection();
                h.setConnectTimeout(4000);
                h.setReadTimeout(4000);
                h.setDoOutput(true);
                OutputStream out = h.getOutputStream();
                out.write(Base64.encode(all, Base64.NO_WRAP));
                out.close();
                int code = h.getResponseCode();
                if (code != 429) return;
            } catch (java.io.IOException retry) {
                // the TV is off or away
            } catch (Exception broken) {
                return;
            } finally {
                if (h != null) h.disconnect();
            }
            try { Thread.sleep(i < 2 ? 1200 : 10000); } catch (InterruptedException stop) { return; }
        }
    }
}
