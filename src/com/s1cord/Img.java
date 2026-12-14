package com.s1cord;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.net.ssl.HttpsURLConnection;

/** Small async image loader with an in-memory LRU cache sized for 256MB+ RAM devices. */
public class Img {
    private static final int CACHE_BYTES = (int) Math.min(3 * 1024 * 1024L,
            Math.max(1024 * 1024L, Runtime.getRuntime().maxMemory() / 10));
    private static final LruCache<String, Bitmap> CACHE = new LruCache<String, Bitmap>(CACHE_BYTES) {
        protected int sizeOf(String k, Bitmap b) {
            return b.getRowBytes() * b.getHeight();
        }
    };
    private static final ExecutorService EX = Executors.newFixedThreadPool(2);

    public static void load(final ImageView v, final String url, final int maxPx) {
        v.setTag(url);
        if (url == null) {
            v.setImageDrawable(null);
            return;
        }
        Bitmap b = CACHE.get(url);
        if (b != null) {
            v.setImageBitmap(b);
            return;
        }
        v.setImageDrawable(null);
        EX.execute(new Runnable() {
            public void run() {
                try {
                    HttpsURLConnection c = Api.open(url);
                    InputStream in = c.getInputStream();
                    byte[] data = Api.readAll(in);
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inJustDecodeBounds = true;
                    BitmapFactory.decodeByteArray(data, 0, data.length, o);
                    int s = 1;
                    while (o.outWidth / (s * 2) >= maxPx && o.outHeight / (s * 2) >= maxPx) s *= 2;
                    o = new BitmapFactory.Options();
                    o.inSampleSize = s;
                    o.inPreferredConfig = Bitmap.Config.RGB_565;
                    final Bitmap bm = BitmapFactory.decodeByteArray(data, 0, data.length, o);
                    if (bm == null) return;
                    CACHE.put(url, bm);
                    Bg.post(new Runnable() {
                        public void run() {
                            if (url.equals(v.getTag())) v.setImageBitmap(bm);
                        }
                    });
                } catch (Exception ignored) {
                }
            }
        });
    }
}
