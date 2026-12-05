package com.example.ytlite;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Tiny thumbnail loader: memory LRU cache + HttpResponseCache on disk + RGB_565 decoding to save RAM. */
public final class ImageLoader {
    private static final int MAX_WIDTH = 480;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService POOL = Executors.newFixedThreadPool(3);
    private static final LruCache<String, Bitmap> CACHE;

    static {
        int bytes = (int) Math.min(Runtime.getRuntime().maxMemory() / 8, 12L * 1024 * 1024);
        CACHE = new LruCache<String, Bitmap>(Math.max(bytes, 2 * 1024 * 1024)) {
            @Override
            protected int sizeOf(String key, Bitmap value) {
                return value.getByteCount();
            }
        };
    }

    private ImageLoader() {
    }

    public static void load(final String url, final ImageView view) {
        view.setTag(url);
        view.setImageDrawable(null);
        if (url == null) {
            return;
        }
        Bitmap hit = CACHE.get(url);
        if (hit != null) {
            view.setImageBitmap(hit);
            return;
        }
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                if (!url.equals(view.getTag())) {
                    return; // view was recycled for another item before we even started
                }
                final Bitmap bmp = download(url);
                if (bmp == null) {
                    return;
                }
                CACHE.put(url, bmp);
                MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        if (url.equals(view.getTag())) {
                            view.setImageBitmap(bmp);
                        }
                    }
                });
            }
        });
    }

    private static Bitmap download(String url) {
        try {
            byte[] data = Http.getBytes(url, 1024 * 1024);
            if (data == null) {
                return null;
            }
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, o);
            int sample = 1;
            while (o.outWidth / (sample * 2) >= MAX_WIDTH) {
                sample *= 2;
            }
            o.inJustDecodeBounds = false;
            o.inSampleSize = sample;
            o.inPreferredConfig = Bitmap.Config.RGB_565;
            return BitmapFactory.decodeByteArray(data, 0, data.length, o);
        } catch (Throwable t) { // includes OutOfMemoryError on very small devices
            return null;
        }
    }
}
