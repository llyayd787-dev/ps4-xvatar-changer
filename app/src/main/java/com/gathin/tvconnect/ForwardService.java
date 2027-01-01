package com.gathin.tvconnect;

import android.app.Notification;
import android.content.SharedPreferences;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import org.json.JSONObject;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;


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
        if (n.getPackageName().equals(getPackageName()) || (x.flags & Notification.FLAG_GROUP_SUMMARY) != 0 || !sp.contains("host")
                || sp.getLong("muted:" + n.getPackageName(), 0) > System.currentTimeMillis()) return;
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
        JSONObject o = new JSONObject();
        try {
            o.put("app", app).put("appName", name).put("title", title).put("text", text).put("type", type)
                    .put("category", x.category == null ? "" : x.category).put("ongoing", String.valueOf(ongoing))
                    .put("progress", progress < 0 ? "" : String.valueOf(progress));
        } catch (org.json.JSONException impossible) { return; }
        String packageName = app, label = name;
        queue.execute(() -> {
            // the list is refreshed from the TV, so a newly installed pulse needs no action on the phone
            if (System.currentTimeMillis() - sp.getLong("synced", 0) > 60000) Link.sync(this);
            if (Link.wanted(this, packageName, label)) send(o);
        });
    }

    private final Remote remote = new Remote(this);

    @Override public void onListenerConnected() {
        remote.start();
        queue.execute(() -> Link.sync(this));
    }

    @Override public void onListenerDisconnected() { remote.stop(); }

    @Override public void onDestroy() {
        remote.stop();
        super.onDestroy();
    }

    private static String cut(CharSequence s, int max) {
        String v = s == null ? "" : s.toString();
        return v.length() > max ? v.substring(0, max) : v;
    }

    /** A few tries, so a TV that is waking up still gets it. */
    private void send(JSONObject message) {
        for (int i = 0; i < 6; i++) {
            try {
                if (Link.post(this, message, null) != 429) return;
            } catch (java.io.IOException retry) {
                // the TV is off or away, or its address changed
                if (i == 1) Link.find(this);
            } catch (Exception broken) {
                return;
            }
            try { Thread.sleep(i < 2 ? 1200 : 10000); } catch (InterruptedException stop) { return; }
        }
    }
}
