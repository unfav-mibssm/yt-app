package com.example.ytlite;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.SslErrorHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Plays a video (or a list of Shorts) with YouTube's official embedded IFrame player inside a WebView.
 * The web player's own controls are turned off; we draw TV-friendly controls natively and drive the
 * player through the IFrame API (see assets/player.html).
 */
public class PlayerActivity extends BaseActivity {
    private static final String X_IDS = "ids";
    private static final String X_TITLES = "titles";
    private static final String X_INDEX = "index";
    private static final String X_SHORTS = "shorts";
    private static final Pattern VIDEO_ID = Pattern.compile("[A-Za-z0-9_-]{11}");
    private static final long HIDE_DELAY_MS = 4000;
    private static final long START_TIMEOUT_MS = 30000;

    public static void start(Context c, String[] ids, String[] titles, int index, boolean shorts) {
        Intent i = new Intent(c, PlayerActivity.class);
        i.putExtra(X_IDS, ids);
        i.putExtra(X_TITLES, titles);
        i.putExtra(X_INDEX, index);
        i.putExtra(X_SHORTS, shorts);
        c.startActivity(i);
    }

    private final Handler ui = new Handler(Looper.getMainLooper());

    private String[] ids;
    private String[] titles;
    private int index;
    private boolean shorts;

    private WebView web;
    private View controls, loadingView;
    private TextView titleView, timeCur, timeTotal, errorText;
    private SeekBar seek;
    private IconButton btnRew, btnPlay, btnFwd, btnCc, btnBack, pauseIndicator;

    private boolean ready, playing, ended, started, seeking, dialogOpen, errorShown, errorCanOpen;
    private boolean navMode; // true while the user is moving focus around the controls
    private double cur, dur, pendingSeek;
    private int failStreak;
    private int swallowKey = -1;

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        Intent in = getIntent();
        ids = in.getStringArrayExtra(X_IDS);
        titles = in.getStringArrayExtra(X_TITLES);
        index = in.getIntExtra(X_INDEX, 0);
        shorts = in.getBooleanExtra(X_SHORTS, false);
        if (ids == null || ids.length == 0 || index < 0 || index >= ids.length) {
            finish();
            return;
        }
        if (titles == null || titles.length != ids.length) {
            titles = new String[ids.length];
            for (int i = 0; i < titles.length; i++) titles[i] = "";
        }

        setContentView(R.layout.activity_player);
        web = (WebView) findViewById(R.id.webview);
        controls = findViewById(R.id.controls);
        loadingView = findViewById(R.id.loading);
        titleView = (TextView) findViewById(R.id.video_title);
        timeCur = (TextView) findViewById(R.id.time_cur);
        timeTotal = (TextView) findViewById(R.id.time_total);
        errorText = (TextView) findViewById(R.id.error_text);
        seek = (SeekBar) findViewById(R.id.seek);
        btnRew = (IconButton) findViewById(R.id.btn_rew);
        btnPlay = (IconButton) findViewById(R.id.btn_play);
        btnFwd = (IconButton) findViewById(R.id.btn_fwd);
        btnCc = (IconButton) findViewById(R.id.btn_cc);
        btnBack = (IconButton) findViewById(R.id.btn_back);
        pauseIndicator = (IconButton) findViewById(R.id.pause_indicator);

