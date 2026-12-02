package com.example.ytlite;

import android.app.Application;
import android.net.http.HttpResponseCache;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Application class: one small thread pool for API calls and an on-disk HTTP cache for thumbnails. */
public class LiteApp extends Application {
    private static LiteApp instance;
    /** Background pool for API requests (images use their own pool). */
    public final ExecutorService io = Executors.newFixedThreadPool(2);

    public static LiteApp get() {
        return instance;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        try {
            HttpResponseCache.install(new File(getCacheDir(), "http"), 24L * 1024 * 1024);
        } catch (Exception ignored) {
            // Caching is an optimisation only.
        }
    }
}
