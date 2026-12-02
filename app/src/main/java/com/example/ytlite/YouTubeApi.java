package com.example.ytlite;

import android.content.Context;
import android.text.Html;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Thin client for the official YouTube Data API v3 (needs a free API key).
 * Responses are cached on disk for a while so that browsing does not burn the daily quota.
 *
 * Quota cost (default free quota: 10,000 units/day):
 *   videos.list = 1 unit, search.list = 100 units.
 */
public final class YouTubeApi {
    public static final int NO_KEY = 1, OFFLINE = 2, QUOTA = 3, BAD_KEY = 4, NOT_ENABLED = 5,
            NETWORK = 6, SERVER = 7, PARSE = 8;

    public static class ApiException extends Exception {
        public final int kind;

        public ApiException(int kind, String message) {
            super(message);
            this.kind = kind;
        }
    }

    public static final class Page {
        public final List<VideoItem> items;
        public final String next;

        public Page(List<VideoItem> items, String next) {
            this.items = items;
            this.next = next;
        }
    }

    private static final String BASE = "https://www.googleapis.com/youtube/v3/";
    private static final long MIN = 60L * 1000L;
    private static final int MAX_SHORT_SECONDS = 180;
    private static final Pattern DURATION = Pattern.compile("PT(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?");

    private YouTubeApi() {
    }

    // ---------------------------------------------------------------- public API

    /** Most popular videos for the TV's region (1 quota unit). */
    public static Page popular(Context c, String pageToken) throws ApiException {
        String path = "videos?part=snippet,contentDetails,status&chart=mostPopular&maxResults=24"
                + "&regionCode=" + Config.region()
                + "&fields=" + enc("nextPageToken,items(id,snippet(title,channelTitle,thumbnails(medium(url),high(url))),"
                + "status(embeddable),contentDetails(duration))")
                + tokenParam(pageToken);
        JSONObject j = fetch(c, path, 30 * MIN);
        return new Page(parseVideos(j, false), nextToken(j));
    }

