package com.example.ytlite;

import org.json.JSONArray;
import org.json.JSONObject;
import org.schabi.newpipe.extractor.MediaFormat;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.SubtitlesStream;
import org.schabi.newpipe.extractor.stream.VideoStream;

import java.io.IOException;
import android.net.Uri;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Finds the real video / audio / caption files of a YouTube video.
 *
 * 1. NewPipe extractor, straight from the TV. YouTube often answers a TV's network with a
 *    "Sorry... automated queries" page (HTTP 403). When that happens we remember it for a while and
 *    2. ask public Piped servers (they talk to YouTube for us), then
 *    3. public Invidious servers.
 * This is the same idea the phone page of TV Cast uses.
 */
final class StreamResolver {
    private static final String[] PIPED_FALLBACK = {
            "https://pipedapi.kavin.rocks",
            "https://pipedapi.adminforge.de",
            "https://api.piped.private.coffee",
            "https://pipedapi.leptons.xyz",
            "https://pipedapi.nosebs.ru",
            "https://pipedapi.reallyaweso.me"
    };
    private static final int REQ_MS = 8000;
    private static final long CACHE_MS = 30 * 60 * 1000L;

    private static final Map<String, Object[]> cache = new HashMap<String, Object[]>(); // id -> {plan, time}
    private static final ConcurrentHashMap<String, FutureTask<StreamPlan>> inflight =
            new ConcurrentHashMap<String, FutureTask<StreamPlan>>();
    private static final Map<String, Long> badUntil = new ConcurrentHashMap<String, Long>();
    private static volatile String lastGood;
    private static final ExecutorService prefetchPool = Executors.newSingleThreadExecutor();

    private static volatile long newPipeBadUntil;
    private static volatile List<String> pipedCache;
    private static volatile long pipedCacheAt;

    private StreamResolver() {
    }

    interface Job<T> {
        T run(String base) throws Exception;
    }

    // ------------------------------------------------------------------ main entry

    /** Same as resolve, but returns instantly when the answer is already known (or being fetched). */
    static StreamPlan resolve(final String id) throws Exception {
        synchronized (cache) {
            Object[] c = cache.get(id);
            if (c != null && System.currentTimeMillis() - (Long) c[1] < CACHE_MS) return (StreamPlan) c[0];
        }
        FutureTask<StreamPlan> mine = new FutureTask<StreamPlan>(new Callable<StreamPlan>() {
            @Override
            public StreamPlan call() throws Exception {
                return resolveUncached(id);
            }
        });
        FutureTask<StreamPlan> other = inflight.putIfAbsent(id, mine);
        FutureTask<StreamPlan> ft = other != null ? other : mine;
        try {
            if (other == null) mine.run();
            StreamPlan p = ft.get();
            synchronized (cache) {
                if (cache.size() > 40) cache.clear();
                cache.put(id, new Object[]{p, System.currentTimeMillis()});
            }
            return p;
        } catch (ExecutionException e) {
            Throwable c = e.getCause();
            throw c instanceof Exception ? (Exception) c : e;
        } finally {
            if (other == null) inflight.remove(id);
        }
    }

