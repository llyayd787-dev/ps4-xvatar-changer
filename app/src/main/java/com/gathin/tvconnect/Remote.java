package com.gathin.tvconnect;

import android.Manifest;
import android.app.ActivityOptions;
import android.app.Notification;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.os.Bundle;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Parcelable;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.telecom.TelecomManager;

import org.json.JSONObject;

import java.io.InputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Locale;

/**
 * The buttons of the TV's pulse: POST /tv with a command sealed with the pairing key, so only the linked TV
 * can ask. The port travels to the TV inside every notification.
 */
final class Remote {
    private final NotificationListenerService service;
    private ServerSocket server;
    private final java.util.LinkedHashSet<String> used = new java.util.LinkedHashSet<>();

    Remote(NotificationListenerService service) { this.service = service; }

    synchronized int port() { return server == null ? 0 : server.getLocalPort(); }

    synchronized void start() {
        if (server != null) return;
        try {
            server = new ServerSocket(0);
        } catch (java.io.IOException e) {
            return;
        }
        ServerSocket mine = server;
        new Thread(() -> {
            while (!mine.isClosed()) {
                try (Socket s = mine.accept()) {
                    serve(s);
                } catch (Exception ignored) { }
            }
        }, "tv-remote").start();
    }

    synchronized void stop() {
        if (server != null) try { server.close(); } catch (java.io.IOException ignored) { }
        server = null;
    }

    private static String line(InputStream in) throws java.io.IOException {
        StringBuilder b = new StringBuilder();
        for (int c = in.read(); c != -1 && c != '\n' && b.length() < 2000; c = in.read()) if (c != '\r') b.append((char) c);
        return b.toString();
    }

