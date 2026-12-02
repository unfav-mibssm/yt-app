package com.example.ytlite;

import android.content.Context;

import java.util.Locale;

public final class Config {
    private static final String PREFS = "litetube";
    private static final String KEY_API = "api_key";

    /**
     * Identifies this app to YouTube's embedded player. YouTube requires embedded players to send a
     * valid HTTPS referrer; the WebView page is loaded with this as its base URL.
     */
    public static final String EMBED_ORIGIN = "https://litetube.tv.app";

    private Config() {
    }

    /** Key typed into the app wins over the key compiled into the APK. */
    public static String apiKey(Context c) {
        String k = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_API, "");
        if (k == null || k.trim().length() == 0) {
            k = BuildConfig.YOUTUBE_API_KEY;
        }
        return k == null ? "" : k.trim();
    }

    public static void setApiKey(Context c, String key) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_API, key == null ? "" : key.trim()).commit();
    }

    public static String region() {
        String r = Locale.getDefault().getCountry();
        return (r != null && r.length() == 2) ? r.toUpperCase(Locale.US) : "US";
    }
}
