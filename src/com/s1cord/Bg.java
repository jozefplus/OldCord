package com.s1cord;

import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Tiny background-job helper. */
public class Bg {
    private static final ExecutorService EX = Executors.newFixedThreadPool(3);
    private static final Handler H = new Handler(Looper.getMainLooper());

    public interface Job<T> {
        T run() throws Exception;
    }

    public interface Done<T> {
        void ok(T result);

        void fail(Exception e);
    }

    public static <T> void go(final Job<T> job, final Done<T> done) {
        EX.execute(new Runnable() {
            public void run() {
                try {
                    final T r = job.run();
                    H.post(new Runnable() {
                        public void run() {
                            done.ok(r);
                        }
                    });
                } catch (final Exception e) {
                    H.post(new Runnable() {
                        public void run() {
                            done.fail(e);
                        }
                    });
                }
            }
        });
    }

    public static void post(Runnable r) {
        H.post(r);
    }

    public static void postDelayed(Runnable r, long ms) {
        H.postDelayed(r, ms);
    }

    public static void cancel(Runnable r) {
        H.removeCallbacks(r);
    }
}
