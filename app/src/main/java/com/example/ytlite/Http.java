package com.example.ytlite;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.Build;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URL;
import java.security.KeyStore;
import java.security.Provider;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Collection;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/** Minimal HTTPS helper that works on Android 4.4 (TLS 1.2 must be switched on manually there). */
public final class Http {
    public static final class Response {
        public final int code;
        public final String body;

        Response(int code, String body) {
            this.code = code;
            this.body = body;
        }
    }

    private static SSLSocketFactory tlsFactory;
    private static boolean tlsTried;
    /** Shown in error messages so we can see which TLS stack was used. */
    public static String tlsMode = "system";

    private Http() {
    }

    public static boolean isOnline(Context c) {
        try {
            ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkInfo ni = cm.getActiveNetworkInfo();
            return ni != null && ni.isConnected();
        } catch (Exception e) {
            return true; // Do not block requests if the check itself fails.
        }
    }

    /** Makes every HttpsURLConnection in the process (incl. the player's) speak TLS 1.2 on Android 4.4. */
    public static void installDefaultTls() {
        if (Build.VERSION.SDK_INT < 21) {
            SSLSocketFactory f = factory();
            if (f != null) {
                HttpsURLConnection.setDefaultSSLSocketFactory(f);
            }
        }
    }

    public static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        if (c instanceof HttpsURLConnection && Build.VERSION.SDK_INT < 21) {
            SSLSocketFactory f = factory();
            if (f != null) {
                ((HttpsURLConnection) c).setSSLSocketFactory(f);
            }
        }
        c.setConnectTimeout(12000);
        c.setReadTimeout(15000);
        return c;
    }

    public static Response get(String url) throws IOException {
        return get(url, 12000);
    }

    public static Response get(String url, int timeoutMs) throws IOException {
        HttpURLConnection c = open(url);
        c.setConnectTimeout(timeoutMs);
        c.setReadTimeout(timeoutMs);
        c.setRequestProperty("User-Agent", AppDownloader.USER_AGENT);
        c.setRequestProperty("Accept", "application/json, */*");
        try {
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            String body = in == null ? "" : new String(readAll(in, 2 * 1024 * 1024), "UTF-8");
            return new Response(code, body);
        } finally {
            c.disconnect();
        }
    }

    public static byte[] getBytes(String url, int limit) throws IOException {
        HttpURLConnection c = open(url);
        try {
            if (c.getResponseCode() != 200) {
                return null;
            }
            return readAll(c.getInputStream(), limit);
        } finally {
            c.disconnect();
        }
    }

    private static byte[] readAll(InputStream in, int limit) throws IOException {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream(16 * 1024);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
                if (out.size() > limit) {
                    throw new IOException("Response too large");
                }
            }
            return out.toByteArray();
        } finally {
            try {
                in.close();
            } catch (IOException ignored) {
            }
        }
    }

    /**
     * Android 4.4 does not know newer root certificates (e.g. Let's Encrypt's ISRG Root X1), so servers using them
     * fail with "Trust anchor for certification path not found". We trust the system roots AND a bundled
     * copy of the Mozilla root list (res/raw/cacerts.pem).
     */
    private static TrustManager[] trustManagers() {
        try {
            TrustManagerFactory sysF = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            sysF.init((KeyStore) null);
            final X509TrustManager sys = firstX509(sysF.getTrustManagers());

            KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
            ks.load(null, null);
            InputStream in = LiteApp.get().getResources().openRawResource(R.raw.cacerts);
            try {
                Collection<?> certs = CertificateFactory.getInstance("X.509").generateCertificates(in);
                int i = 0;
                for (Object o : certs) ks.setCertificateEntry("b" + (i++), (X509Certificate) o);
            } finally {
                in.close();
            }
            TrustManagerFactory extraF = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            extraF.init(ks);
            final X509TrustManager extra = firstX509(extraF.getTrustManagers());
            if (sys == null || extra == null) return null;

            return new TrustManager[]{new X509TrustManager() {
                @Override
                public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                    sys.checkClientTrusted(chain, authType);
                }

                @Override
                public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                    try {
                        sys.checkServerTrusted(chain, authType);
                    } catch (CertificateException e) {
                        extra.checkServerTrusted(chain, authType);
                    }
                }

                @Override
                public X509Certificate[] getAcceptedIssuers() {
                    X509Certificate[] a = sys.getAcceptedIssuers(), b = extra.getAcceptedIssuers();
                    X509Certificate[] r = new X509Certificate[a.length + b.length];
                    System.arraycopy(a, 0, r, 0, a.length);
                    System.arraycopy(b, 0, r, a.length, b.length);
                    return r;
                }
            }};
        } catch (Throwable t) {
            return null; // fall back to the system store only
        }
    }

    private static X509TrustManager firstX509(TrustManager[] tms) {
        for (TrustManager t : tms) if (t instanceof X509TrustManager) return (X509TrustManager) t;
        return null;
    }

    private static synchronized SSLSocketFactory factory() {
        if (!tlsTried) {
            tlsTried = true;
            try {
                Provider p = org.conscrypt.Conscrypt.newProvider();
                SSLContext ctx = SSLContext.getInstance("TLS", p);
                ctx.init(null, trustManagers(), null);
                tlsFactory = ctx.getSocketFactory();
                tlsMode = "conscrypt";
            } catch (Throwable e) {
                try {
                    SSLContext ctx = SSLContext.getInstance("TLSv1.2");
                    ctx.init(null, trustManagers(), null);
                    tlsFactory = new Tls12SocketFactory(ctx.getSocketFactory());
                    tlsMode = "system-tls12";
                } catch (Exception e2) {
                    tlsFactory = null;
                }
            }
        }
        return tlsFactory;
    }

    /** Wraps the default factory and enables TLS 1.1/1.2 (disabled by default on API 16-19). */
    private static final class Tls12SocketFactory extends SSLSocketFactory {
        private final SSLSocketFactory d;

        Tls12SocketFactory(SSLSocketFactory delegate) {
            this.d = delegate;
        }

        private Socket patch(Socket s) {
            if (s instanceof SSLSocket) {
                try {
                    ((SSLSocket) s).setEnabledProtocols(new String[]{"TLSv1.2", "TLSv1.1", "TLSv1"});
                } catch (Exception ignored) {
                }
            }
            return s;
        }

        @Override
        public String[] getDefaultCipherSuites() {
            return d.getDefaultCipherSuites();
        }

        @Override
        public String[] getSupportedCipherSuites() {
            return d.getSupportedCipherSuites();
        }

        @Override
        public Socket createSocket(Socket s, String host, int port, boolean autoClose) throws IOException {
            return patch(d.createSocket(s, host, port, autoClose));
        }

        @Override
        public Socket createSocket(String host, int port) throws IOException {
            return patch(d.createSocket(host, port));
        }

        @Override
        public Socket createSocket(String host, int port, InetAddress localHost, int localPort) throws IOException {
            return patch(d.createSocket(host, port, localHost, localPort));
        }

        @Override
        public Socket createSocket(InetAddress host, int port) throws IOException {
            return patch(d.createSocket(host, port));
        }

        @Override
        public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort)
                throws IOException {
            return patch(d.createSocket(address, port, localAddress, localPort));
        }
    }
}
