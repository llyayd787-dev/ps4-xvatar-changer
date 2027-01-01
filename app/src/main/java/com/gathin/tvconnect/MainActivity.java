package com.gathin.tvconnect;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.animation.AlphaAnimation;
import android.view.animation.Animation;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/** Two steps only: allow notifications, link the TV. The TV's pulses decide which apps are read. */
public class MainActivity extends Activity {
    private static final int NONE = 0, LINKING = 1, LINKED = 2, FAILED = 3;
    private int linking = NONE;
    private String why = "";
    private boolean showingCrash;
    private ScrollView shown;

    private static final int BACK = 0xFF0B0E1A, CARD = 0xFF161B2E, SOFT = 0xFF9AA3C0, GOOD = 0xFF00D9A5, ACCENT = 0xFF6C5CFF;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(BACK);
        getWindow().setNavigationBarColor(BACK);
        String crash = getSharedPreferences("crash", 0).getString("last", null);
        if (crash != null) { showCrash(crash); return; }
        pair(getIntent());
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        if (!showingCrash) pair(i);
    }

    @Override protected void onResume() {
        super.onResume();
        if (showingCrash) return;
        draw();
        refresh();
    }

    /** The error of the last crash, ready to copy. */
    private void showCrash(String report) {
        showingCrash = true;
        LinearLayout page = column();
        page.setPadding(dp(20), dp(36), dp(20), dp(36));
        TextView copy = text("نسخ سبب الخطأ", 18, 0xFFFFFFFF, true);
        copy.setPadding(dp(20), dp(14), dp(20), dp(14));
        copy.setBackground(round(ACCENT, 16));
        copy.setOnClickListener(v -> {
            ((android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE))
                    .setPrimaryClip(android.content.ClipData.newPlainText("crash", report));
            copy.setText("تم النسخ");
        });
        page.addView(copy);
        TextView go = text("متابعة إلى التطبيق", 16, SOFT, false);
        go.setPadding(dp(20), dp(14), dp(20), dp(14));
        go.setOnClickListener(v -> {
            getSharedPreferences("crash", 0).edit().clear().commit();
            recreate();
        });
        page.addView(go);
        TextView body = text(report, 12, 0xFFFFFFFF, false);
        body.setTextIsSelectable(true);
        body.setTextDirection(View.TEXT_DIRECTION_LTR);
        page.addView(body);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BACK);
        scroll.setFitsSystemWindows(true);
        scroll.addView(page);
        setContentView(scroll);
    }

    private void refresh() {
        if (!Link.sp(this).contains("host") || linking == LINKING) return;
        new Thread(() -> {
            boolean ok = Link.sync(this) || Link.find(this);
            runOnUiThread(() -> {
                Link.sp(this).edit().putBoolean("reached", ok).apply();
                if (ok && linking == FAILED) linking = NONE;   // the failure is old news
                if (!isFinishing()) draw();
            });
        }).start();
    }

    private void pair(Intent i) {
        Uri u = i.getData();
        if (u == null || u.getQueryParameter("h") == null || u.getQueryParameter("k") == null) return;
        String host = u.getQueryParameter("h"), key = u.getQueryParameter("k");
        i.setData(null);
        // a link could come from anywhere, so the user confirms the TV
        new android.app.AlertDialog.Builder(this).setMessage("الربط مع التلفاز " + host + "؟")
                .setPositiveButton("ربط", (d, w) -> {
                    Link.sp(this).edit().clear().putString("host", host).putString("key", key).apply();
                    connect();
                }).setNegativeButton("إلغاء", null).show();
    }

    private void connect() {
        if (linking == LINKING) return;
        linking = LINKING;
        draw();
        new Thread(() -> {
            int code = Link.link(this);
            for (int i = 0; code == -1 && i < 2; i++) {   // a busy Wi-Fi or a TV just waking up
                try { Thread.sleep(2000); } catch (InterruptedException ignored) { }
                code = Link.link(this);
            }
            int result = code;
            try { Thread.sleep(900); } catch (InterruptedException ignored) { }   // long enough to read
            runOnUiThread(() -> {
                linking = result == 200 ? LINKED : FAILED;
                why = result == 409 ? "اضبط الساعة تلقائياً في الهاتف والتلفاز."
                        : result == 403 ? "الرمز قديم. امسح الرمز الظاهر على التلفاز من جديد."
                        : "تأكد أن الهاتف والتلفاز على نفس الشبكة، ونافذة الربط مفتوحة.";
                Link.sp(this).edit().putBoolean("reached", result == 200).apply();
                if (!isFinishing()) draw();
            });
        }).start();
    }

    private void draw() {
        String access = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        boolean allowed = access != null && access.contains(getPackageName() + "/");
        boolean linked = Link.sp(this).contains("host"), reached = Link.sp(this).getBoolean("reached", false);
        List<String> apps = Link.list(this, "apps"), pulses = Link.list(this, "pulses");
        LinearLayout page = column();
        page.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        page.setPadding(dp(20), dp(36), dp(20), dp(36));

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.mipmap.ic_launcher);
        page.addView(logo, new LinearLayout.LayoutParams(dp(96), dp(96)));
        center(page, text("My TV Connect", 26, 0xFFFFFFFF, true));
        TextView state = text(allowed && linked && reached ? "●  متصل بالتلفاز" : "●  غير جاهز بعد", 15,
                allowed && linked && reached ? GOOD : 0xFFFFB020, false);
        center(page, state);
        if (allowed && linked && reached) {
            Animation beat = new AlphaAnimation(1f, .35f);
            beat.setDuration(900);
            beat.setRepeatMode(Animation.REVERSE);
            beat.setRepeatCount(Animation.INFINITE);
            state.startAnimation(beat);
        }

        if (linking != NONE) {
            LinearLayout card = card(page);
            card.addView(text(linking == LINKING ? "جاري ربط الهاتف…" : linking == LINKED ? "✓ تم ربط الهاتف" : "✕ فشل ربط الهاتف", 20,
                    linking == LINKING ? 0xFFFFFFFF : linking == LINKED ? GOOD : 0xFFFF453A, true));
            if (linking == LINKING) card.addView(new android.widget.ProgressBar(this));
            if (linking == FAILED) {
                card.addView(text(why + "\nاضغط هنا لإعادة المحاولة.", 14, SOFT, false));
                card.setOnClickListener(v -> connect());
            }
        }

        step(page, "١", "إذن الإشعارات", allowed ? "مفعّل" : "اضغط للتفعيل", allowed,
                () -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        if (!allowed && android.os.Build.VERSION.SDK_INT >= 33) unlockHelp(page);
        step(page, "٢", "ربط التلفاز", linked ? (reached ? "مربوط" : "لا يمكن الوصول للتلفاز. اضغط للمحاولة")
                : "امسح رمز QR الظاهر على التلفاز بكاميرا الهاتف", linked && reached, () -> { if (linked && !reached) connect(); else refresh(); });
        if (allowed && linked) {
            boolean over = Settings.canDrawOverlays(this);
            step(page, "٣", "فتح التطبيقات من التلفاز", over ? "مفعّل" : "اسمح بالظهور فوق التطبيقات", over,
                    () -> startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.fromParts("package", getPackageName(), null))));
            boolean calls = checkSelfPermission(android.Manifest.permission.ANSWER_PHONE_CALLS) == PackageManager.PERMISSION_GRANTED;
            step(page, "٤", "الرد على المكالمات من التلفاز", calls ? "مفعّل" : "اضغط للسماح. يبقى الصوت على الهاتف", calls,
                    () -> requestPermissions(new String[]{android.Manifest.permission.ANSWER_PHONE_CALLS}, 1));
        }
        if (allowed && linked) options(page);
        if (linked && reached && pulses.isEmpty()) {
            card(page).addView(text("لا توجد نبضة تستخدم الهاتف بعد. فعّل واحدة على التلفاز واسمح لها بالاتصال.", 14, 0xFFFFB020, false));
        }

        if (linked && !pulses.isEmpty()) {
            LinearLayout card = card(page);
            card.addView(text("ما تقرأه نبضاتك", 17, 0xFFFFFFFF, true));
            card.addView(text(android.text.TextUtils.join("، ", pulses), 13, SOFT, false));
            PackageManager pm = getPackageManager();
            for (String a : apps) {
                String name = a.equals("*") ? "كل التطبيقات" : a;
                Drawable icon = null;
                try {
                    name = pm.getApplicationLabel(pm.getApplicationInfo(a, 0)).toString();
                    icon = pm.getApplicationIcon(a);
                } catch (PackageManager.NameNotFoundException notInstalled) { }
                TextView line = text(name, 15, 0xFFFFFFFF, false);
                if (icon != null) {
                    icon.setBounds(0, 0, dp(28), dp(28));
                    line.setCompoundDrawablesRelative(icon, null, null, null);
                    line.setCompoundDrawablePadding(dp(10));
                }
                line.setPadding(0, dp(10), 0, 0);
                card.addView(line);
            }
            card.addView(text("تحددها النبضات، وتُدار من صلاحياتها في التلفاز.", 12, SOFT, false));
        }
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BACK);
        scroll.setFillViewport(true);
        scroll.setFitsSystemWindows(true);
        scroll.addView(page);
        int y = shown == null ? 0 : shown.getScrollY();   // redrawing keeps the reader's place
        shown = scroll;
        setContentView(scroll);
        if (y > 0) scroll.post(() -> scroll.scrollTo(0, y));
    }

    /** A test card for the TV, a pause, and silence while the phone is in the hand. */
    private void options(LinearLayout page) {
        android.content.SharedPreferences sp = Link.sp(this);
        step(page, "▶", "أرسل إشعاراً تجريبياً", "يظهر على التلفاز خلال ثوانٍ", false, this::test);
        long until = sp.getLong("paused", 0);
        boolean paused = until > System.currentTimeMillis();
        step(page, "⏸", "إيقاف مؤقت لساعة", paused ? "متوقف حتى " + android.text.format.DateFormat.getTimeFormat(this).format(new java.util.Date(until))
                + ". اضغط للاستئناف" : "لا يصل شيء إلى التلفاز أثناءه", paused, () -> {
            sp.edit().putLong("paused", paused ? 0 : System.currentTimeMillis() + 3600000L).apply();
            draw();
        });
        boolean away = sp.getBoolean("away_only", false);
        step(page, "☾", "فقط عندما لا أستخدم الهاتف", away ? "مفعّل. المكالمات تصل دائماً" : "اضغط للتفعيل", away, () -> {
            sp.edit().putBoolean("away_only", !away).apply();
            draw();
        });
    }

    private void test() {
        new Thread(() -> {
            int code;
            try {
                code = Link.post(this, new org.json.JSONObject().put("type", "notification").put("app", getPackageName())
                        .put("appName", "My TV Connect").put("title", "إشعار تجريبي").put("text", "الربط يعمل، وإشعاراتك ستظهر هنا.")
                        .put("category", "msg").put("key", "test").put("icon", ForwardService.icon(this, getPackageName())), null);
            } catch (Exception unreachable) {
                code = -1;
            }
            String said = code == 200 ? "أُرسل إلى التلفاز" : "لم يصل. تأكد أن التلفاز يعمل وعلى نفس الشبكة";
            runOnUiThread(() -> android.widget.Toast.makeText(this, said, android.widget.Toast.LENGTH_SHORT).show());
        }).start();
    }

    /** Android blocks notification access for apps installed outside the store until the user lifts it. */
    private void unlockHelp(LinearLayout page) {
        LinearLayout card = card(page);
        card.setGravity(Gravity.START);
        card.addView(text("🔒  الإذن مقفل أو رمادي؟", 17, 0xFFFFB020, true));
        card.addView(text("يقيّد النظام أحياناً التطبيقات المثبتة من خارج المتجر. فك القيد مرة واحدة:", 13, SOFT, false));
        String[] steps = {
                "١. اضغط «إذن الإشعارات» أعلاه وحاول تفعيله، حتى تظهر رسالة التقييد. هذه الخطوة ضرورية.",
                "٢. ارجع إلى هنا واضغط «فتح إعدادات التطبيق».",
                "٣. اضغط النقاط الثلاث ⋮ في زاوية الشاشة، ثم «السماح بالإعدادات المقيّدة».",
                "٤. ارجع واضغط «إذن الإشعارات» وفعّله."};
        for (String line : steps) {
            TextView t = text(line, 14, 0xFFFFFFFF, false);
            t.setPadding(0, dp(10), 0, 0);
            card.addView(t);
        }
        TextView open = text("فتح إعدادات التطبيق", 15, 0xFFFFFFFF, true);
        open.setGravity(Gravity.CENTER);
        open.setPadding(0, dp(12), 0, dp(12));
        open.setBackground(round(ACCENT, 16));
        open.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", getPackageName(), null))));
        LinearLayout.LayoutParams at = new LinearLayout.LayoutParams(-1, -2);
        at.topMargin = dp(14);
        card.addView(open, at);
    }

    private void step(LinearLayout page, String number, String title, String detail, boolean done, Runnable tap) {
        LinearLayout card = card(page);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        TextView dot = text(done ? "✓" : number, 18, 0xFFFFFFFF, true);
        dot.setGravity(Gravity.CENTER);
        dot.setBackground(round(done ? GOOD : ACCENT, 99));
        card.addView(dot, new LinearLayout.LayoutParams(dp(40), dp(40)));
        LinearLayout words = column();
        words.setPadding(dp(14), 0, dp(14), 0);
        words.addView(text(title, 17, 0xFFFFFFFF, true));
        words.addView(text(detail, 13, SOFT, false));
        card.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
        card.setOnClickListener(v -> tap.run());
    }

    private LinearLayout card(LinearLayout page) {
        LinearLayout card = column();
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.setBackground(round(CARD, 22));
        LinearLayout.LayoutParams at = new LinearLayout.LayoutParams(-1, -2);
        at.topMargin = dp(14);
        page.addView(card, at);
        return card;
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setGravity(Gravity.CENTER_HORIZONTAL);
        return l;
    }

    private void center(LinearLayout page, TextView t) {
        t.setPadding(0, dp(8), 0, 0);
        page.addView(t, new LinearLayout.LayoutParams(-2, -2));
    }

    private TextView text(String s, int size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radius));
        return g;
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
