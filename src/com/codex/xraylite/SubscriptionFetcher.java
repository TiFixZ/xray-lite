package com.codex.xraylite;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.Socket;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManagerFactory;

import android.content.Context;

final class SubscriptionFetcher {
    private static volatile SSLSocketFactory cachedTlsFactory;

    private SubscriptionFetcher() {}

    static final class Result {
        final String body;
        final long upload;
        final long download;
        final long total;
        final long expire;
        final String title;
        final String announce;
        final int updateInterval;

        Result(String body, long upload, long download, long total, long expire, String title,
                String announce, int updateInterval) {
            this.body = body;
            this.upload = upload;
            this.download = download;
            this.total = total;
            this.expire = expire;
            this.title = title;
            this.announce = announce;
            this.updateInterval = updateInterval;
        }
    }

    static String normalize(String value) {
        String result = value == null ? "" : value.trim();
        String prefix = "happ://add/";
        if (result.startsWith(prefix)) {
            result = result.substring(prefix.length());
        }
        return result;
    }

    static Result fetch(Context context, String source) throws Exception {
        URL url = new URL(normalize(source));
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        InputStream input = null;
        try {
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(30000);
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("Accept-Encoding", "identity");
            connection.setRequestProperty("User-Agent", "XrayLite/1.1 Android/4.1");
            if (connection instanceof HttpsURLConnection) {
                ((HttpsURLConnection) connection).setSSLSocketFactory(createTlsFactory(context));
            }
            int code = connection.getResponseCode();
            if (code < 200 || code >= 300) throw new Exception("HTTP " + code);
            long upload = 0;
            long download = 0;
            long totalBytes = 0;
            long expire = 0;
            String title = decodeHeader(connection.getHeaderField("Profile-Title"));
            String announce = decodeHeader(connection.getHeaderField("Announce"));
            int updateInterval = 0;
            try { updateInterval = Integer.parseInt(connection.getHeaderField("Profile-Update-Interval")); }
            catch (Exception ignored) {}
            String userInfo = connection.getHeaderField("Subscription-Userinfo");
            if (userInfo != null) {
                String[] fields = userInfo.split(";");
                for (int i = 0; i < fields.length; i++) {
                    String[] pair = fields[i].trim().split("=", 2);
                    if (pair.length != 2) continue;
                    try {
                        long value = Long.parseLong(pair[1].trim());
                        if ("upload".equalsIgnoreCase(pair[0].trim())) upload = value;
                        else if ("download".equalsIgnoreCase(pair[0].trim())) download = value;
                        else if ("total".equalsIgnoreCase(pair[0].trim())) totalBytes = value;
                        else if ("expire".equalsIgnoreCase(pair[0].trim())) expire = value;
                    } catch (NumberFormatException ignored) {}
                }
            }
            input = new BufferedInputStream(connection.getInputStream());
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int total = 0;
            int count;
            while ((count = input.read(buffer)) != -1) {
                total += count;
                if (total > 2 * 1024 * 1024) throw new Exception("Subscription is too large");
                output.write(buffer, 0, count);
            }
            String body = new String(output.toByteArray(), "UTF-8");
            return new Result(body, upload, download, totalBytes, expire, title, announce,
                    updateInterval);
        } finally {
            try { if (input != null) input.close(); } catch (Exception ignored) {}
            connection.disconnect();
        }
    }

    private static synchronized SSLSocketFactory createTlsFactory(Context context) throws Exception {
        if (cachedTlsFactory != null) return cachedTlsFactory;
        CertificateFactory factory = CertificateFactory.getInstance("X.509");
        InputStream input = context.getAssets().open("cacert.pem");
        ByteArrayOutputStream pemOutput = new ByteArrayOutputStream();
        byte[] pemBuffer = new byte[8192];
        int pemCount;
        while ((pemCount = input.read(pemBuffer)) != -1) {
            pemOutput.write(pemBuffer, 0, pemCount);
        }
        input.close();
        String pem = new String(pemOutput.toByteArray(), "US-ASCII");

        KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType());
        store.load(null, null);
        int index = 0;
        String begin = "-----BEGIN CERTIFICATE-----";
        String end = "-----END CERTIFICATE-----";
        int offset = 0;
        while (true) {
            int start = pem.indexOf(begin, offset);
            if (start < 0) break;
            int finish = pem.indexOf(end, start);
            if (finish < 0) break;
            finish += end.length();
            byte[] one = pem.substring(start, finish).getBytes("US-ASCII");
            try {
                Certificate certificate = factory.generateCertificate(new ByteArrayInputStream(one));
                store.setCertificateEntry("ca-" + index++, certificate);
            } catch (Exception ignored) {}
            offset = finish;
        }
        if (index == 0) throw new Exception("CA bundle is empty");
        TrustManagerFactory managers = TrustManagerFactory.getInstance(
                TrustManagerFactory.getDefaultAlgorithm());
        managers.init(store);
        SSLContext sslContext = SSLContext.getInstance("TLSv1.2");
        sslContext.init(null, managers.getTrustManagers(), null);
        cachedTlsFactory = new Tls12SocketFactory(sslContext.getSocketFactory());
        return cachedTlsFactory;
    }

    private static String decodeHeader(String value) {
        if (value == null) return null;
        try {
            if (value.indexOf('Ð') >= 0 || value.indexOf('Ñ') >= 0)
                return new String(value.getBytes("ISO-8859-1"), "UTF-8");
        } catch (Exception ignored) {}
        return value;
    }

    private static final class Tls12SocketFactory extends SSLSocketFactory {
        private final SSLSocketFactory delegate;

        Tls12SocketFactory(SSLSocketFactory delegate) {
            this.delegate = delegate;
        }

        private Socket enable(Socket socket) {
            if (socket instanceof SSLSocket) {
                ((SSLSocket) socket).setEnabledProtocols(new String[] { "TLSv1.2" });
            }
            return socket;
        }

        public String[] getDefaultCipherSuites() { return delegate.getDefaultCipherSuites(); }
        public String[] getSupportedCipherSuites() { return delegate.getSupportedCipherSuites(); }
        public Socket createSocket(Socket s, String h, int p, boolean c) throws java.io.IOException {
            return enable(delegate.createSocket(s, h, p, c));
        }
        public Socket createSocket(String h, int p) throws java.io.IOException {
            return enable(delegate.createSocket(h, p));
        }
        public Socket createSocket(String h, int p, java.net.InetAddress l, int lp) throws java.io.IOException {
            return enable(delegate.createSocket(h, p, l, lp));
        }
        public Socket createSocket(java.net.InetAddress h, int p) throws java.io.IOException {
            return enable(delegate.createSocket(h, p));
        }
        public Socket createSocket(java.net.InetAddress h, int p, java.net.InetAddress l, int lp) throws java.io.IOException {
            return enable(delegate.createSocket(h, p, l, lp));
        }
    }
}
