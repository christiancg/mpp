package org.ccg.mpp.simplejs.host;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

public record TlsSettings(String serverName, String caPem, boolean rejectUnauthorized) {
    private static final String TLS = "TLS";

    public String serverNameOr(String host) {
        return serverName == null || serverName.isBlank() ? host : serverName;
    }

    SSLSocketFactory socketFactory() throws GeneralSecurityException, IOException {
        return sslContext().getSocketFactory();
    }

    SSLContext sslContext() throws GeneralSecurityException, IOException {
        if (!rejectUnauthorized) {
            return contextTrusting(new TrustManager[]{new AcceptingTrustManager()});
        }
        if (caPem == null || caPem.isBlank()) {
            return SSLContext.getDefault();
        }
        final var factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        factory.init(trustStoreOf(caPem));
        return contextTrusting(factory.getTrustManagers());
    }

    private static SSLContext contextTrusting(TrustManager[] managers) throws GeneralSecurityException {
        final var context = SSLContext.getInstance(TLS);
        context.init(null, managers, null);
        return context;
    }

    private static KeyStore trustStoreOf(String pem) throws GeneralSecurityException, IOException {
        final var certificates = CertificateFactory.getInstance("X.509")
                .generateCertificates(new ByteArrayInputStream(pem.getBytes(StandardCharsets.US_ASCII)));
        if (certificates.isEmpty()) {
            throw new GeneralSecurityException("no certificate in the ca option");
        }
        final var store = KeyStore.getInstance(KeyStore.getDefaultType());
        store.load(null, null);
        var index = 0;
        for (final var certificate : certificates) {
            store.setCertificateEntry("ca-" + index++, certificate);
        }
        return store;
    }

    private static final class AcceptingTrustManager implements X509TrustManager {
        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            throw new CertificateException("client certificates are never checked here");
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            if (chain == null || chain.length == 0) {
                throw new CertificateException("the server sent no certificate");
            }
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return new X509Certificate[0];
        }
    }
}
