package com.example.ytlite;

import android.app.Application;
import android.content.Context;
import android.net.http.HttpResponseCache;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Application class: thread pool for network work, TLS 1.2 on old Android, on-disk cache for thumbnails. */
public class LiteApp extends Application {
    private static LiteApp instance;
    public final ExecutorService io = Executors.newFixedThreadPool(2);

    public static LiteApp get() {
        return instance;
    }

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        android.support.multidex.MultiDex.install(this);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        Http.installDefaultTls();
        try {
            HttpResponseCache.install(new File(getCacheDir(), "http"), 24L * 1024 * 1024);
        } catch (Exception ignored) {
        }
    }
}
