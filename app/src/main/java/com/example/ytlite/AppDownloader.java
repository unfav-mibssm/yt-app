package com.example.ytlite;

import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/** Network layer for the extractor, built on HttpURLConnection (TLS 1.2 is enabled globally in LiteApp). */
public final class AppDownloader extends Downloader {
    public static final String USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0";

    @Override
    public Response execute(Request request) throws IOException, ReCaptchaException {
        String method = request.httpMethod();
        byte[] data = request.dataToSend();
        HttpURLConnection c = Http.open(request.url());
        c.setConnectTimeout(20000);
        c.setReadTimeout(30000);
        try {
            c.setRequestMethod(method);
            c.setRequestProperty("User-Agent", USER_AGENT);
            for (Map.Entry<String, List<String>> e : request.headers().entrySet()) {
                String name = e.getKey();
                c.setRequestProperty(name, "");
                for (String v : e.getValue()) {
                    c.addRequestProperty(name, v);
                }
            }
            if (data != null) {
                c.setDoOutput(true);
                c.setFixedLengthStreamingMode(data.length);
                OutputStream o = c.getOutputStream();
                o.write(data);
                o.close();
            }
            int code = c.getResponseCode();
            if (code == 429) {
                throw new ReCaptchaException("Too many requests (429)", request.url());
            }
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            String body = "";
            if (in != null) {
                if ("gzip".equalsIgnoreCase(c.getContentEncoding())) {
                    in = new GZIPInputStream(in);
                }
                ByteArrayOutputStream out = new ByteArrayOutputStream(64 * 1024);
                byte[] buf = new byte[16 * 1024];
                int n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                    if (out.size() > 12 * 1024 * 1024) throw new IOException("Response too large");
                }
                in.close();
                body = new String(out.toByteArray(), "UTF-8");
            }
            if (request.url().contains("/youtubei/") && body.trim().startsWith("<")) {
                throw new IOException("HTTP " + code + " from YouTube [tls:" + Http.tlsMode + ", android "
                        + android.os.Build.VERSION.SDK_INT + "]: " + readable(body));
            }
            Map<String, List<String>> headers = new HashMap<String, List<String>>();
            for (Map.Entry<String, List<String>> e : c.getHeaderFields().entrySet()) {
                if (e.getKey() != null) headers.put(e.getKey(), new ArrayList<String>(e.getValue()));
            }
            return new Response(code, c.getResponseMessage(), headers, body, c.getURL().toString());
        } finally {
            c.disconnect();
        }
    }

    /** Turns an HTML error page into a short plain-text message. */
    private static String readable(String html) {
        String t = html.replaceAll("(?is)<style.*?</style>", " ")
                .replaceAll("(?is)<script.*?</script>", " ")
                .replaceAll("(?is)<[^>]*>", " ")
                .replaceAll("\\s+", " ").trim();
        return t.length() > 260 ? t.substring(0, 260) : t;
    }
}
