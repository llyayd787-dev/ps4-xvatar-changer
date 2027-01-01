package com.gathin.tvconnect;

import android.app.Application;
import android.content.Context;
import android.os.Build;
import android.util.Log;

/** Keeps the last crash, so the next launch can show it. */
public class App extends Application {
    @Override protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try {
                String report = "My TV Connect " + base.getPackageManager().getPackageInfo(base.getPackageName(), 0).versionName
                        + "\nAndroid " + Build.VERSION.RELEASE + " (" + Build.VERSION.SDK_INT + ")"
                        + "\n" + Build.MANUFACTURER + " " + Build.MODEL + "\n\n" + Log.getStackTraceString(error);
                base.getSharedPreferences("crash", 0).edit().putString("last", report).commit();
            } catch (Throwable ignored) { }
            if (previous != null) previous.uncaughtException(thread, error);
        });
    }
}
