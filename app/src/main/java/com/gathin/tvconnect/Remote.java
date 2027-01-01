package com.gathin.tvconnect;

import android.Manifest;
import android.app.ActivityOptions;
import android.app.Notification;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;
import android.os.Parcelable;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.telecom.TelecomManager;

import java.io.InputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Locale;

/**
 * The buttons of the TV's pulse: POST /answer, /decline, /open or /mute with "app=package".
 * Only the linked TV's address is answered, and only these four things can be asked.
 */
final class Remote {
    private final NotificationListenerService service;
    private ServerSocket server;
    private NsdManager.RegistrationListener advert;

    Remote(NotificationListenerService service) { this.service = service; }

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
        NsdServiceInfo info = new NsdServiceInfo();
        info.setServiceName("MyTV Phone " + Build.MODEL);
        info.setServiceType("_mytvphone._tcp");
        info.setPort(mine.getLocalPort());
        advert = new NsdManager.RegistrationListener() {
            @Override public void onServiceRegistered(NsdServiceInfo s) { }
            @Override public void onRegistrationFailed(NsdServiceInfo s, int e) { }
            @Override public void onServiceUnregistered(NsdServiceInfo s) { }
            @Override public void onUnregistrationFailed(NsdServiceInfo s, int e) { }
        };
        try {
            ((NsdManager) service.getSystemService(Context.NSD_SERVICE)).registerService(info, NsdManager.PROTOCOL_DNS_SD, advert);
        } catch (RuntimeException e) {
            advert = null;
        }
    }

    synchronized void stop() {
        if (advert != null) try {
            ((NsdManager) service.getSystemService(Context.NSD_SERVICE)).unregisterService(advert);
        } catch (RuntimeException ignored) { }
        advert = null;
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
        String host = Link.sp(service).getString("host", "");
        if (!host.startsWith(s.getInetAddress().getHostAddress() + ":")) return;
        InputStream in = s.getInputStream();
        String[] request = line(in).split(" ");
        int length = 0;
        for (int i = 0; i < 40; i++) {
            String header = line(in);
            if (header.isEmpty()) break;
            if (header.toLowerCase(Locale.US).startsWith("content-length:")) length = Integer.parseInt(header.substring(15).trim());
        }
        byte[] body = new byte[Math.max(0, Math.min(length, 500))];
        for (int n = 0; n < body.length; ) {
            int got = in.read(body, n, body.length - n);
            if (got < 0) break;
            n += got;
        }
        String text = new String(body, "UTF-8").trim();
        boolean ok = request.length > 1 && request[0].equals("POST") && text.startsWith("app=")
                && text.substring(4).matches("[A-Za-z0-9_.]{2,150}") && run(request[1], text.substring(4));
        s.getOutputStream().write(("HTTP/1.1 " + (ok ? "200 OK" : "404 Not Found") + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").getBytes("UTF-8"));
    }

    private boolean run(String what, String app) {
        try {
            switch (what) {
                case "/answer": return call(app, true);
                case "/decline": return call(app, false);
                case "/open": return open(app);
                case "/mute": return mute(app);
                default: return false;
            }
        } catch (Exception failed) {
            return false;
        }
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