    private void serve(Socket s) throws Exception {
        s.setSoTimeout(3000);
        InputStream in = s.getInputStream();
        String[] request = line(in).split(" ");
        int length = 0;
        for (int i = 0; i < 40; i++) {
            String header = line(in);
            if (header.isEmpty()) break;
            if (header.toLowerCase(Locale.US).startsWith("content-length:")) length = Integer.parseInt(header.substring(15).trim());
        }
        byte[] body = new byte[Math.max(0, Math.min(length, 4000))];
        for (int n = 0; n < body.length; ) {
            int got = in.read(body, n, body.length - n);
            if (got < 0) break;
            n += got;
        }
        String sealed = new String(body, "UTF-8").trim();
        boolean ok = request.length > 1 && request[0].equals("POST") && request[1].equals("/tv") && run(sealed);
        s.getOutputStream().write(("HTTP/1.1 " + (ok ? "200 OK" : "404 Not Found") + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").getBytes("UTF-8"));
    }

    private boolean run(String sealed) {
        try {
            JSONObject o = Link.open(service, sealed);
            // fresh and never seen: a captured command cannot be played again
            if (o == null || Math.abs(System.currentTimeMillis() - o.optLong("at")) > 120000 || !used.add(sealed)) return false;
            if (used.size() > 200) used.remove(used.iterator().next());
            String app = o.optString("app"), key = o.optString("key");
            switch (o.optString("do")) {
                case "answer": return call(app, true);
                case "decline": return call(app, false);
                case "open": return open(app);
                case "mute": return mute(app);
                case "action": return action(key, o.optInt("index"), null);
                case "reply": return action(key, 0, o.optString("text"));
                default: return false;
            }
        } catch (Exception failed) {
            return false;
        }
    }

    /** The buttons a notification shows, without its reply box. */
    static java.util.List<Notification.Action> buttons(Notification n) {
        java.util.List<Notification.Action> out = new java.util.ArrayList<>();
        if (n.actions != null) for (Notification.Action a : n.actions)
            if (a.getRemoteInputs() == null || a.getRemoteInputs().length == 0) out.add(a);
        return out;
    }

    static Notification.Action replyBox(Notification n) {
        if (n.actions != null) for (Notification.Action a : n.actions)
            if (a.getRemoteInputs() != null && a.getRemoteInputs().length > 0) return a;
        return null;
    }

    private boolean action(String key, int index, String reply) throws Exception {
        StatusBarNotification[] found = service.getActiveNotifications(new String[]{key});
        if (found == null || found.length == 0) return false;
        Notification x = found[0].getNotification();
        if (reply == null) {
            java.util.List<Notification.Action> list = buttons(x);
            if (index < 1 || index > list.size() || list.get(index - 1).actionIntent == null) return false;
            send(list.get(index - 1).actionIntent);
            return true;
        }
        Notification.Action box = replyBox(x);
        if (box == null || reply.isEmpty()) return false;
        Intent fill = new Intent();
        Bundle words = new Bundle();
        for (RemoteInput r : box.getRemoteInputs()) words.putCharSequence(r.getResultKey(), reply);
        RemoteInput.addResultsToIntent(box.getRemoteInputs(), fill, words);
        box.actionIntent.send(service, 0, fill);
        return true;
    }

    private boolean call(String app, boolean answer) throws Exception {
        String[] keys = answer ? new String[]{"android.answerIntent"} : new String[]{"android.declineIntent", "android.hangUpIntent"};
        String[] words = answer ? new String[]{"answer", "accept", "رد", "قبول"} : new String[]{"decline", "reject", "hang", "رفض", "إنهاء"};
        for (StatusBarNotification n : service.getActiveNotifications()) {
            Notification x = n.getNotification();
            if (!n.getPackageName().equals(app) && !Notification.CATEGORY_CALL.equals(x.category)) continue;
            if (!n.getPackageName().equals(app)) continue;
            for (String key : keys) {
                Parcelable p = x.extras.getParcelable(key);
                if (p instanceof PendingIntent) { send((PendingIntent) p); return true; }
            }
            if (!Notification.CATEGORY_CALL.equals(x.category) || x.actions == null) continue;
            for (Notification.Action a : x.actions) {
                String title = String.valueOf(a.title).toLowerCase(Locale.ROOT);
                for (String w : words) if (title.contains(w)) { send(a.actionIntent); return true; }
            }
        }
        // an ordinary phone call without buttons on its notification
        if (service.checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS) != PackageManager.PERMISSION_GRANTED) return false;
        if (!app.contains("dialer") && !app.contains("telecom") && !app.contains("incallui")) return false;
        TelecomManager telecom = (TelecomManager) service.getSystemService(Context.TELECOM_SERVICE);
        if (answer) { telecom.acceptRingingCall(); return true; }
        return Build.VERSION.SDK_INT >= 28 && telecom.endCall();
    }

    private void send(PendingIntent p) throws PendingIntent.CanceledException {
        if (Build.VERSION.SDK_INT >= 34) {
            ActivityOptions o = ActivityOptions.makeBasic();
            o.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
            p.send(service, 0, null, null, null, null, o.toBundle());
        } else p.send();
    }

    private boolean open(String app) throws Exception {
        StatusBarNotification newest = null;
        for (StatusBarNotification n : service.getActiveNotifications())
            if (n.getPackageName().equals(app) && n.getNotification().contentIntent != null
                    && (newest == null || n.getPostTime() > newest.getPostTime())) newest = n;
        if (newest != null) { send(newest.getNotification().contentIntent); return true; }
        Intent launch = service.getPackageManager().getLaunchIntentForPackage(app);
        if (launch == null) return false;
        service.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        return true;
    }

    /** One hour: hides what is there now and stops sending this app to the TV. */
    private boolean mute(String app) {
        Link.sp(service).edit().putLong("muted:" + app, System.currentTimeMillis() + 3600000L).apply();
        for (StatusBarNotification n : service.getActiveNotifications())
            if (n.getPackageName().equals(app) && !n.isOngoing()) service.snoozeNotification(n.getKey(), 3600000L);
        return true;
    }
}
