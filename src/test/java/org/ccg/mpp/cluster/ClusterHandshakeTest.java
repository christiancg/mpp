package org.ccg.mpp.cluster;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.ccg.mpp.cluster.msg.ClusterMessage;
import org.ccg.mpp.cluster.msg.ClusterMessageType;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.conn.BoundedLineReader;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.resource.ResourceKey;
import org.ccg.mpp.ops.resource.SealingKey;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class ClusterHandshakeTest {
    private static final String SECRET = "shared-secret";
    private final Configuration config = Configuration.getInstance();
    private final ResourceKey resourceKey = IocContainer.get(ResourceKey.class);
    private final EJson eJson = IocContainer.get(EJson.class);
    private final SealingKey local = SealingKey.generate();
    private String origSecret;
    private SealingKey previousKey;

    @BeforeEach
    public void setUp() throws Exception {
        origSecret = config.getClusterSecret();
        TestUtils.setPrivateField(config, "clusterSecret", SECRET);
        previousKey = resourceKey.current();
        resourceKey.install(local);
    }

    @AfterEach
    public void tearDown() throws Exception {
        TestUtils.setPrivateField(config, "clusterSecret", origSecret);
        resourceKey.install(previousKey);
    }

    private boolean accepts(String resourceKeyId) throws IOException {
        final var hello = new ClusterMessage(null, ClusterMessageType.HELLO, SECRET, null, null);
        hello.setResourceKeyId(resourceKeyId);
        final var line = eJson.toJson(hello) + "\n";
        final var reader = new BoundedLineReader(new ByteArrayInputStream(line.getBytes(StandardCharsets.UTF_8)), _ -> {
        });
        return ClusterHandshake.accept(reader);
    }

    @Test
    public void test_a_peer_sealing_with_the_same_key_is_accepted() throws IOException {
        assertTrue(accepts(local.keyId()));
    }

    @Test
    public void test_a_peer_sealing_with_another_key_is_refused() throws IOException {
        assertFalse(accepts(SealingKey.generate().keyId()));
        assertFalse(accepts(null), "a peer with no key cannot join a node that has one");
    }

    @Test
    public void test_two_nodes_without_a_key_still_agree() throws IOException {
        resourceKey.clear();

        assertTrue(accepts(null));
        assertFalse(accepts(local.keyId()));
    }

    @Test
    public void test_the_hello_carries_this_nodes_key_id() {
        assertEquals(local.keyId(), PeerRequest.hello().getResourceKeyId());
        assertEquals(ClusterMessageType.HELLO, PeerRequest.hello().getType());

        resourceKey.clear();

        assertNull(PeerRequest.hello().getResourceKeyId());
    }
}
