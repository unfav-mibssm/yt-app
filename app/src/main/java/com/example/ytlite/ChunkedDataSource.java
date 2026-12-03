package com.example.ytlite;

import android.net.Uri;

import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.upstream.DataSource;
import com.google.android.exoplayer2.upstream.DataSpec;
import com.google.android.exoplayer2.upstream.DefaultHttpDataSource;
import com.google.android.exoplayer2.upstream.TransferListener;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * YouTube's video servers throttle or refuse one huge request. For googlevideo.com URLs this reads the file
 * in 8 MB pieces (using the "range" URL parameter, like NewPipe does). Any other URL is passed straight through.
 */
final class ChunkedDataSource implements DataSource {
    private static final long CHUNK = 8L * 1024 * 1024;

    static final class Factory implements DataSource.Factory {
        private final DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                .setUserAgent(AppDownloader.USER_AGENT)
                .setConnectTimeoutMs(20000)
                .setReadTimeoutMs(30000)
                .setAllowCrossProtocolRedirects(true);

        @Override
        public DataSource createDataSource() {
            return new ChunkedDataSource(http);
        }
    }

    private final DefaultHttpDataSource.Factory http;
    private final List<TransferListener> listeners = new ArrayList<TransferListener>();
    private DataSource upstream;
    private DataSpec spec;
    private boolean chunked;
    private long pos, end, chunkEnd;

    private ChunkedDataSource(DefaultHttpDataSource.Factory http) {
        this.http = http;
    }

    @Override
    public void addTransferListener(TransferListener l) {
        listeners.add(l);
    }

    private DataSource create() {
        DataSource d = http.createDataSource();
        for (TransferListener l : listeners) d.addTransferListener(l);
        return d;
    }

    @Override
    public long open(DataSpec ds) throws IOException {
        spec = ds;
        Uri u = ds.uri;
        String host = u.getHost();
        chunked = host != null && host.endsWith("googlevideo.com") && u.getQueryParameter("range") == null;
        if (!chunked) {
            upstream = create();
            return upstream.open(ds);
        }
        long clen = -1;
        try {
            String s = u.getQueryParameter("clen");
            if (s != null) clen = Long.parseLong(s);
        } catch (NumberFormatException ignored) {
        }
        pos = ds.position;
        if (ds.length != C.LENGTH_UNSET) end = pos + ds.length;
        else end = clen > 0 ? clen : C.LENGTH_UNSET;
        openChunk();
        return end == C.LENGTH_UNSET ? C.LENGTH_UNSET : end - pos;
    }

    private void openChunk() throws IOException {
        if (upstream != null) {
            try {
                upstream.close();
            } catch (IOException ignored) {
            }
        }
        long len = CHUNK;
        if (end != C.LENGTH_UNSET) len = Math.min(len, end - pos);
        chunkEnd = pos + len;
        Uri nu = spec.uri.buildUpon().appendQueryParameter("range", pos + "-" + (chunkEnd - 1)).build();
        DataSpec ns = spec.buildUpon().setUri(nu).setPosition(0).setLength(C.LENGTH_UNSET).build();
        upstream = create();
        upstream.open(ns);
    }

    @Override
    public int read(byte[] buf, int off, int len) throws IOException {
        if (!chunked) return upstream.read(buf, off, len);
        if (len == 0) return 0;
        while (true) {
            if (end != C.LENGTH_UNSET && pos >= end) return C.RESULT_END_OF_INPUT;
            int n = upstream.read(buf, off, len);
            if (n == C.RESULT_END_OF_INPUT) {
                if (pos < chunkEnd) return C.RESULT_END_OF_INPUT; // real end of file
                openChunk();
                continue;
            }
            pos += n;
            return n;
        }
    }

    @Override
    public Uri getUri() {
        return upstream == null ? null : spec.uri;
    }

    @Override
    public Map<String, List<String>> getResponseHeaders() {
        return Collections.emptyMap();
    }

    @Override
    public void close() throws IOException {
        if (upstream != null) {
            try {
                upstream.close();
            } finally {
                upstream = null;
            }
        }
    }
}
