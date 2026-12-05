package org.ccg.mpp.unit.simplejs.host;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.util.Base64;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import org.ccg.mpp.conn.tls.SelfSignedCertificateGenerator;

public record TlsFixture(SSLContext serverContext, String caPem) {
    private static final String ALIAS = "net-test";
    private static final char[] PASSWORD = "net-test-password".toCharArray();

    public static TlsFixture create(Path folder) throws GeneralSecurityException {
        final var keyStore = SelfSignedCertificateGenerator.generate(folder.resolve("net-test.p12"), PASSWORD, ALIAS);
        final var keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(keyStore, PASSWORD);
        final var context = SSLContext.getInstance("TLS");
        context.init(keys.getKeyManagers(), null, null);
        final var encoded = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                .encodeToString(keyStore.getCertificate(ALIAS).getEncoded());
        return new TlsFixture(context, "-----BEGIN CERTIFICATE-----\n" + encoded + "\n-----END CERTIFICATE-----\n");
    }
}