        setupControls();
        if (shorts) {
            configureShorts();
        }
        setupWebView();
        updateTitle();
        loadVideoPage(ids[index]);
        showControls(false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) web.onResume();
    }

    @Override
    protected void onPause() {
        if (web != null) {
            js("cmdPause()");
            web.onPause();
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        if (web != null) {
            try {
                ViewGroup parent = (ViewGroup) web.getParent();
                if (parent != null) parent.removeView(web);
                web.removeJavascriptInterface("Android");
                web.stopLoading();
                web.destroy();
            } catch (Throwable ignored) {
            }
            web = null;
        }
        super.onDestroy();
    }

    // ------------------------------------------------------------------ setup

    private void setupControls() {
        btnPlay.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                togglePlayPause();
                restartHide();
            }
        });
        btnRew.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                seekBy(-10);
                restartHide();
            }
        });
        btnFwd.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                seekBy(10);
                restartHide();
            }
        });
        btnCc.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                requestCaptionTracks();
            }
        });
        btnBack.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (!fromUser || dur <= 0) return;
                seeking = true;
                pendingSeek = progress / 1000.0 * dur;
                timeCur.setText(format(pendingSeek));
                ui.removeCallbacks(commitSeek);
                ui.postDelayed(commitSeek, 600);
                restartHide();
            }

            @Override
            public void onStartTrackingTouch(SeekBar sb) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
            }
        });
        updatePlayIcon();
    }

    private void configureShorts() {
        // Vertical 9:16 player in the middle of the screen.
        DisplayMetrics dm = new DisplayMetrics();
        getWindowManager().getDefaultDisplay().getMetrics(dm);
        int h = Math.min(dm.widthPixels, dm.heightPixels);
        int w = Math.round(h * 9f / 16f);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER_HORIZONTAL);
        web.setLayoutParams(lp);
        btnRew.setVisibility(View.GONE);
        btnFwd.setVisibility(View.GONE);
        btnCc.setVisibility(View.GONE);
        seek.setFocusable(false);
        Toast.makeText(this, "UP = previous Short, DOWN = next Short", Toast.LENGTH_LONG).show();
    }

    private void setupWebView() {
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        web.setFocusable(false);
        web.setFocusableInTouchMode(false);
        web.setBackgroundColor(0xFF000000);
        web.setVerticalScrollBarEnabled(false);
        web.setHorizontalScrollBarEnabled(false);
        web.addJavascriptInterface(new Bridge(), "Android");

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public Bitmap getDefaultVideoPoster() {
                // Avoids a null-poster crash in the old KitKat WebView.
                return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                // Keep the user inside the player: only YouTube/Google hosts may load.
                return !isAllowedHost(url);
            }

            @Override
            public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
                handler.cancel();
                if (!ready) {
                    showError("Secure connection to YouTube failed.\nCheck that the TV's date and time are correct.", true);
                }
            }

            @Override
            public void onReceivedError(WebView view, int errorCode, String description, String failingUrl) {
                if (!ready && failingUrl != null && failingUrl.contains("youtube")
                        && (errorCode == WebViewClient.ERROR_HOST_LOOKUP
                        || errorCode == WebViewClient.ERROR_CONNECT
                        || errorCode == WebViewClient.ERROR_TIMEOUT)) {
                    showError(messageFor(-1), true);
                }
            }
        });
    }

    private static boolean isAllowedHost(String url) {
        if (url == null) return false;
        String u = url.toLowerCase(Locale.US);
        return u.startsWith("about:") || u.startsWith("data:")
                || u.startsWith("https://www.youtube.com/") || u.startsWith("https://www.youtube-nocookie.com/")
                || u.startsWith("https://accounts.google.com/") || u.contains(".google.com/")
                || u.contains(".ytimg.com/") || u.contains(".gstatic.com/") || u.contains(".googlevideo.com/");
    }

    private void loadVideoPage(String id) {
        if (!VIDEO_ID.matcher(id).matches()) {
            showError("This video link is not valid.", false);
            return;
        }
        String html;
        try {
            html = readAsset("player.html").replace("__VIDEO_ID__", id).replace("__ORIGIN__", Config.EMBED_ORIGIN);
        } catch (IOException e) {
            showError("Internal error: player page missing.", false);
            return;
        }
        ready = false;
        started = false;
        errorShown = false;
        showLoading();
        web.loadDataWithBaseURL(Config.EMBED_ORIGIN + "/", html, "text/html", "UTF-8", null);
        armStartTimeout();
    }

    private String readAsset(String name) throws IOException {
        InputStream in = getAssets().open(name);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            return new String(out.toByteArray(), "UTF-8");
        } finally {
            in.close();
        }
    }

    // ------------------------------------------------------------------ JS bridge (called from a WebView thread)

    public final class Bridge {
        @JavascriptInterface
        public void onReady() {
            ui.post(new Runnable() {
                @Override
                public void run() {
                    ready = true;
                }
            });
        }

        @JavascriptInterface
        public void onState(final int state) {
            ui.post(new Runnable() {
                @Override
                public void run() {
                    onStateChanged(state);
                }
            });
        }

        @JavascriptInterface
        public void onTime(final double c, final double d) {
            ui.post(new Runnable() {
                @Override
                public void run() {
                    cur = c;
                    if (d > 0 && Math.abs(d - dur) > 0.5) {
                        dur = d;
                        seek.setKeyProgressIncrement(Math.max(1, (int) Math.round(10.0 / dur * 1000.0)));
                    }
                    updateSeekUi();
                }
            });
        }

        @JavascriptInterface
        public void onError(final int code) {
            ui.post(new Runnable() {
                @Override
                public void run() {
                    onPlayerError(code);
                }
            });
        }

        @JavascriptInterface
        public void onTracks(final String json) {
            ui.post(new Runnable() {
                @Override
                public void run() {
                    showCaptionDialog(json);
                }
            });
        }
    }

    private void js(String code) {
        if (web == null) return;
        try {
            web.evaluateJavascript(code, null);
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------------ player state

    private void onStateChanged(int s) {
        if (web == null || errorShown) return;
        switch (s) {
            case 1: // playing
                started = true;
                failStreak = 0;
                ui.removeCallbacks(startTimeout);
                playing = true;
                ended = false;
                hideLoading();
                pauseIndicator.setVisibility(View.GONE);
                updatePlayIcon();
                break;
            case 2: // paused
                playing = false;
                hideLoading();
                updatePlayIcon();
                if (controls.getVisibility() != View.VISIBLE) {
                    pauseIndicator.setVisibility(View.VISIBLE);
                }
                break;
            case 3: // buffering
                showLoading();
                break;
            case 0: // ended
                playing = false;
                ended = true;
                updatePlayIcon();
                if (shorts) {
                    nextShort(true);
                } else {
                    showControls(true);
                }
                break;
            case 5: // cued: autoplay was not honoured, start it ourselves
                js("cmdPlay()");
                break;
            default:
                break;
        }
    }

    private void onPlayerError(int code) {
        ui.removeCallbacks(startTimeout);
        boolean unavailable = code == 100 || code == 101 || code == 150 || code == 152 || code == 153 || code == 2;
        if (shorts && unavailable && failStreak < 3 && index + 1 < ids.length) {
            failStreak++;
            Toast.makeText(this, "That Short can't be played here, skipping.", Toast.LENGTH_SHORT).show();
            changeShort(index + 1);
            return;
        }
        showError(messageFor(code), true);
    }

    private static String messageFor(int code) {
        switch (code) {
            case 2:
                return "This video link is not valid.";
            case 5:
                return "This TV's player could not play this video (HTML5 error).";
            case 100:
                return "This video was removed or is private.";
            case 101:
            case 150:
                return "The owner does not allow this video to be played outside YouTube.";
            case 152:
            case 153:
                return "YouTube blocked embedded playback of this video (error " + code + ").";
            case -1:
                return "Could not reach YouTube.\nCheck the internet connection and the TV's date & time.";
            case -2:
                return "The player failed to start.\nThis TV's built-in browser may be too old for YouTube's player.";
            default:
                return "The video could not be played (error " + code + ").";
        }
    }

    private final Runnable startTimeout = new Runnable() {
        @Override
        public void run() {
            if (started || errorShown || isFinishing()) return;
            showError(ready
                    ? "The video did not start in time.\nThe connection may be too slow."
                    : "YouTube's player did not start.\nThis TV's built-in browser (WebView) is probably too old to run it.", true);
        }
    };

    private void armStartTimeout() {
        ui.removeCallbacks(startTimeout);
        ui.postDelayed(startTimeout, START_TIMEOUT_MS);
    }

    // ------------------------------------------------------------------ actions

    private void togglePlayPause() {
        if (!ready || errorShown) return;
        if (ended) {
            ended = false;
            js("cmdSeek(0);cmdPlay()");
            return;
        }
        playing = !playing;
        js(playing ? "cmdPlay()" : "cmdPause()");
        updatePlayIcon();
        if (!playing && controls.getVisibility() != View.VISIBLE) {
            pauseIndicator.setVisibility(View.VISIBLE);
        } else if (playing) {
            pauseIndicator.setVisibility(View.GONE);
        }
    }

    private void seekBy(int deltaSec) {
        if (!ready || errorShown) return;
        double t = cur + deltaSec;
        if (t < 0) t = 0;
        if (dur > 0 && t > dur - 1) t = Math.max(0, dur - 1);
        cur = t;
        js(String.format(Locale.US, "cmdSeek(%.1f)", t));
        updateSeekUi();
    }

    private final Runnable commitSeek = new Runnable() {
        @Override
        public void run() {
            seeking = false;
            if (!ready) return;
            cur = pendingSeek;
            js(String.format(Locale.US, "cmdSeek(%.1f)", pendingSeek));
        }
    };

    private void nextShort(boolean auto) {
        if (index + 1 < ids.length) {
            changeShort(index + 1);
        } else if (auto) {
            js("cmdSeek(0);cmdPlay()"); // loop the last one
        } else {
            Toast.makeText(this, "That was the last Short.", Toast.LENGTH_SHORT).show();
        }
    }

    private void prevShort() {
        if (index > 0) {
            changeShort(index - 1);
        } else {
            Toast.makeText(this, "This is the first Short.", Toast.LENGTH_SHORT).show();
        }
    }

    private void changeShort(int newIndex) {
        index = newIndex;
        cur = 0;
        dur = 0;
        ended = false;
        started = false;
        errorShown = false;
        errorText.setVisibility(View.GONE);
        updateTitle();
        updateSeekUi();
        showLoading();
        if (ready && VIDEO_ID.matcher(ids[index]).matches()) {
            js("cmdLoad('" + ids[index] + "')");
            armStartTimeout();
        } else {
            loadVideoPage(ids[index]);
        }
    }

    // ------------------------------------------------------------------ captions

    private void requestCaptionTracks() {
        if (!ready || errorShown) return;
        Toast.makeText(this, "Looking for captions...", Toast.LENGTH_SHORT).show();
        js("cmdTracks()");
    }

    private void showCaptionDialog(String json) {
        if (isFinishing()) return;
        final java.util.ArrayList<String> names = new java.util.ArrayList<String>();
        final java.util.ArrayList<String> codes = new java.util.ArrayList<String>();
        try {
            JSONArray a = new JSONArray(json);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                String code = o.optString("code", "");
                if (code.length() == 0) continue;
                codes.add(code);
                names.add(o.optString("name", code));
            }
        } catch (Exception ignored) {
        }
        if (codes.isEmpty()) {
            Toast.makeText(this, "No captions are available for this video\n(or this player does not report them).",
                    Toast.LENGTH_LONG).show();
            return;
        }
        final String[] items = new String[names.size() + 1];
        items[0] = "Off";
        for (int i = 0; i < names.size(); i++) items[i + 1] = names.get(i);
        dialogOpen = true;
        AlertDialog dlg = new AlertDialog.Builder(this, AlertDialog.THEME_HOLO_DARK)
                .setTitle("Captions")
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        if (which == 0) {
                            js("cmdCaptionsOff()");
                        } else {
                            js("cmdSetTrack('" + codes.get(which - 1).replace("'", "") + "')");
                        }
                    }
                })
                .create();
        dlg.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface d) {
                dialogOpen = false;
                restartHide();
            }
        });
        dlg.show();
    }

    // ------------------------------------------------------------------ UI helpers

    private void updateTitle() {
        String t = titles[index];
        if (shorts) {
            t = (index + 1) + "/" + ids.length + "  " + t;
        }
        titleView.setText(t);
    }

    private void updatePlayIcon() {
        btnPlay.setType(playing ? IconButton.PAUSE : IconButton.PLAY);
    }

    private void updateSeekUi() {
        if (controls.getVisibility() != View.VISIBLE) return;
        timeCur.setText(format(cur));
        timeTotal.setText(dur > 0 ? format(dur) : "--:--");
        if (!seeking) {
            seek.setProgress(dur > 0 ? (int) Math.min(1000, Math.round(cur / dur * 1000.0)) : 0);
        }
    }

    private static String format(double sec) {
        int s = (int) Math.max(0, Math.round(sec));
        int h = s / 3600;
        int m = (s % 3600) / 60;
        int r = s % 60;
        return h > 0 ? String.format(Locale.US, "%d:%02d:%02d", h, m, r) : String.format(Locale.US, "%d:%02d", m, r);
    }

    private void showLoading() {
        loadingView.setVisibility(View.VISIBLE);
    }

    private void hideLoading() {
        loadingView.setVisibility(View.GONE);
    }

    /** @param nav true = move focus onto the controls, false = just display them (seek mode). */
    private void showControls(boolean nav) {
        if (errorShown) return;
        boolean wasHidden = controls.getVisibility() != View.VISIBLE;
        controls.setVisibility(View.VISIBLE);
        pauseIndicator.setVisibility(View.GONE);
        if (nav) {
            navMode = true;
            btnPlay.requestFocus();
        } else if (wasHidden) {
            navMode = false;
        }
        updateSeekUi();
        restartHide();
    }

    private void hideControls() {
        controls.setVisibility(View.GONE);
        navMode = false;
        if (!playing && ready && !ended && !errorShown) {
            pauseIndicator.setVisibility(View.VISIBLE);
        }
    }

    private final Runnable hideRunnable = new Runnable() {
        @Override
        public void run() {
            if (dialogOpen) {
                restartHide();
            } else {
                hideControls();
            }
        }
    };

    private void restartHide() {
        ui.removeCallbacks(hideRunnable);
        ui.postDelayed(hideRunnable, HIDE_DELAY_MS);
    }

    private void showError(String msg, boolean canOpenExternally) {
        errorShown = true;
        errorCanOpen = canOpenExternally;
        ui.removeCallbacks(startTimeout);
        hideLoading();
        controls.setVisibility(View.GONE);
        pauseIndicator.setVisibility(View.GONE);
        errorText.setText(msg + (canOpenExternally
                ? "\n\nOK: open in the YouTube app or browser\nBACK: return"
                : "\n\nBACK: return"));
        errorText.setVisibility(View.VISIBLE);
    }

    /** Last resort: hand the video to an installed YouTube app, or to a browser. */
    private void openExternally() {
        String id = ids[index];
        if (!VIDEO_ID.matcher(id).matches()) return;
        Intent app = new Intent(Intent.ACTION_VIEW, Uri.parse("vnd.youtube:" + id));
        Intent browser = new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=" + id));
        try {
            if (app.resolveActivity(getPackageManager()) != null) {
                startActivity(app);
            } else if (browser.resolveActivity(getPackageManager()) != null) {
                startActivity(browser);
            } else {
                Toast.makeText(this, "No YouTube app or web browser is installed on this TV.", Toast.LENGTH_LONG).show();
            }
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "No YouTube app or web browser is installed on this TV.", Toast.LENGTH_LONG).show();
        }
    }

    // ------------------------------------------------------------------ remote control

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        if (e.getAction() == KeyEvent.ACTION_UP && k == swallowKey) {
            swallowKey = -1;
            return true;
        }
        if (e.getAction() == KeyEvent.ACTION_DOWN && handleKeyDown(k)) {
            swallowKey = k;
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    private boolean handleKeyDown(int k) {
        if (errorShown) {
            if ((k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER) && errorCanOpen) {
                openExternally();
                return true;
            }
            return false;
        }
        switch (k) {
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_HEADSETHOOK:
                togglePlayPause();
                showControls(false);
                return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY:
                if (!playing) togglePlayPause();
                return true;
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
                if (playing) togglePlayPause();
                return true;
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                seekBy(10);
                showControls(false);
                return true;
            case KeyEvent.KEYCODE_MEDIA_REWIND:
                seekBy(-10);
                showControls(false);
                return true;
            case KeyEvent.KEYCODE_MEDIA_NEXT:
            case KeyEvent.KEYCODE_CHANNEL_UP:
                if (shorts) {
                    nextShort(false);
                    return true;
                }
                return false;
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
            case KeyEvent.KEYCODE_CHANNEL_DOWN:
                if (shorts) {
                    prevShort();
                    return true;
                }
                return false;
            case KeyEvent.KEYCODE_MENU:
                if (controls.getVisibility() == View.VISIBLE && navMode) {
                    hideControls();
                } else {
                    showControls(true);
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                if (!navMode || controls.getVisibility() != View.VISIBLE) {
                    togglePlayPause();
                    showControls(false);
                    return true;
                }
                restartHide();
                return false; // let the focused button handle the click
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (!navMode || controls.getVisibility() != View.VISIBLE) {
                    seekBy(k == KeyEvent.KEYCODE_DPAD_LEFT ? -10 : 10);
                    showControls(false);
                    return true;
                }
                restartHide();
                ensureFocus();
                return false;
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (shorts && !(navMode && controls.getVisibility() == View.VISIBLE)) {
                    if (k == KeyEvent.KEYCODE_DPAD_DOWN) nextShort(false);
                    else prevShort();
                    return true;
                }
                if (!navMode || controls.getVisibility() != View.VISIBLE) {
                    showControls(true);
                    return true;
                }
                restartHide();
                ensureFocus();
                return false;
            default:
                return false;
        }
    }

    private void ensureFocus() {
        if (controls.findFocus() == null) {
            btnPlay.requestFocus();
        }
    }
}
