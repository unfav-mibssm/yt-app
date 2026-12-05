package com.example.ytlite;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.graphics.Typeface;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.DefaultLoadControl;
import com.google.android.exoplayer2.DefaultRenderersFactory;
import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.MediaItem;
import com.google.android.exoplayer2.PlaybackException;
import com.google.android.exoplayer2.Player;
import com.google.android.exoplayer2.source.MediaSource;
import com.google.android.exoplayer2.source.MergingMediaSource;
import com.google.android.exoplayer2.source.ProgressiveMediaSource;
import com.google.android.exoplayer2.source.SingleSampleMediaSource;
import com.google.android.exoplayer2.text.Cue;
import com.google.android.exoplayer2.text.CueGroup;
import com.google.android.exoplayer2.util.MimeTypes;
import com.google.android.exoplayer2.video.VideoSize;


import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

/**
 * Native player. The extractor finds separate video / audio / caption files; ExoPlayer plays them together.
 * Only H.264 video + AAC audio are used because that is what 2013-era TV chips can decode.
 */
public class PlayerActivity extends BaseActivity {
    private static final String X_IDS = "ids";
    private static final String X_TITLES = "titles";
    private static final String X_INDEX = "index";
    private static final String X_SHORTS = "shorts";
    private static final String X_CHANNELS = "channels";
    private static final long HIDE_DELAY_MS = 4000;

    public static void start(Context c, String[] ids, String[] titles, int index, boolean shorts) {
        start(c, ids, titles, null, index, shorts);
    }

    public static void start(Context c, String[] ids, String[] titles, String[] channels, int index, boolean shorts) {
        Intent i = new Intent(c, PlayerActivity.class);
        i.putExtra(X_CHANNELS, channels);
        i.putExtra(X_IDS, ids);
        i.putExtra(X_TITLES, titles);
        i.putExtra(X_INDEX, index);
        i.putExtra(X_SHORTS, shorts);
        c.startActivity(i);
    }

    private final Handler ui = new Handler(Looper.getMainLooper());

    private String[] ids;
    private String[] titles;
    private String[] channels;
    private boolean forceSplit;      // Shorts: user chose an audio language, so use separate video + audio
    private LinearLayout shortInfo;
    private TextView shortChannel, shortTitle, shortCount;
    private int index;
    private boolean shorts;

    private ExoPlayer player;
    private ChunkedDataSource.Factory dsf;
    private SurfaceView surface;
    private FrameLayout holder;
    private View controls, loadingView;
    private TextView titleView, timeCur, timeTotal, errorText, subtitleView, btnQuality, btnAudio, btnCc;
    private SeekBar seek;
    private IconButton btnRew, btnPlay, btnFwd, btnBack, pauseIndicator;

    private StreamPlan plan;
    private int selHeight;
    private String selTrack = "";
    private int selSub = -1;
    private int loadToken;
    private boolean ended, seeking, dialogOpen, errorShown, navMode, destroyed;
    private double cur, dur, pendingSeek;
    private int swallowKey = -1;

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        Intent in = getIntent();
        ids = in.getStringArrayExtra(X_IDS);
        titles = in.getStringArrayExtra(X_TITLES);
        channels = in.getStringArrayExtra(X_CHANNELS);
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

        if (channels == null || channels.length != ids.length) {
            channels = new String[ids.length];
            for (int i = 0; i < channels.length; i++) channels[i] = "";
        }

        setContentView(R.layout.activity_player);
        surface = (SurfaceView) findViewById(R.id.surface);
        holder = (FrameLayout) findViewById(R.id.player_holder);
        controls = findViewById(R.id.controls);
        loadingView = findViewById(R.id.loading);
        titleView = (TextView) findViewById(R.id.video_title);
        timeCur = (TextView) findViewById(R.id.time_cur);
        timeTotal = (TextView) findViewById(R.id.time_total);
        errorText = (TextView) findViewById(R.id.error_text);
        subtitleView = (TextView) findViewById(R.id.subtitle);
        seek = (SeekBar) findViewById(R.id.seek);
        btnRew = (IconButton) findViewById(R.id.btn_rew);
        btnPlay = (IconButton) findViewById(R.id.btn_play);
        btnFwd = (IconButton) findViewById(R.id.btn_fwd);
        btnBack = (IconButton) findViewById(R.id.btn_back);
        btnQuality = (TextView) findViewById(R.id.btn_quality);
        btnAudio = (TextView) findViewById(R.id.btn_audio);
        btnCc = (TextView) findViewById(R.id.btn_cc);
        pauseIndicator = (IconButton) findViewById(R.id.pause_indicator);

