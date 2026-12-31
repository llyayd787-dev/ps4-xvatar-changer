package com.gathin.tvconnect;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.HashSet;
import java.util.Set;
import java.util.TreeMap;

/** Pairing, notification access and the list of apps to forward. Nothing is chosen by default. */
public class MainActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        pair(getIntent());
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        pair(i);
    }

    @Override protected void onResume() {
        super.onResume();
        draw();
    }

    private void pair(Intent i) {
        Uri u = i.getData();
        if (u == null || u.getQueryParameter("h") == null || u.getQueryParameter("k") == null) return;
        String host = u.getQueryParameter("h"), key = u.getQueryParameter("k");
        String asked = u.getQueryParameter("apps");
        i.setData(null);
        Set<String> wanted = new HashSet<>();
        StringBuilder names = new StringBuilder();
        for (String a : asked == null ? new String[0] : asked.split(",")) {
            try {
                names.append("\n• ").append(getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(a, 0)));
                wanted.add(a);
            } catch (PackageManager.NameNotFoundException notInstalled) { }
        }
        // a link could come from anywhere, so the user confirms the TV
        new android.app.AlertDialog.Builder(this).setMessage("الربط مع التلفاز " + host + "؟" + (wanted.isEmpty() ? "" : "\n\nوإرسال إشعارات:" + names))
                .setPositiveButton("ربط", (d, w) -> {
                    SharedPreferences sp = getSharedPreferences("c", 0);
                    Set<String> chosen = new HashSet<>(sp.getStringSet("apps", new HashSet<>()));
                    chosen.addAll(wanted);
                    sp.edit().putString("host", host).putString("key", key).putStringSet("apps", chosen).apply();
                    draw();
                }).setNegativeButton("إلغاء", null).show();
    }

    private void draw() {
        SharedPreferences sp = getSharedPreferences("c", 0);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(40, 80, 40, 80);
        TextView state = new TextView(this);
        String access = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        state.setText((sp.contains("host") ? "مربوط: " + sp.getString("host", "") : "امسح رمز QR الظاهر على التلفاز بكاميرا الهاتف")
                + (access != null && access.contains(getPackageName()) ? "\nإذن الإشعارات: مفعّل" : "\nإذن الإشعارات: غير مفعّل")
                + "\n\nاختر التطبيقات التي تُرسل إشعاراتها إلى التلفاز:");
        box.addView(state);
        Button allow = new Button(this);
        allow.setText("إذن الوصول للإشعارات");
        allow.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        box.addView(allow);
        PackageManager pm = getPackageManager();
        TreeMap<String, String> apps = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0))
            apps.put(r.loadLabel(pm) + "  (" + r.activityInfo.packageName + ")", r.activityInfo.packageName);
        for (java.util.Map.Entry<String, String> a : apps.entrySet()) {
            CheckBox c = new CheckBox(this);
            c.setText(a.getKey());
            c.setChecked(sp.getStringSet("apps", new HashSet<>()).contains(a.getValue()));
            c.setOnCheckedChangeListener((v, on) -> {
                Set<String> chosen = new HashSet<>(sp.getStringSet("apps", new HashSet<>()));
                if (on) chosen.add(a.getValue()); else chosen.remove(a.getValue());
                sp.edit().putStringSet("apps", chosen).apply();
            });
            box.addView(c);
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        setContentView(scroll);
    }
}
