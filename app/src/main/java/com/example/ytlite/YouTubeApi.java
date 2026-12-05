package com.example.ytlite;

import android.content.Context;

import org.schabi.newpipe.extractor.Image;
import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.ListExtractor;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.StreamingService;
import org.schabi.newpipe.extractor.kiosk.KioskExtractor;
import org.schabi.newpipe.extractor.localization.ContentCountry;
import org.schabi.newpipe.extractor.localization.Localization;
import org.schabi.newpipe.extractor.search.SearchInfo;
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory;
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandler;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Browsing / search without any API key. Talks to YouTube through the NewPipe extractor library.
 * Keeps the same small interface as before (popular / search / shorts -> Page) so the screens did not change.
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

    private static final int MAX_SHORT_SECONDS = 180;
    private static final Pattern ID = Pattern.compile("(?:[?&]v=|/shorts/|youtu\\.be/)([A-Za-z0-9_-]{11})");

    /** "Next page" tokens handed to the screens. Small and bounded. */
    private abstract static class Cont {
        abstract ListExtractor.InfoItemsPage<? extends InfoItem> more(org.schabi.newpipe.extractor.Page p) throws Exception;
    }

    private static final Map<String, Object[]> TOKENS = new HashMap<String, Object[]>();
    private static int tokenCounter;
    private static boolean inited;

    private YouTubeApi() {
    }

    static synchronized void init() {
        if (!inited) {
            String r = Config.region();
            NewPipe.init(new AppDownloader(), new Localization("en", r), new ContentCountry(r));
            inited = true;
        }
    }

    private static synchronized String remember(Cont c, org.schabi.newpipe.extractor.Page p) {
        if (c == null || p == null || !org.schabi.newpipe.extractor.Page.isValid(p)) return null;
        if (TOKENS.size() > 60) TOKENS.clear();
        String t = "t" + (++tokenCounter);
        TOKENS.put(t, new Object[]{c, p});
        return t;
    }

    // ---------------------------------------------------------------- public API

    public static Page popular(Context c, String token) throws ApiException {
        check(c);
        if (hasKey() && (token == null || token.startsWith(API_TOKEN))) {
            try {
                return apiPopular(token);
            } catch (ApiException e) {
                if (token != null) throw e;   // fall through to the key-less routes on the first page
            }
        }
        if (token != null && token.startsWith(PIPED_TOKEN)) return new Page(new ArrayList<VideoItem>(), null);
        try {
            init();
            final StreamingService yt = ServiceList.YouTube;
            if (token != null) return resume(token, false);
            try {
                final KioskExtractor<?> ke = yt.getKioskList().getDefaultKioskExtractor();
                ke.fetchPage();
                ListExtractor.InfoItemsPage<? extends InfoItem> p = ke.getInitialPage();
                List<VideoItem> items = convert(p.getItems(), false);
                if (!items.isEmpty()) {
                    return new Page(items, remember(new Cont() {
                        @Override
                        ListExtractor.InfoItemsPage<? extends InfoItem> more(org.schabi.newpipe.extractor.Page pg) throws Exception {
                            return ke.getPage(pg);
                        }
                    }, p.getNextPage()));
                }
            } catch (Exception ignored) {
                // YouTube removed its Trending page; fall back to a search below.
            }
            return searchInternal("popular videos today", false);
        } catch (ApiException e) {
            throw e;
        } catch (Throwable t) {
            return pipedOr(null, false, t);
        }
    }

    public static Page search(Context c, String query, String token) throws ApiException {
        check(c);
        if (hasKey() && (token == null || token.startsWith(API_TOKEN))) {
            try {
                return apiSearch(query, token, false);
            } catch (ApiException e) {
                if (token != null) throw e;
            }
        }
        if (token != null && token.startsWith(PIPED_TOKEN)) return new Page(new ArrayList<VideoItem>(), null);
        try {
            init();
            if (token != null) return resume(token, false);
            return searchInternal(query, false);
        } catch (ApiException e) {
            throw e;
        } catch (Throwable t) {
            return pipedOr(query, false, t);
        }
    }

    /** YouTube has no Shorts API: this is a search for #shorts, kept to videos of 3 minutes or less. */
    public static Page shorts(Context c, String token) throws ApiException {
        check(c);
        if (hasKey() && (token == null || token.startsWith(API_TOKEN))) {
            try {
                return apiSearch("#shorts", token, true);
            } catch (ApiException e) {
                if (token != null) throw e;
            }
        }
        if (token != null && token.startsWith(PIPED_TOKEN)) return new Page(new ArrayList<VideoItem>(), null);
        try {
            init();
            if (token != null) return resume(token, true);
            return searchInternal("#shorts", true);
        } catch (ApiException e) {
            throw e;
        } catch (Throwable t) {
            return pipedOr("#shorts", true, t);
        }
    }

    public static String friendly(ApiException e) {
        switch (e.kind) {
            case OFFLINE:
                return "No internet connection.\nCheck the TV's network, then press OK to retry.";
            case NETWORK:
                return "Could not reach YouTube.\n" + e.getMessage() + "\nPress OK to retry.";
            case QUOTA:
                return "The YouTube API daily limit is used up.\nIt resets once a day. Press OK to retry.";
            case BAD_KEY:
                return "The YouTube API key is not accepted.\nCheck the YOUTUBE_API_KEY secret.";
            case NOT_ENABLED:
                return "YouTube Data API v3 is not enabled (or the key is restricted).\n" + e.getMessage();
            case PARSE:
                return "YouTube sent an unexpected answer.\nPress OK to retry.";
            default:
                String m = e.getMessage();
                return "YouTube error" + (m == null || m.length() == 0 ? "." : ":\n" + m) + "\nPress OK to retry.";
        }
    }

    // ---------------------------------------------------------------- official YouTube Data API v3 (needs a key)
    // Used for the home list, search and Shorts: it is an official API, so YouTube does not block the TV for it.
    // (It cannot give video files, those still come from StreamResolver.)

    private static final String API_TOKEN = "api:";
    private static final String PIPED_TOKEN = "pp:";
    private static final String API = "https://www.googleapis.com/youtube/v3/";

    private static boolean hasKey() {
        return BuildConfig.YOUTUBE_API_KEY != null && BuildConfig.YOUTUBE_API_KEY.length() > 10;
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    private static JSONObject apiGet(String path, String params) throws ApiException {
        try {
            Http.Response r = Http.get(API + path + "?" + params + "&key=" + enc(BuildConfig.YOUTUBE_API_KEY), 15000);
            if (r.code == 200) return new JSONObject(r.body);
            String reason = "", msg = "";
            try {
                JSONObject e = new JSONObject(r.body).getJSONObject("error");
                msg = e.optString("message", "");
                JSONArray es = e.optJSONArray("errors");
                if (es != null && es.length() > 0) reason = es.getJSONObject(0).optString("reason", "");
            } catch (Exception ignored) {
            }
            if (reason.contains("uota") || reason.contains("imitExceeded")) throw new ApiException(QUOTA, msg);
            if (reason.equals("keyInvalid") || (reason.equals("badRequest") && msg.toLowerCase().contains("key")))
                throw new ApiException(BAD_KEY, msg);
            if (reason.equals("accessNotConfigured") || reason.equals("forbidden") || reason.contains("Blocked")
                    || reason.equals("ipRefererBlocked"))
                throw new ApiException(NOT_ENABLED, clip(msg));
            throw new ApiException(SERVER, "HTTP " + r.code + " " + clip(msg));
        } catch (ApiException e) {
            throw e;
        } catch (java.io.IOException e) {
            throw new ApiException(NETWORK, String.valueOf(e.getMessage()));
        } catch (Exception e) {
            throw new ApiException(PARSE, String.valueOf(e.getMessage()));
        }
    }

    private static String clip(String m) {
        return m == null ? "" : (m.length() > 140 ? m.substring(0, 140) : m);
    }

    private static Page apiPopular(String token) throws ApiException {
        String pt = token == null ? "" : "&pageToken=" + enc(token.substring(API_TOKEN.length()));
        JSONObject o;
        try {
            o = apiGet("videos", "part=snippet,contentDetails&chart=mostPopular&maxResults=24&regionCode="
                    + enc(Config.region()) + pt);
        } catch (ApiException e) {
            if (e.kind != SERVER && e.kind != NOT_ENABLED) throw e;
            o = apiGet("videos", "part=snippet,contentDetails&chart=mostPopular&maxResults=24&regionCode=US" + pt);
        }
        return apiPage(o, false);
    }

    private static Page apiSearch(String query, String token, boolean shortsOnly) throws ApiException {
        String pt = token == null ? "" : "&pageToken=" + enc(token.substring(API_TOKEN.length()));
        // step 1: ids only (search costs 100 quota units per call, so ask for as many as allowed)
        JSONObject s = apiGet("search", "part=id&type=video&maxResults=" + (shortsOnly ? 40 : 24)
                + "&q=" + enc(query) + (shortsOnly ? "&videoDuration=short" : "") + "&safeSearch=none" + pt);
        JSONArray its = s.optJSONArray("items");
        StringBuilder ids = new StringBuilder();
        if (its != null) {
            for (int i = 0; i < its.length(); i++) {
                JSONObject id = its.optJSONObject(i) == null ? null : its.optJSONObject(i).optJSONObject("id");
                if (id == null || id.optString("videoId", "").length() != 11) continue;
                if (ids.length() > 0) ids.append(',');
                ids.append(id.optString("videoId"));
            }
        }
        if (ids.length() == 0) return new Page(new ArrayList<VideoItem>(), null);
        // step 2: title / channel / thumbnail / duration for those ids (1 quota unit)
        JSONObject v = apiGet("videos", "part=snippet,contentDetails&id=" + enc(ids.toString()));
        String next = s.optString("nextPageToken", "");
        JSONObject fake = new JSONObject();
        try {
            fake.put("items", v.optJSONArray("items"));
            if (next.length() > 0) fake.put("nextPageToken", next);
        } catch (Exception ignored) {
        }
        return apiPage(fake, shortsOnly);
    }

    private static Page apiPage(JSONObject o, boolean shortsOnly) {
        List<VideoItem> out = new ArrayList<VideoItem>();
        JSONArray items = o.optJSONArray("items");
        if (items != null) {
            for (int i = 0; i < items.length(); i++) {
                JSONObject it = items.optJSONObject(i);
                if (it == null) continue;
                String id = it.optString("id", "");
                JSONObject sn = it.optJSONObject("snippet");
                JSONObject cd = it.optJSONObject("contentDetails");
                if (id.length() != 11 || sn == null || cd == null) continue;
                int dur = isoSeconds(cd.optString("duration", ""));
                if (dur <= 0) continue; // live / upcoming
                if (shortsOnly && dur > MAX_SHORT_SECONDS) continue;
                String thumb = null;
                JSONObject th = sn.optJSONObject("thumbnails");
                if (th != null) {
                    String[] order = {"medium", "high", "standard", "default"};
                    for (String k : order) {
                        JSONObject t = th.optJSONObject(k);
                        if (t != null && t.optString("url", "").length() > 0) {
                            thumb = t.optString("url");
                            break;
                        }
                    }
                }
                out.add(new VideoItem(id, sn.optString("title", ""), sn.optString("channelTitle", ""), thumb, dur));
            }
        }
        String next = o.optString("nextPageToken", "");
        return new Page(out, next.length() > 0 ? API_TOKEN + next : null);
    }

    /** "PT1H2M3S" -> seconds. */
    static int isoSeconds(String d) {
        Matcher m = Pattern.compile("^P(?:(\\d+)D)?(?:T(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?)?$").matcher(d == null ? "" : d);
        if (!m.matches()) return 0;
        int days = m.group(1) == null ? 0 : Integer.parseInt(m.group(1));
        int h = m.group(2) == null ? 0 : Integer.parseInt(m.group(2));
        int mi = m.group(3) == null ? 0 : Integer.parseInt(m.group(3));
        int sec = m.group(4) == null ? 0 : Integer.parseInt(m.group(4));
        return days * 86400 + h * 3600 + mi * 60 + sec;
    }

    // ---------------------------------------------------------------- last resort: Piped servers (no key, no direct YouTube access)

    private static Page pipedOr(String query, boolean shortsOnly, Throwable original) throws ApiException {
        try {
            String body;
            if (query == null) {
                try {
                    body = StreamResolver.pipedJson("/trending?region=" + enc(Config.region()));
                } catch (Exception e) {
                    body = StreamResolver.pipedJson("/search?q=" + enc("popular videos today") + "&filter=videos");
                }
            } else {
                body = StreamResolver.pipedJson("/search?q=" + enc(query) + "&filter=videos");
            }
            JSONArray arr = body.startsWith("[") ? new JSONArray(body) : new JSONObject(body).optJSONArray("items");
            List<VideoItem> out = new ArrayList<VideoItem>();
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    String id = idOf(o.optString("url", ""));
                    int dur = o.optInt("duration", 0);
                    if (id == null || dur <= 0) continue;
                    if (shortsOnly && dur > MAX_SHORT_SECONDS) continue;
                    out.add(new VideoItem(id, o.optString("title", ""), o.optString("uploaderName", ""),
                            o.optString("thumbnail", null), dur));
                }
            }
            if (out.isEmpty()) throw wrap(original);
            return new Page(out, null);
        } catch (ApiException e) {
            throw e;
        } catch (Throwable t) {
            throw wrap(original);
        }
    }

    // ---------------------------------------------------------------- internals

    private static void check(Context c) throws ApiException {
        if (!Http.isOnline(c)) throw new ApiException(OFFLINE, "Offline");
    }

    static ApiException wrap(Throwable t) {
        if (t instanceof java.io.IOException) {
            return new ApiException(NETWORK, String.valueOf(t.getMessage()));
        }
        String m = t.getMessage();
        return new ApiException(SERVER, t.getClass().getSimpleName() + (m == null ? "" : ": " + m));
    }

    private static Page searchInternal(final String query, boolean shortsOnly) throws Exception {
        final StreamingService yt = ServiceList.YouTube;
        final SearchQueryHandler h = yt.getSearchQHFactory().fromQuery(query,
                Collections.singletonList(YoutubeSearchQueryHandlerFactory.VIDEOS), "");
        SearchInfo info = SearchInfo.getInfo(yt, h);
        List<VideoItem> items = convert(info.getRelatedItems(), shortsOnly);
        org.schabi.newpipe.extractor.Page next = info.getNextPage();
        Cont cont = new Cont() {
            @Override
            ListExtractor.InfoItemsPage<? extends InfoItem> more(org.schabi.newpipe.extractor.Page pg) throws Exception {
                return SearchInfo.getMoreItems(yt, h, pg);
            }
        };
        int guard = 0;
        while (shortsOnly && items.size() < 12 && next != null && org.schabi.newpipe.extractor.Page.isValid(next) && guard++ < 3) {
            ListExtractor.InfoItemsPage<? extends InfoItem> more = cont.more(next);
            items.addAll(convert(more.getItems(), true));
            next = more.getNextPage();
        }
        return new Page(items, remember(cont, next));
    }

    private static Page resume(String token, boolean shortsOnly) throws Exception {
        Object[] o;
        synchronized (YouTubeApi.class) {
            o = TOKENS.get(token);
        }
        if (o == null) return new Page(new ArrayList<VideoItem>(), null);
        Cont cont = (Cont) o[0];
        org.schabi.newpipe.extractor.Page p = (org.schabi.newpipe.extractor.Page) o[1];
        ListExtractor.InfoItemsPage<? extends InfoItem> more = cont.more(p);
        List<VideoItem> items = convert(more.getItems(), shortsOnly);
        return new Page(items, remember(cont, more.getNextPage()));
    }

    private static List<VideoItem> convert(List<? extends InfoItem> in, boolean shortsOnly) {
        List<VideoItem> out = new ArrayList<VideoItem>();
        if (in == null) return out;
        for (InfoItem it : in) {
            if (!(it instanceof StreamInfoItem)) continue;
            StreamInfoItem s = (StreamInfoItem) it;
            String id = idOf(s.getUrl());
            if (id == null) continue;
            long dur = s.getDuration();
            if (dur <= 0) continue; // live streams / unknown
            if (shortsOnly && dur > MAX_SHORT_SECONDS) continue;
            out.add(new VideoItem(id, s.getName(), s.getUploaderName(), thumb(s.getThumbnails()), (int) dur));
        }
        return out;
    }

    public static String idOf(String url) {
        if (url == null) return null;
        Matcher m = ID.matcher(url);
        return m.find() ? m.group(1) : null;
    }

    /** Smallest thumbnail that is still at least 180 px tall (saves memory on a 512 MB TV). */
    private static String thumb(List<Image> imgs) {
        if (imgs == null || imgs.isEmpty()) return null;
        Image best = null;
        for (Image i : imgs) {
            if (best == null) {
                best = i;
                continue;
            }
            int bh = best.getHeight(), ih = i.getHeight();
            boolean bestOk = bh >= 180, iOk = ih >= 180;
            if (iOk && !bestOk) best = i;
            else if (iOk && bestOk && ih < bh) best = i;
            else if (!iOk && !bestOk && ih > bh) best = i;
        }
        return best.getUrl();
    }
}
