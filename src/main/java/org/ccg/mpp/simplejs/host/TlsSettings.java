package org.ccg.mpp.simplejs.host;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Collection;
import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

public record TlsSettings(String serverName, String caPem, boolean rejectUnauthorized, String certPem, String keyPem) {
    private static final String TLS = "TLS";

    public TlsSettings(String serverName, String caPem, boolean rejectUnauthorized) {
        this(serverName, caPem, rejectUnauthorized, null, null);
    }

    public String serverNameOr(String host) {
        return serverName == null || serverName.isBlank() ? host : serverName;
    }

    SSLSocketFactory socketFactory() throws GeneralSecurityException, IOException {
        return sslContext().getSocketFactory();
    }

    public boolean presentsCertificate() {
        return certPem != null && keyPem != null;
    }

    SSLContext sslContext() throws GeneralSecurityException, IOException {
        final var keys = presentsCertificate() ? new KeyManager[]{clientKeys()} : null;
        if (!rejectUnauthorized) {
            return context(keys, new TrustManager[]{new AcceptingTrustManager()});
        }
        if (caPem() == null || caPem().isBlank()) {
            return keys == null ? SSLContext.getDefault() : context(keys, null);
        }
        final var factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        factory.init(trustStoreOf(caPem));
        return context(keys, factory.getTrustManagers());
    }

    private ClientKeyManager clientKeys() throws GeneralSecurityException {
        final var chain = certificatesOf(certPem, "cert").stream().map(X509Certificate.class::cast)
                .toArray(X509Certificate[]::new);
        return ClientKeyManager.of(PemPrivateKey.parse(keyPem), chain);
    }

    private static SSLContext context(KeyManager[] keys, TrustManager[] trust) throws GeneralSecurityException {
        final var context = SSLContext.getInstance(TLS);
        context.init(keys, trust, null);
        return context;
    }

    private static Collection<? extends Certificate> certificatesOf(String pem, String option)
            throws GeneralSecurityException {
        final var certificates = CertificateFactory.getInstance("X.509")
                .generateCertificates(new ByteArrayInputStream(pem.getBytes(StandardCharsets.US_ASCII)));
        if (certificates.isEmpty()) {
            throw new GeneralSecurityException("no certificate in the " + option + " option");
        }
        return certificates;
    }

    private static KeyStore trustStoreOf(String pem) throws GeneralSecurityException, IOException {
        final var certificates = certificatesOf(pem, "ca");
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
