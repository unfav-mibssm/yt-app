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
            throw wrap(t);
        }
    }

    public static Page search(Context c, String query, String token) throws ApiException {
        check(c);
        try {
            init();
            if (token != null) return resume(token, false);
            return searchInternal(query, false);
        } catch (ApiException e) {
            throw e;
        } catch (Throwable t) {
            throw wrap(t);
        }
    }

    /** YouTube has no Shorts API: this is a search for #shorts, kept to videos of 3 minutes or less. */
    public static Page shorts(Context c, String token) throws ApiException {
        check(c);
        try {
            init();
            if (token != null) return resume(token, true);
            return searchInternal("#shorts", true);
        } catch (ApiException e) {
            throw e;
        } catch (Throwable t) {
            throw wrap(t);
        }
    }

    public static String friendly(ApiException e) {
        switch (e.kind) {
            case OFFLINE:
                return "No internet connection.\nCheck the TV's network, then press OK to retry.";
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
