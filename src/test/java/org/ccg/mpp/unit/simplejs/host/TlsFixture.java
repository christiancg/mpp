package org.ccg.mpp.unit.simplejs.host;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Base64;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.ccg.mpp.conn.tls.SelfSignedCertificateGenerator;

public record TlsFixture(SSLContext serverContext, String caPem, SSLContext mutualServerContext, String clientCertPem,
        String clientKeyPem) {
    private static final String ALIAS = "net-test";
    private static final char[] PASSWORD = "net-test-password".toCharArray();

    public static TlsFixture create(Path folder) throws GeneralSecurityException {
        final var server = SelfSignedCertificateGenerator.generate(folder.resolve("net-test.p12"), PASSWORD, ALIAS);
        final var client = SelfSignedCertificateGenerator.generate(folder.resolve("net-client.p12"), PASSWORD, ALIAS);
        final var keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(server, PASSWORD);
        final var context = SSLContext.getInstance("TLS");
        context.init(keys.getKeyManagers(), null, null);
        final var trustedClients = emptyKeyStore();
        trustedClients.setCertificateEntry("client", client.getCertificate(ALIAS));
        final var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(trustedClients);
        final var mutual = SSLContext.getInstance("TLS");
        mutual.init(keys.getKeyManagers(), trust.getTrustManagers(), null);
        return new TlsFixture(context, pem("CERTIFICATE", server.getCertificate(ALIAS).getEncoded()), mutual,
                pem("CERTIFICATE", client.getCertificate(ALIAS).getEncoded()),
                pem("PRIVATE KEY", client.getKey(ALIAS, PASSWORD).getEncoded()));
    }

    private static KeyStore emptyKeyStore() throws GeneralSecurityException {
        final var store = KeyStore.getInstance(KeyStore.getDefaultType());
        try {
            store.load(null, null);
        } catch (IOException impossible) {
            throw new GeneralSecurityException(impossible);
        }
        return store;
    }

    public static String pem(String label, byte[] der) {
        final var encoded = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII)).encodeToString(der);
        return "-----BEGIN " + label + "-----\n" + encoded + "\n-----END " + label + "-----\n";
    }
}
