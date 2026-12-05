package com.example.ytlite;

import android.content.Context;

import java.util.Locale;

public final class Config {
    private static final String PREFS = "litetube";
    private static final String KEY_QUALITY = "quality";
    private static final String KEY_CC = "cc_lang";

    private Config() {
    }

    /** Last chosen video height (default 480: safe for a 512 MB TV). */
    public static int quality(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_QUALITY, 480);
    }

    public static void setQuality(Context c, int h) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_QUALITY, h).commit();
    }

    /** Last chosen caption language tag, or "" for off. */
    public static String ccLang(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_CC, "");
    }

    public static void setCcLang(Context c, String tag) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_CC, tag == null ? "" : tag).commit();
    }

    public static String region() {
        String r = Locale.getDefault().getCountry();
        return (r != null && r.length() == 2) ? r.toUpperCase(Locale.US) : "US";
    }
}