    /** Looks up streams in the background so the next Short starts without waiting. */
    static void prefetch(final String id) {
        prefetchPool.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    resolve(id);
                } catch (Throwable ignored) {
                }
            }
        });
    }

    /** Fetches the server list ahead of time (call when the app opens). */
    static void warmUp() {
        prefetchPool.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    pipedInstances();
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private static StreamPlan resolveUncached(String id) throws Exception {
        StringBuilder why = new StringBuilder();

        if (System.currentTimeMillis() > newPipeBadUntil) {
            try {
                YouTubeApi.init();
                StreamPlan p = fromNewPipe(StreamInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=" + id));
                if (!p.isEmpty()) return p;
                why.append("direct: no streams; ");
            } catch (Throwable t) {
                String m = String.valueOf(t.getMessage());
                if (m.contains("403") || m.contains("Sorry") || m.contains("automated")
                        || t instanceof org.schabi.newpipe.extractor.exceptions.ReCaptchaException) {
                    newPipeBadUntil = System.currentTimeMillis() + 10 * 60 * 1000L; // skip it for 10 minutes
                }
                why.append("direct: ").append(m.length() > 70 ? m.substring(0, 70) : m).append("; ");
            }
        }

        try {
            return viaPiped(id);
        } catch (Throwable t) {
            why.append("piped: ").append(t.getMessage()).append("; ");
        }
        try {
            return viaInvidious(id);
        } catch (Throwable t) {
            why.append("invidious: ").append(t.getMessage()).append("; ");
        }
        throw new IOException("YouTube is blocking this TV and the backup servers did not answer. (" + why + ")");
    }

    // ------------------------------------------------------------------ NewPipe -> plan

    private static StreamPlan fromNewPipe(StreamInfo info) {
        StreamPlan p = new StreamPlan();
        p.title = info.getName();
        for (VideoStream v : info.getVideoOnlyStreams()) {
            String codec = v.getCodec();
            if (v.getContent() != null && v.isUrl() && v.getFormat() == MediaFormat.MPEG_4
                    && codec != null && codec.startsWith("avc1") && v.getHeight() > 0) {
                p.videoOnly.add(new StreamPlan.Vid(v.getContent(), v.getHeight(), v.getFps() > 30));
            }
        }
        for (VideoStream v : info.getVideoStreams()) {
            if (v.getContent() != null && v.isUrl() && v.getFormat() == MediaFormat.MPEG_4 && v.getHeight() > 0) {
                p.muxed.add(new StreamPlan.Vid(v.getContent(), v.getHeight(), v.getFps() > 30));
            }
        }
        for (AudioStream a : info.getAudioStreams()) {
            if (a.getFormat() != MediaFormat.M4A || a.getContent() == null || !a.isUrl()) continue;
            String key = a.getAudioTrackId() == null ? "" : a.getAudioTrackId();
            String n = a.getAudioTrackName();
            if ((n == null || n.length() == 0) && a.getAudioLocale() != null) n = a.getAudioLocale().getDisplayName();
            boolean orig = "ORIGINAL".equals(String.valueOf(a.getAudioTrackType()));
            p.addAudio(key, n, orig, new StreamPlan.Aud(a.getContent(), a.getAverageBitrate()));
        }
        HashSet<String> seen = new HashSet<String>();
        for (SubtitlesStream s : info.getSubtitles()) {
            if (s.getFormat() != MediaFormat.VTT || s.getContent() == null) continue;
            String k = s.getLanguageTag() + (s.isAutoGenerated() ? "#a" : "");
            if (seen.add(k)) {
                p.subs.add(new StreamPlan.Sub(s.getContent(), s.getLanguageTag(), s.getDisplayLanguageName(), s.isAutoGenerated()));
            }
        }
        return p;
    }

    // ------------------------------------------------------------------ Piped

    private static StreamPlan viaPiped(final String id) throws Exception {
        return firstSuccess(pipedInstances(), 12, 4, new Job<StreamPlan>() {
            @Override
            public StreamPlan run(String base) throws Exception {
                return parsePiped(new JSONObject(httpGet(base + "/streams/" + id)));
            }
        });
    }

    static synchronized List<String> pipedInstances() {
        long now = System.currentTimeMillis();
        if (pipedCache != null && now - pipedCacheAt < 10 * 60 * 1000L) return pipedCache;
        List<String> out = new ArrayList<String>();
        try {
            JSONArray arr = new JSONArray(httpGet("https://piped-instances.kavin.rocks/"));
            List<JSONObject> list = new ArrayList<JSONObject>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && o.optString("api_url", "").length() > 0) list.add(o);
            }
            java.util.Collections.sort(list, new java.util.Comparator<JSONObject>() {
                @Override
                public int compare(JSONObject a, JSONObject b) {
                    return Double.compare(b.optDouble("uptime_24h", 0), a.optDouble("uptime_24h", 0));
                }
            });
            for (JSONObject o : list) out.add(o.optString("api_url").replaceAll("/$", ""));
        } catch (Throwable ignored) {
        }
        for (String f : PIPED_FALLBACK) if (!out.contains(f)) out.add(f);
        pipedCache = out;
        pipedCacheAt = now;
        return out;
    }

    private static boolean isMp4(JSONObject s) {
        return "MPEG_4".equals(s.optString("format")) || s.optString("mimeType", "").toLowerCase().contains("mp4");
    }

    static StreamPlan parsePiped(JSONObject d) throws Exception {
        if (d.has("error")) throw new IOException(d.optString("message", "error"));
        StreamPlan p = new StreamPlan();
        p.title = d.optString("title", null);
        JSONArray vs = d.optJSONArray("videoStreams");
        if (vs != null) {
            for (int i = 0; i < vs.length(); i++) {
                JSONObject s = vs.getJSONObject(i);
                String url = s.optString("url", "");
                int h = s.optInt("height", 0);
                if (url.length() == 0 || h <= 0 || !isMp4(s)) continue;
                boolean fps60 = s.optInt("fps", 30) > 30;
                if (s.optBoolean("videoOnly", false)) {
                    String codec = s.optString("codec", "");
                    if (codec.length() == 0 || codec.startsWith("avc1")) p.videoOnly.add(new StreamPlan.Vid(url, h, fps60));
                } else {
                    p.muxed.add(new StreamPlan.Vid(url, h, fps60));
                }
            }
        }
        JSONArray as = d.optJSONArray("audioStreams");
        if (as != null) {
            for (int i = 0; i < as.length(); i++) {
                JSONObject s = as.getJSONObject(i);
                String url = s.optString("url", "");
                boolean m4a = "M4A".equals(s.optString("format")) || s.optString("mimeType", "").toLowerCase().contains("mp4");
                if (url.length() == 0 || !m4a) continue;
                String key = s.optString("audioTrackId", "");
                String name = s.optString("audioTrackName", "");
                if (name.length() == 0) name = s.optString("audioTrackLocale", "");
                String type = s.optString("audioTrackType", "");
                boolean orig = type.toLowerCase().contains("original") || name.toLowerCase().contains("original");
                boolean dub = type.toLowerCase().contains("dub");
                if (key.length() == 0 && name.length() == 0) {
                    // The server gave no track info: YouTube still marks the language inside the URL (xtags).
                    String[] x = xtags(url);
                    if (x != null) {
                        key = x[0] + ":" + x[1];
                        name = x[2];
                        orig = x[0].startsWith("original");
                        dub = x[0].startsWith("dubbed");
                    }
                }
                p.addAudio(key, name, orig, dub, new StreamPlan.Aud(url, s.optInt("bitrate", 0) / 1000));
            }
        }
        JSONArray ss = d.optJSONArray("subtitles");
        HashSet<String> seen = new HashSet<String>();
        if (ss != null) {
            for (int i = 0; i < ss.length(); i++) {
                JSONObject s = ss.getJSONObject(i);
                String url = s.optString("url", "");
                String mime = s.optString("mimeType", "").toLowerCase();
                if (url.length() == 0 || (mime.length() > 0 && !mime.contains("vtt"))) continue; // the player reads WebVTT
                String code = s.optString("code", "");
                boolean auto = s.optBoolean("autoGenerated", false);
                if (seen.add(code + (auto ? "#a" : ""))) {
                    p.subs.add(new StreamPlan.Sub(url, code, s.optString("name", code), auto));
                }
            }
        }
        if (p.isEmpty()) throw new IOException("no usable streams");
        return p;
    }

    // ------------------------------------------------------------------ Invidious

    private static StreamPlan viaInvidious(final String id) throws Exception {
        List<String> bases = new ArrayList<String>();
        JSONArray arr = new JSONArray(httpGet("https://api.invidious.io/instances.json?sort_by=health"));
        for (int i = 0; i < arr.length(); i++) {
            JSONArray row = arr.optJSONArray(i);
            JSONObject o = row == null ? null : row.optJSONObject(1);
            if (o != null && o.optBoolean("api", false) && "https".equals(o.optString("type")) && o.optString("uri", "").length() > 0) {
                bases.add(o.optString("uri").replaceAll("/$", ""));
            }
        }
        return firstSuccess(bases, 6, 3, new Job<StreamPlan>() {
            @Override
            public StreamPlan run(String base) throws Exception {
                return parseInvidious(new JSONObject(httpGet(base + "/api/v1/videos/" + id + "?local=true")), base);
            }
        });
    }

    private static String abs(String u, String base) {
        return (u != null && u.startsWith("/")) ? base + u : u;
    }

    private static int qOf(JSONObject s) {
        String q = s.optString("qualityLabel", s.optString("resolution", ""));
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{3,4})p").matcher(q);
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }

    static StreamPlan parseInvidious(JSONObject d, String base) throws Exception {
        if (d.has("error")) throw new IOException(d.optString("error"));
        StreamPlan p = new StreamPlan();
        p.title = d.optString("title", null);
        JSONArray fs = d.optJSONArray("formatStreams");
        if (fs != null) {
            for (int i = 0; i < fs.length(); i++) {
                JSONObject s = fs.getJSONObject(i);
                int h = qOf(s);
                if (h > 0 && s.optString("type", "").contains("mp4") && s.optString("url", "").length() > 0) {
                    p.muxed.add(new StreamPlan.Vid(abs(s.optString("url"), base), h, false));
                }
            }
        }
        JSONArray ad = d.optJSONArray("adaptiveFormats");
        if (ad != null) {
            for (int i = 0; i < ad.length(); i++) {
                JSONObject s = ad.getJSONObject(i);
                String type = s.optString("type", "");
                String url = abs(s.optString("url", ""), base);
                if (url.length() == 0) continue;
                int br = 0;
                try {
                    br = Integer.parseInt(s.optString("bitrate", "0"));
                } catch (Exception ignored) {
                }
                if (type.startsWith("video/mp4") && type.contains("avc1")) {
                    int h = qOf(s);
                    if (h > 0) p.videoOnly.add(new StreamPlan.Vid(url, h, s.optString("qualityLabel", "").contains("60")));
                } else if (type.startsWith("audio/mp4")) {
                    JSONObject at = s.optJSONObject("audioTrack");
                    String key = at == null ? "" : at.optString("id", "");
                    String name = at == null ? "" : at.optString("displayName", "");
                    boolean orig = name.toLowerCase().contains("original");
                    boolean dub = name.toLowerCase().contains("dub");
                    if (key.length() == 0 && name.length() == 0) {
                        String[] x = xtags(url);
                        if (x != null) {
                            key = x[0] + ":" + x[1];
                            name = x[2];
                            orig = x[0].startsWith("original");
                            dub = x[0].startsWith("dubbed");
                        }
                    }
                    p.addAudio(key, name, orig, dub, new StreamPlan.Aud(url, br / 1000));
                }
            }
        }
        JSONArray cs = d.optJSONArray("captions");
        if (cs != null) {
            for (int i = 0; i < cs.length(); i++) {
                JSONObject c = cs.getJSONObject(i);
                String url = abs(c.optString("url", ""), base);
                if (url.length() == 0) continue;
                String label = c.optString("label", c.optString("language_code", "Subtitle"));
                p.subs.add(new StreamPlan.Sub(url, c.optString("language_code", ""), label, label.toLowerCase().contains("auto")));
            }
        }
        if (p.isEmpty()) throw new IOException("no usable streams");
        return p;
    }

    // ------------------------------------------------------------------ Piped for browsing (no API key needed)

    /** Returns the raw JSON text from the first Piped server that answers, e.g. "/search?q=x&filter=videos". */
    static String pipedJson(final String pathAndQuery) throws Exception {
        return firstSuccess(pipedInstances(), 12, 4, new Job<String>() {
            @Override
            public String run(String base) throws Exception {
                String body = httpGet(base + pathAndQuery).trim();
                if (!body.startsWith("{") && !body.startsWith("[")) throw new IOException("not json");
                return body;
            }
        });
    }

    // ------------------------------------------------------------------ helpers

    /** Reads "acont=dubbed-auto:lang=hi" from a stream URL. Returns {kind, lang, label} or null. */
    static String[] xtags(String url) {
        try {
            String x = Uri.parse(url).getQueryParameter("xtags");
            if (x == null || !x.contains("acont=")) return null;
            String kind = "", lang = "";
            for (String part : x.split(":")) {
                if (part.startsWith("acont=")) kind = part.substring(6);
                else if (part.startsWith("lang=")) lang = part.substring(5);
            }
            if (kind.length() == 0) return null;
            String label = lang;
            if (lang.length() > 0) {
                String[] lp = lang.split("-");
                Locale l = lp.length > 1 ? new Locale(lp[0], lp[1]) : new Locale(lp[0]);
                label = l.getDisplayName(Locale.ENGLISH);
            }
            if (label.length() == 0) label = "Audio";
            if (kind.startsWith("dubbed-auto")) label += " (AI dub)";
            else if (kind.startsWith("dubbed")) label += " (dub)";
            else if (kind.startsWith("descriptive")) label += " (described)";
            return new String[]{kind, lang, label};
        } catch (Throwable t) {
            return null;
        }
    }

    static String httpGet(String url) throws IOException {
        Http.Response r = Http.get(url, REQ_MS);
        if (r.code != 200) throw new IOException("HTTP " + r.code);
        return r.body;
    }

    /** Tries the servers a few at a time and returns the first good answer. */
    static <T> T firstSuccess(List<String> bases, int max, int batch, final Job<T> job) throws Exception {
        // order: last working server first, then untried ones, servers that failed recently last
        final long now = System.currentTimeMillis();
        List<String> good = new ArrayList<String>(), bad = new ArrayList<String>();
        for (String b : bases) {
            Long u = badUntil.get(b);
            if (u != null && u > now) bad.add(b);
            else good.add(b);
        }
        String lg = lastGood;
        if (lg != null && good.remove(lg)) good.add(0, lg);
        List<String> ordered = new ArrayList<String>(good);
        ordered.addAll(bad);
        bases = ordered;
        if (bases.size() > max) bases = bases.subList(0, max);
        Exception last = new IOException("no servers");
        for (int start = 0; start < bases.size(); start += batch) {
            List<String> part = bases.subList(start, Math.min(bases.size(), start + batch));
            ExecutorService ex = Executors.newFixedThreadPool(part.size());
            try {
                ExecutorCompletionService<T> ecs = new ExecutorCompletionService<T>(ex);
                for (final String b : part) {
                    ecs.submit(new Callable<T>() {
                        @Override
                        public T call() throws Exception {
                            try {
                                T r = job.run(b);
                                badUntil.remove(b);
                                lastGood = b;
                                return r;
                            } catch (Exception e) {
                                badUntil.put(b, System.currentTimeMillis() + 5 * 60 * 1000L);
                                throw e;
                            }
                        }
                    });
                }
                for (int i = 0; i < part.size(); i++) {
                    Future<T> f = ecs.poll(REQ_MS + 4000, TimeUnit.MILLISECONDS);
                    if (f == null) break;
                    try {
                        return f.get();
                    } catch (Exception e) {
                        Throwable c = e.getCause();
                        last = c instanceof Exception ? (Exception) c : e;
                    }
                }
            } finally {
                ex.shutdownNow();
            }
        }
        throw last;
    }
}
