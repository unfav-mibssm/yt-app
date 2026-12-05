package com.example.ytlite;

import android.app.Activity;
import android.content.res.Configuration;
import android.os.Bundle;

/** Normalises UI scale so the layouts (designed for a 960dp-wide screen) look right on any TV. */
public class BaseActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        UiScale.apply(this);
        super.onCreate(savedInstanceState);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        UiScale.apply(this);
    }
}
