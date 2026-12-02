package com.example.ytlite;

import android.app.Activity;
import android.util.DisplayMetrics;

/**
 * Many cheap TV boxes report a wrong screen density (for example a 1080p screen at 160dpi),
 * which makes every dp/sp value tiny. We treat the long side of the screen as 960dp wide,
 * which is what a normal 720p/1080p Android TV reports, so text and buttons are always TV-sized.
 */
public final class UiScale {
    private UiScale() {
    }

    public static void apply(Activity a) {
        try {
            DisplayMetrics real = new DisplayMetrics();
            a.getWindowManager().getDefaultDisplay().getMetrics(real);
            int longSide = Math.max(real.widthPixels, real.heightPixels);
            if (longSide <= 0) {
                return;
            }
            float d = longSide / 960f;
            DisplayMetrics dm = a.getResources().getDisplayMetrics();
            dm.density = d;
            dm.scaledDensity = d;
            dm.densityDpi = Math.round(d * 160f);
        } catch (Exception ignored) {
            // Fall back to the system density.
        }
    }
}
