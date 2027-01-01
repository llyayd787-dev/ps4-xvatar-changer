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
        if (sp.getInt("tv", 1) >= 2) try {   // an older TV refuses a message this large
            o.put("key", n.getKey()).put("port", remote.port());
            if (!type.equals("removed")) {
                java.util.List<Notification.Action> buttons = Remote.buttons(x);
                for (int i = 0; i < buttons.size() && i < 3; i++) o.put("action" + (i + 1), cut(buttons.get(i).title, 30));
                if (Remote.replyBox(x) != null) o.put("canReply", "1");
                o.put("icon", icon(app));
            }
        } catch (org.json.JSONException ignored) { }
        boolean gone = type.equals("removed");
        queue.execute(() -> {
            // the list is refreshed from the TV, so a newly installed pulse needs no action on the phone
            if (System.currentTimeMillis() - sp.getLong("synced", 0) > 60000) Link.sync(this);
            if (Link.wanted(this, packageName, label)) send(o, gone);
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

    private final java.util.Map<String, String> icons = new java.util.HashMap<>();

    /** The app's own icon as a small PNG. */
    private String icon(String app) {
        String saved = icons.get(app);
        if (saved != null) return saved;
        try {
            android.graphics.drawable.Drawable d = getPackageManager().getApplicationIcon(app);
            android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(72, 72, android.graphics.Bitmap.Config.ARGB_8888);
            d.setBounds(0, 0, 72, 72);
            d.draw(new android.graphics.Canvas(b));
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out);
            saved = android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP);
        } catch (Exception none) {
            saved = "";
        }
        if (saved.length() > 24000) saved = "";
        icons.put(app, saved);
        return saved;
    }

    /** A few quick tries, so a TV that is waking up still gets it without holding up the next ones. */
    private void send(JSONObject message, boolean once) {
        long[] waits = {300, 900, 2500, 5000};
        for (int i = 0; i <= waits.length; i++) {
            try {
                if (Link.post(this, message, null) != 429 || once) return;
            } catch (java.io.IOException retry) {
                // the TV is off or away, or its address changed
                if (once) return;
                if (i == 1) Link.find(this);
            } catch (Exception broken) {
                return;
            }
            if (i == waits.length || queue.getQueue().size() > 0 && i > 1) return;   // newer ones are waiting
            try { Thread.sleep(waits[i]); } catch (InterruptedException stop) { return; }
        }
    }
}
