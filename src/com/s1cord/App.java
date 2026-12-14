package com.s1cord;

import android.app.Application;
import android.content.SharedPreferences;

public class App extends Application {
    public static App inst;
    public VoiceClient voice;

    public void onCreate() {
        super.onCreate();
        inst = this;
        final Thread.UncaughtExceptionHandler old = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            public void uncaughtException(Thread t, Throwable e) {
                try {
                    java.io.PrintWriter w = new java.io.PrintWriter(new java.io.File(getFilesDir(), "crash.txt"));
                    e.printStackTrace(w);
                    w.close();
                } catch (Exception ignored) {
                }
                if (old != null) old.uncaughtException(t, e);
            }
        });
        Api.token = prefs().getString("token", null);
        new Thread(new Runnable() {
            public void run() {
                Tls.init(App.this);
            }
        }).start();
    }

    public SharedPreferences prefs() {
        return getSharedPreferences("s1cord", MODE_PRIVATE);
    }

    public static synchronized void log(String msg) {
        if (inst == null) return;
        try {
            java.io.FileWriter fw = new java.io.FileWriter(
                    new java.io.File(inst.getFilesDir(), "voice.log"), true);
            fw.write(System.currentTimeMillis() + " " + msg + "\n");
            fw.close();
        } catch (Exception ignored) {
        }
    }
}