        selHeight = Config.quality(this);
        setupControls();
        if (shorts) configureShorts();

        // Small buffers: the TV has little memory.
        player = new ExoPlayer.Builder(this, new DefaultRenderersFactory(this).setEnableDecoderFallback(true))
                .setLoadControl(new DefaultLoadControl.Builder()
                        .setBufferDurationsMs(12000, 30000, 800, 2500)
                        .setPrioritizeTimeOverSizeThresholds(true)
                        .setTargetBufferBytes(12 * 1024 * 1024)
                        .build())
                .build();
        dsf = new ChunkedDataSource.Factory();
        player.setVideoSurfaceView(surface);
        player.addListener(new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_BUFFERING) showLoading();
                else hideLoading();
                if (state == Player.STATE_ENDED) {
                    ended = true;
                    if (shorts && index + 1 < ids.length) {
                        nextShort();
                    } else {
                        showControls(false);
                    }
                } else if (state == Player.STATE_READY) {
                    ended = false;
                }
                updatePlayIcon();
            }

            @Override
            public void onPlayWhenReadyChanged(boolean playWhenReady, int reason) {
                updatePlayIcon();
            }

            @Override
            public void onVideoSizeChanged(VideoSize vs) {
                fit(vs.width, vs.height, vs.pixelWidthHeightRatio);
            }

            @Override
            public void onCues(CueGroup group) {
                showCues(group);
            }

            @Override
            public void onPlayerError(PlaybackException e) {
                handlePlayerError(e);
            }
        });
        ui.postDelayed(ticker, 500);
        updateTitle();
        loadVideo(0);
        showControls(false);
    }

    @Override
    protected void onResume() {
        super.onResume();
    }

    @Override
    protected void onPause() {
        if (player != null) player.setPlayWhenReady(false);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        ui.removeCallbacksAndMessages(null);
        if (player != null) {
            player.release();
            player = null;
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
        btnBack.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        btnQuality.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showQualityDialog();
            }
        });
        btnAudio.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showAudioDialog();
            }
        });
        btnCc.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showCaptionDialog();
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
        DisplayMetrics dm = new DisplayMetrics();
        getWindowManager().getDefaultDisplay().getMetrics(dm);
        int h = Math.min(dm.widthPixels, dm.heightPixels);
        int w = Math.round(h * 9f / 16f);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER_HORIZONTAL);
        holder.setLayoutParams(lp);
        btnRew.setVisibility(View.GONE);
        btnFwd.setVisibility(View.GONE);
        seek.setFocusable(false);
        Toast.makeText(this, "UP = previous Short, DOWN = next Short", Toast.LENGTH_LONG).show();

        // Info panel on the left (the black side area of the TV), like the real Shorts screen
        int sideW = Math.max(dp(200), (dm.widthPixels - w) / 2 - dp(36));
        shortInfo = new LinearLayout(this);
        shortInfo.setOrientation(LinearLayout.VERTICAL);
        shortInfo.setPadding(dp(8), dp(8), dp(8), dp(8));
        shortChannel = new TextView(this);
        shortChannel.setTextColor(0xFFFF6A00);
        shortChannel.setTextSize(18);
        shortChannel.setTypeface(null, Typeface.BOLD);
        shortTitle = new TextView(this);
        shortTitle.setTextColor(0xFFFFFFFF);
        shortTitle.setTextSize(22);
        shortTitle.setMaxLines(6);
        shortTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        shortTitle.setPadding(0, dp(8), 0, dp(10));
        shortCount = new TextView(this);
        shortCount.setTextColor(0xFFB0B0B0);
        shortCount.setTextSize(15);
        shortInfo.addView(shortChannel);
        shortInfo.addView(shortTitle);
        shortInfo.addView(shortCount);
        FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(sideW, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.LEFT | Gravity.BOTTOM);
        ip.setMargins(dp(28), 0, 0, dp(70));
        ((ViewGroup) holder.getParent()).addView(shortInfo, ip);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    /** Letterbox the video inside its holder, keeping its real shape. */
    private void fit(final int vw, final int vh, final float pixelRatio) {
        holder.post(new Runnable() {
            @Override
            public void run() {
                int W = holder.getWidth(), H = holder.getHeight();
                if (W == 0 || H == 0 || vw == 0 || vh == 0) return;
                float ar = vw * (pixelRatio <= 0 ? 1f : pixelRatio) / vh;
                int w = W, h = Math.round(W / ar);
                if (h > H) {
                    h = H;
                    w = Math.round(H * ar);
                }
                surface.setLayoutParams(new FrameLayout.LayoutParams(w, h, Gravity.CENTER));
            }
        });
    }

    // ------------------------------------------------------------------ loading a video

    /** Asks the extractor for the streams (background thread), then starts playback. */
    private void loadVideo(final long startMs) {
        final int token = ++loadToken;
        errorShown = false;
        errorText.setVisibility(View.GONE);
        showLoading();
        plan = null;
        final String id = ids[index];
        LiteApp.get().io.execute(new Runnable() {
            @Override
            public void run() {
                StreamPlan p = null;
                String err = null;
                try {
                    if (!Http.isOnline(PlayerActivity.this)) {
                        err = "No internet connection.";
                    } else {
                        p = StreamResolver.resolve(id);
                        if (p.videoOnly.isEmpty() && p.muxed.isEmpty()) {
                            err = "No playable video stream was found for this video.";
                        }
                    }
                } catch (Throwable t) {
                    String m = t.getMessage();
                    err = t.getClass().getSimpleName() + (m == null ? "" : ": " + m);
                }
                final StreamPlan fp = p;
                final String fe = err;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        if (destroyed || token != loadToken) return;
                        if (fe != null || fp == null) {
                            showError("Could not load this video.\n" + (fe == null ? "" : fe));
                            return;
                        }
                        plan = fp;
                        if (fp.title != null && fp.title.length() > 0) titles[index] = fp.title;
                        updateTitle();
                        chooseDefaults();
                        play(startMs);
                        if (shorts) {
                            for (int k = 1; k <= 2; k++) if (index + k < ids.length) StreamResolver.prefetch(ids[index + k]);
                        }
                    }
                });
            }
        });
    }

    /** Shorts start much faster as ONE file (video + audio together) than as two separate downloads. */
    private boolean muxedMode() {
        return plan != null && shorts && !forceSplit && !plan.muxed.isEmpty();
    }

    private List<Integer> heights() {
        TreeSet<Integer> set = new TreeSet<Integer>();
        if (plan != null) {
            if (!muxedMode()) for (StreamPlan.Vid v : plan.videoOnly) if (v.getHeight() <= 1080) set.add(v.getHeight());
            if (plan.videoOnly.isEmpty() || muxedMode()) for (StreamPlan.Vid v : plan.muxed) set.add(v.getHeight());
        }
        return new ArrayList<Integer>(set);
    }

    private void chooseDefaults() {
        // quality: the wanted height, or the closest one below it (or the lowest if everything is higher)
        List<Integer> hs = heights();
        int want = Config.quality(this), pick = -1;
        if (shorts && !muxedMode()) want = Math.min(want, 700); // Shorts are tall: 640 px high = 360p
        for (int h : hs) if (h <= want) pick = h;
        if (pick < 0 && !hs.isEmpty()) pick = hs.get(0);
        selHeight = pick;
        // audio: the original-language track
        selTrack = "";
        String firstKey = null;
        boolean found = false;
        for (Map.Entry<String, StreamPlan.Track> e : plan.tracks.entrySet()) {
            if (firstKey == null) firstKey = e.getKey();
            if (e.getValue().original) {
                selTrack = e.getKey();
                found = true;
                break;
            }
        }
        if (!found && firstKey != null) {
            selTrack = plan.tracks.containsKey("") ? "" : firstKey;
            for (Map.Entry<String, StreamPlan.Track> e : plan.tracks.entrySet()) {   // avoid AI-dubbed tracks
                if (!e.getValue().dub) {
                    selTrack = e.getKey();
                    break;
                }
            }
        }
        // captions: restore last language if offered
        selSub = -1;
        String want2 = Config.ccLang(this);
        if (want2.length() > 0) {
            for (int i = 0; i < plan.subs.size(); i++) {
                if (plan.subs.get(i).getLanguageTag().equals(want2)) {
                    selSub = i;
                    if (!plan.subs.get(i).isAutoGenerated()) break;
                }
            }
        }
        updateButtons();
    }

    private StreamPlan.Vid pickVideo(List<StreamPlan.Vid> list, int height) {
        StreamPlan.Vid best = null;
        for (StreamPlan.Vid v : list) {
            if (v.getHeight() != height) continue;
            boolean is60 = v.fps60;
            boolean bestIs60 = best != null && best.fps60;
            if (best == null || (bestIs60 && !is60)) best = v; // prefer 30 fps: easier for old hardware
        }
        return best;
    }

    private StreamPlan.Aud pickAudio(StreamPlan.Track t) {
        StreamPlan.Aud best = null;
        for (StreamPlan.Aud a : t.streams) {
            if (best == null) {
                best = a;
                continue;
            }
            int da = Math.abs(a.getAverageBitrate() - 128), db = Math.abs(best.getAverageBitrate() - 128);
            if (da < db) best = a;
        }
        return best;
    }

    /** Builds the media source for the current choices and starts it at the given position. */
    private void play(long startMs) {
        if (plan == null || player == null) return;
        List<MediaSource> parts = new ArrayList<MediaSource>();
        ProgressiveMediaSource.Factory pf = new ProgressiveMediaSource.Factory(dsf);
        if (!plan.videoOnly.isEmpty() && !muxedMode()) {
            StreamPlan.Vid v = pickVideo(plan.videoOnly, selHeight);
            StreamPlan.Track t = plan.tracks.get(selTrack);
            StreamPlan.Aud a = t == null ? null : pickAudio(t);
            if (v == null) {
                showError("No stream for " + selHeight + "p.");
                return;
            }
            parts.add(pf.createMediaSource(MediaItem.fromUri(Uri.parse(v.getContent()))));
            if (a != null) parts.add(pf.createMediaSource(MediaItem.fromUri(Uri.parse(a.getContent()))));
        } else {
            StreamPlan.Vid v = pickVideo(plan.muxed, selHeight);
            if (v == null) {
                showError("No stream for " + selHeight + "p.");
                return;
            }
            parts.add(pf.createMediaSource(MediaItem.fromUri(Uri.parse(v.getContent()))));
        }
        if (selSub >= 0 && selSub < plan.subs.size()) {
            StreamPlan.Sub s = plan.subs.get(selSub);
            MediaItem.SubtitleConfiguration sc = new MediaItem.SubtitleConfiguration.Builder(Uri.parse(s.getContent()))
                    .setMimeType(MimeTypes.TEXT_VTT)
                    .setLanguage(s.getLanguageTag())
                    .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                    .build();
            parts.add(new SingleSampleMediaSource.Factory(dsf).createMediaSource(sc, C.TIME_UNSET));
        }
        MediaSource src = parts.size() == 1 ? parts.get(0)
                : new MergingMediaSource(parts.toArray(new MediaSource[parts.size()]));
        subtitleView.setVisibility(View.GONE);
        ended = false;
        player.setMediaSource(src, startMs);
        player.prepare();
        player.setPlayWhenReady(true);
        updateButtons();
    }

    private void handlePlayerError(PlaybackException e) {
        int c = e.errorCode;
        boolean decoder = c == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
                || c == PlaybackException.ERROR_CODE_DECODING_FAILED
                || c == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES
                || c == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED;
        List<Integer> hs = heights();
        int i = hs.indexOf(selHeight);
        if (decoder && i > 0) {
            // This TV cannot decode that size: step down one quality and carry on.
            selHeight = hs.get(i - 1);
            Toast.makeText(this, "This TV cannot play that quality, using " + selHeight + "p", Toast.LENGTH_LONG).show();
            long pos = Math.max(0, player.getCurrentPosition());
            play(pos);
            return;
        }
        String detail = e.getErrorCodeName();
        String extra = "";
        Throwable cause = e.getCause();
        if (cause != null && cause.getMessage() != null && cause.getMessage().contains("403")) {
            extra = "\nYouTube refused the stream (HTTP 403).";
        }
        showError("Playback error (" + detail + ")." + extra);
    }

    // ------------------------------------------------------------------ menus

    private void showChoice(String title, String[] labels, int checked, final DialogInterface.OnClickListener pick) {
        dialogOpen = true;
        ui.removeCallbacks(hideRunnable);
        AlertDialog d = new AlertDialog.Builder(this, AlertDialog.THEME_HOLO_DARK)
                .setTitle(title)
                .setSingleChoiceItems(labels, checked, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dlg, int which) {
                        dlg.dismiss();
                        pick.onClick(dlg, which);
                    }
                })
                .create();
        d.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface dialog) {
                dialogOpen = false;
                restartHide();
            }
        });
        d.show();
    }

    private void showQualityDialog() {
        if (plan == null) return;
        final List<Integer> hs = heights();
        if (hs.isEmpty()) return;
        String[] labels = new String[hs.size()];
        int checked = -1;
        for (int i = 0; i < labels.length; i++) {
            labels[i] = hs.get(i) + "p";
            if (hs.get(i) == selHeight) checked = i;
        }
        showChoice("Quality", labels, checked, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface d, int which) {
                int h = hs.get(which);
                if (h == selHeight) return;
                selHeight = h;
                Config.setQuality(PlayerActivity.this, h);
                play(Math.max(0, player.getCurrentPosition()));
            }
        });
    }

    private void showAudioDialog() {
        if (plan == null) return;
        if (plan.tracks.size() <= 1) {
            Toast.makeText(this, "This video has only one audio track", Toast.LENGTH_SHORT).show();
            return;
        }
        final List<String> keys = new ArrayList<String>(plan.tracks.keySet());
        String[] labels = new String[keys.size()];
        int checked = -1;
        for (int i = 0; i < labels.length; i++) {
            StreamPlan.Track t = plan.tracks.get(keys.get(i));
            labels[i] = t.name + (t.original ? " (original)" : "");
            if (keys.get(i).equals(selTrack)) checked = i;
        }
        showChoice("Audio language", labels, checked, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface d, int which) {
                String k = keys.get(which);
                if (k.equals(selTrack) && !muxedMode()) return;
                selTrack = k;
                if (shorts && !forceSplit) {   // a chosen language needs separate video + audio files
                    forceSplit = true;
                    List<Integer> hs = heights();
                    int want = Math.min(Config.quality(PlayerActivity.this), 700), pick = -1;
                    for (int h : hs) if (h <= want) pick = h;
                    if (pick < 0 && !hs.isEmpty()) pick = hs.get(0);
                    selHeight = pick;
                    updateButtons();
                }
                play(Math.max(0, player.getCurrentPosition()));
            }
        });
    }

    private void showCaptionDialog() {
        if (plan == null) return;
        if (plan.subs.isEmpty()) {
            Toast.makeText(this, "No captions for this video", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] labels = new String[plan.subs.size() + 1];
        labels[0] = "Off";
        for (int i = 0; i < plan.subs.size(); i++) {
            StreamPlan.Sub s = plan.subs.get(i);
            String n = s.getDisplayLanguageName();
            if (n == null || n.length() == 0) n = s.getLanguageTag();
            labels[i + 1] = n + (s.isAutoGenerated() ? " (auto)" : "");
        }
        showChoice("Captions", labels, selSub + 1, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface d, int which) {
                int ns = which - 1;
                if (ns == selSub) return;
                selSub = ns;
                Config.setCcLang(PlayerActivity.this, ns < 0 ? "" : plan.subs.get(ns).getLanguageTag());
                play(Math.max(0, player.getCurrentPosition()));
            }
        });
    }

    private void showCues(CueGroup group) {
        if (selSub < 0 || group == null || group.cues.isEmpty()) {
            subtitleView.setVisibility(View.GONE);
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (Cue c : group.cues) {
            if (c.text == null) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(c.text);
        }
        if (sb.length() == 0) {
            subtitleView.setVisibility(View.GONE);
        } else {
            subtitleView.setText(sb.toString());
            subtitleView.setVisibility(View.VISIBLE);
        }
    }

    private void updateButtons() {
        btnQuality.setText(selHeight > 0 ? selHeight + "p" : "Quality");
        btnCc.setText(selSub >= 0 ? "CC on" : "CC");
        btnAudio.setText("Audio");
    }

    // ------------------------------------------------------------------ playback state / UI

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (player != null && !destroyed) {
                long d = player.getDuration();
                dur = d == C.TIME_UNSET ? 0 : d / 1000.0;
                cur = player.getCurrentPosition() / 1000.0;
                if (!seeking) updateSeekUi();
                ui.postDelayed(this, 500);
            }
        }
    };

    private boolean isPlaying() {
        return player != null && player.getPlayWhenReady() && player.getPlaybackState() != Player.STATE_ENDED;
    }

    private void togglePlayPause() {
        if (player == null || errorShown || plan == null) return;
        if (ended) {
            ended = false;
            player.seekTo(0);
            player.setPlayWhenReady(true);
        } else {
            player.setPlayWhenReady(!player.getPlayWhenReady());
        }
        updatePlayIcon();
        if (!isPlaying() && controls.getVisibility() != View.VISIBLE) {
            pauseIndicator.setVisibility(View.VISIBLE);
        } else if (isPlaying()) {
            pauseIndicator.setVisibility(View.GONE);
        }
    }

    private void seekBy(int deltaSec) {
        if (player == null || errorShown || plan == null) return;
        double t = cur + deltaSec;
        if (t < 0) t = 0;
        if (dur > 0 && t > dur - 1) t = Math.max(0, dur - 1);
        cur = t;
        player.seekTo((long) (t * 1000));
        updateSeekUi();
    }

    private final Runnable commitSeek = new Runnable() {
        @Override
        public void run() {
            seeking = false;
            if (player != null) player.seekTo((long) (pendingSeek * 1000));
        }
    };

    private void updatePlayIcon() {
        btnPlay.setType(isPlaying() ? IconButton.PAUSE : IconButton.PLAY);
    }

    private void updateSeekUi() {
        timeCur.setText(format(cur));
        timeTotal.setText(dur > 0 ? format(dur) : "--:--");
        if (dur > 0 && !seek.isFocused()) {
            seek.setProgress((int) Math.min(1000, cur / dur * 1000));
        } else if (dur > 0 && !seeking) {
            seek.setProgress((int) Math.min(1000, cur / dur * 1000));
        }
    }

    private static String format(double sec) {
        int s = (int) Math.max(0, sec);
        int h = s / 3600, m = (s % 3600) / 60, ss = s % 60;
        return h > 0 ? String.format(Locale.US, "%d:%02d:%02d", h, m, ss) : String.format(Locale.US, "%d:%02d", m, ss);
    }

    private void updateTitle() {
        titleView.setText(titles[index]);
        if (shortInfo != null) {
            shortChannel.setText(channels[index].length() > 0 ? "@" + channels[index].replace(" ", "") : "");
            shortTitle.setText(titles[index]);
            shortCount.setText("Short " + (index + 1) + " of " + ids.length);
        }
    }

    private void nextShort() {
        if (index + 1 < ids.length) {
            index++;
            updateTitle();
            loadVideo(0);
        }
    }

    private void prevShort() {
        if (index > 0) {
            index--;
            updateTitle();
            loadVideo(0);
        }
    }

    private void showLoading() {
        loadingView.setVisibility(View.VISIBLE);
    }

    private void hideLoading() {
        loadingView.setVisibility(View.GONE);
    }

    private void showControls(boolean nav) {
        if (errorShown) return;
        boolean wasHidden = controls.getVisibility() != View.VISIBLE;
        controls.setVisibility(View.VISIBLE);
        if (shortInfo != null) shortInfo.setVisibility(View.INVISIBLE);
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
        if (shortInfo != null) shortInfo.setVisibility(View.VISIBLE);
        navMode = false;
        if (!isPlaying() && plan != null && !ended && !errorShown) {
            pauseIndicator.setVisibility(View.VISIBLE);
        }
    }

    private final Runnable hideRunnable = new Runnable() {
        @Override
        public void run() {
            if (dialogOpen) restartHide();
            else hideControls();
        }
    };

    private void restartHide() {
        ui.removeCallbacks(hideRunnable);
        ui.postDelayed(hideRunnable, HIDE_DELAY_MS);
    }

    private void showError(String msg) {
        errorShown = true;
        hideLoading();
        controls.setVisibility(View.GONE);
        pauseIndicator.setVisibility(View.GONE);
        errorText.setText(msg + "\n\nOK: try again\nBACK: return");
        errorText.setVisibility(View.VISIBLE);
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
        if (dialogOpen) return false;
        if (errorShown) {
            if (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER) {
                loadVideo(0);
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
                if (!isPlaying()) togglePlayPause();
                return true;
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
                if (isPlaying()) togglePlayPause();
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
                    nextShort();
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
                if (controls.getVisibility() == View.VISIBLE && navMode) hideControls();
                else showControls(true);
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                if (!navMode || controls.getVisibility() != View.VISIBLE) {
                    togglePlayPause();
                    showControls(false);
                    return true;
                }
                restartHide();
                return false;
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
                    if (k == KeyEvent.KEYCODE_DPAD_DOWN) nextShort();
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
        if (controls.findFocus() == null) btnPlay.requestFocus();
    }
}