    /** Search results (100 quota units per page). */
    public static Page search(Context c, String query, String pageToken) throws ApiException {
        String path = "search?part=snippet&type=video&maxResults=24&videoEmbeddable=true&videoSyndicated=true"
                + "&q=" + enc(query)
                + "&fields=" + enc("nextPageToken,items(id(videoId),snippet(title,channelTitle,thumbnails(medium(url))))")
                + tokenParam(pageToken);
        JSONObject j = fetch(c, path, 30 * MIN);
        List<VideoItem> out = new ArrayList<VideoItem>();
        JSONArray a = j.optJSONArray("items");
        if (a != null) {
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                JSONObject idObj = o.optJSONObject("id");
                JSONObject sn = o.optJSONObject("snippet");
                if (idObj == null || sn == null) continue;
                String id = idObj.optString("videoId", "");
                if (id.length() != 11) continue;
                // search.list returns HTML-escaped titles (&amp; &#39; ...)
                out.add(new VideoItem(id,
                        Html.fromHtml(sn.optString("title", "")).toString(),
                        Html.fromHtml(sn.optString("channelTitle", "")).toString(),
                        thumbUrl(sn, "medium"), 0));
            }
        }
        return new Page(out, nextToken(j));
    }

    /**
     * "Shorts" feed. YouTube has NO official Shorts API, so this is an approximation:
     * search for recent short videos tagged #shorts (100 units), then keep only videos
     * of at most 3 minutes that can be embedded (1 unit).
     */
    public static Page shorts(Context c, String pageToken) throws ApiException {
        long day = 24L * 60L * 60L * 1000L;
        long since = (System.currentTimeMillis() / day - 14) * day; // stable for a whole day => cache friendly
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        String searchPath = "search?part=snippet&type=video&videoDuration=short&maxResults=40"
                + "&videoEmbeddable=true&videoSyndicated=true&q=" + enc("#shorts")
                + "&publishedAfter=" + enc(f.format(new Date(since)))
                + "&regionCode=" + Config.region()
                + "&fields=" + enc("nextPageToken,items(id(videoId))")
                + tokenParam(pageToken);
        JSONObject j = fetch(c, searchPath, 60 * MIN);
        String next = nextToken(j);

        StringBuilder ids = new StringBuilder();
        JSONArray a = j.optJSONArray("items");
        if (a != null) {
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                JSONObject idObj = o == null ? null : o.optJSONObject("id");
                String id = idObj == null ? "" : idObj.optString("videoId", "");
                if (id.length() == 11) {
                    if (ids.length() > 0) ids.append(',');
                    ids.append(id);
                }
            }
        }
        if (ids.length() == 0) {
            return new Page(new ArrayList<VideoItem>(), next);
        }
        String videosPath = "videos?part=snippet,contentDetails,status&id=" + ids
                + "&fields=" + enc("items(id,snippet(title,channelTitle,thumbnails(medium(url),high(url))),"
                + "status(embeddable),contentDetails(duration))");
        JSONObject d = fetch(c, videosPath, 60 * MIN);
        return new Page(parseVideos(d, true), next);
    }

    /** Text suitable for showing on the TV screen. */
    public static String friendly(ApiException e) {
        switch (e.kind) {
            case NO_KEY:
                return "No YouTube API key set.\nPress OK (or MENU) to type one in.\nSee the README for how to get a free key.";
            case OFFLINE:
                return "No internet connection.\nCheck the TV's network, then press OK to retry.";
            case QUOTA:
                return "Today's free YouTube quota is used up.\nIt resets at midnight Pacific Time.\nPress OK to retry later.";
            case BAD_KEY:
                return "YouTube rejected the API key.\nPress OK to enter a new key.";
            case NOT_ENABLED:
                return "\"YouTube Data API v3\" is not enabled for this key.\nEnable it in Google Cloud Console (see README).";
            case NETWORK:
                return "Could not reach YouTube.\nCheck the connection and the TV's date & time,\nthen press OK to retry.";
            case PARSE:
                return "YouTube sent an unexpected answer.\nPress OK to retry.";
            default:
                String m = e.getMessage();
                return "YouTube error" + (m == null || m.length() == 0 ? "." : ":\n" + m) + "\nPress OK to retry.";
        }
    }

    // ---------------------------------------------------------------- internals

    private static JSONObject fetch(Context c, String path, long ttlMs) throws ApiException {
        String key = Config.apiKey(c);
        if (key.length() == 0) {
            throw new ApiException(NO_KEY, "No API key");
        }
        String url = BASE + path;
        File cacheFile = cacheFile(c, url);
        String cached = readFresh(cacheFile, ttlMs);
        if (cached != null) {
            try {
                return new JSONObject(cached);
            } catch (JSONException ignored) {
                // fall through and re-download
            }
        }
        if (!Http.isOnline(c)) {
            throw new ApiException(OFFLINE, "Offline");
        }
        Http.Response r;
        try {
            r = Http.get(url + "&key=" + enc(key));
        } catch (IOException e) {
            throw new ApiException(NETWORK, e.getMessage() == null ? "Network error" : e.getMessage());
        }
        if (r.code != 200) {
            throw errorFrom(r);
        }
        try {
            JSONObject o = new JSONObject(r.body);
            writeCache(cacheFile, r.body);
            return o;
        } catch (JSONException e) {
            throw new ApiException(PARSE, "Bad response");
        }
    }

    private static ApiException errorFrom(Http.Response r) {
        String reason = "";
        String msg = "";
        try {
            JSONObject e = new JSONObject(r.body).getJSONObject("error");
            msg = e.optString("message", "");
            JSONArray ea = e.optJSONArray("errors");
            if (ea != null && ea.length() > 0) {
                reason = ea.getJSONObject(0).optString("reason", "");
            }
        } catch (Exception ignored) {
        }
        String rl = reason.toLowerCase(Locale.US);
        String ml = msg.toLowerCase(Locale.US);
        if (rl.contains("quota") || rl.contains("dailylimit") || rl.contains("ratelimit")) {
            return new ApiException(QUOTA, msg);
        }
        if (rl.contains("accessnotconfigured") || ml.contains("has not been used") || ml.contains("is disabled")) {
            return new ApiException(NOT_ENABLED, msg);
        }
        if (rl.contains("keyinvalid") || rl.contains("ipreferer") || ml.contains("api key")) {
            return new ApiException(BAD_KEY, msg);
        }
        return new ApiException(SERVER, "HTTP " + r.code + (msg.length() > 0 ? ": " + msg : ""));
    }

    private static List<VideoItem> parseVideos(JSONObject j, boolean shortsOnly) {
        List<VideoItem> out = new ArrayList<VideoItem>();
        JSONArray a = j.optJSONArray("items");
        if (a == null) return out;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            String id = o.optString("id", "");
            if (id.length() != 11) continue;
            JSONObject st = o.optJSONObject("status");
            if (st != null && !st.optBoolean("embeddable", true)) continue; // cannot be played in an embed
            JSONObject sn = o.optJSONObject("snippet");
            if (sn == null) continue;
            JSONObject cd = o.optJSONObject("contentDetails");
            int dur = cd == null ? 0 : parseDuration(cd.optString("duration", ""));
            if (shortsOnly && (dur <= 0 || dur > MAX_SHORT_SECONDS)) continue;
            out.add(new VideoItem(id, sn.optString("title", ""), sn.optString("channelTitle", ""),
                    thumbUrl(sn, shortsOnly ? "high" : "medium"), dur));
        }
        return out;
    }

    private static String thumbUrl(JSONObject snippet, String preferred) {
        JSONObject t = snippet.optJSONObject("thumbnails");
        if (t == null) return null;
        String[] order = {preferred, "medium", "high", "default"};
        for (String k : order) {
            JSONObject o = t.optJSONObject(k);
            if (o != null) {
                String u = o.optString("url", "");
                if (u.length() > 0) return u;
            }
        }
        return null;
    }

    static int parseDuration(String iso) {
        Matcher m = DURATION.matcher(iso == null ? "" : iso);
        if (!m.matches()) return 0;
        int h = m.group(1) == null ? 0 : Integer.parseInt(m.group(1));
        int mi = m.group(2) == null ? 0 : Integer.parseInt(m.group(2));
        int s = m.group(3) == null ? 0 : Integer.parseInt(m.group(3));
        return h * 3600 + mi * 60 + s;
    }

    private static String nextToken(JSONObject j) {
        String t = j.optString("nextPageToken", "");
        return t.length() == 0 ? null : t;
    }

    private static String tokenParam(String token) {
        return token == null ? "" : "&pageToken=" + enc(token);
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            return s;
        }
    }

    // ---------------------------------------------------------------- tiny disk cache

    private static File cacheFile(Context c, String url) {
        File dir = new File(c.getCacheDir(), "api");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return new File(dir, md5(url) + ".json");
    }

    private static String md5(String s) {
        try {
            byte[] d = MessageDigest.getInstance("MD5").digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) {
                sb.append(String.format("%02x", b & 0xff));
            }
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(s.hashCode());
        }
    }

    private static String readFresh(File f, long ttlMs) {
        try {
            if (!f.exists() || System.currentTimeMillis() - f.lastModified() > ttlMs) {
                return null;
            }
            FileInputStream in = new FileInputStream(f);
            try {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                return new String(out.toByteArray(), "UTF-8");
            } finally {
                in.close();
            }
        } catch (IOException e) {
            return null;
        }
    }

    private static void writeCache(File f, String body) {
        try {
            FileOutputStream out = new FileOutputStream(f);
            try {
                out.write(body.getBytes("UTF-8"));
            } finally {
                out.close();
            }
            // prune anything older than a day
            File[] all = f.getParentFile().listFiles();
            if (all != null) {
                long now = System.currentTimeMillis();
                for (File x : all) {
                    if (now - x.lastModified() > 24L * 60 * 60 * 1000) {
                        x.delete();
                    }
                }
            }
        } catch (IOException ignored) {
        }
    }
}
