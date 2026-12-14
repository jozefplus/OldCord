package com.s1cord;

import android.content.Context;
import android.util.Base64;

import org.conscrypt.Conscrypt;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.security.KeyStore;
import java.security.Provider;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManagerFactory;

/** Modern TLS (BoringSSL via Conscrypt, TLS 1.3) + bundled Mozilla CA store for Android 4.4. */
public class Tls {
    private static SSLSocketFactory factory;
    private static HostnameVerifier verifier;
    private static Exception error;

    public static synchronized void init(Context c) {
        if (factory != null) return;
        try {
            Provider p = Conscrypt.newProviderBuilder().provideTrustManager(true).build();
            KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
            ks.load(null, null);
            CertificateFactory cf = CertificateFactory.getInstance("X.509");
            InputStream in = c.getAssets().open("cacert.pem");
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            String pem = bo.toString("UTF-8");
            int i = 0, pos = 0;
            while (true) {
                int b = pem.indexOf("-----BEGIN CERTIFICATE-----", pos);
                if (b < 0) break;
                int e = pem.indexOf("-----END CERTIFICATE-----", b);
                if (e < 0) break;
                String body = pem.substring(b + 27, e).replaceAll("\\s", "");
                pos = e + 25;
                try {
                    byte[] der = Base64.decode(body, Base64.DEFAULT);
                    Certificate cert = cf.generateCertificate(new ByteArrayInputStream(der));
                    ks.setCertificateEntry("ca" + (i++), cert);
                } catch (Exception ignored) {
                }
            }
            TrustManagerFactory tmf = TrustManagerFactory.getInstance("PKIX");
            tmf.init(ks);
            SSLContext ctx = SSLContext.getInstance("TLS", p);
            ctx.init(null, tmf.getTrustManagers(), null);
            factory = ctx.getSocketFactory();
            verifier = javax.net.ssl.HttpsURLConnection.getDefaultHostnameVerifier();
        } catch (Exception e) {
            error = e;
        }
    }

    public static synchronized SSLSocketFactory factory() throws Exception {
        if (factory == null) throw new Exception("TLS init failed: " + error);
        return factory;
    }

    public static HostnameVerifier verifier() {
        return verifier;
    }
}
