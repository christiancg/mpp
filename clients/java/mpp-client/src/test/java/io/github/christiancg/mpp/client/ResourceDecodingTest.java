package io.github.christiancg.mpp.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.christiancg.mpp.client.error.NotFoundException;
import io.github.christiancg.mpp.client.internal.Descriptors;
import io.github.christiancg.mpp.client.protocol.ErrorCode;
import io.github.christiancg.mpp.client.resources.ResourceDefinition;
import io.github.christiancg.mpp.testsupport.FakeServer;
import io.github.christiancg.mpp.testsupport.ProtocolFixtures;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;

public class ResourceDecodingTest {
    private final Recorder recorder = new Recorder();

    private void replyWith(String fixture) {
        final var frame = (ObjectNode) ProtocolFixtures.responses().stream()
                .filter(response -> response.name().equals(fixture)).findFirst().orElseThrow().body().get("frame");
        recorder.channel.replyWith(request -> frame.deepCopy());
    }

    @Test
    public void test_a_save_reply_decodes_its_version() {
        replyWith("ok.save_resource");
        final var saved = recorder.shop.resources().save(ResourceDefinition.secret("stripeKey").enabled(false).build());
        assertEquals(1, saved.version());
        final var request = recorder.channel.last();
        assertEquals("SECRET", request.get("kind").asString());
        assertFalse(request.has("value"));
        assertFalse(request.get("enabled").asBoolean());
    }

    @Test
    public void test_a_listing_decodes_a_secret_and_a_service() {
        replyWith("ok.list_resources");
        final var resources = recorder.shop.resources().list();
        assertEquals(2, resources.size());
        final var secret = resources.get(0);
        assertEquals("stripeKey", secret.name());
        assertEquals("SECRET", secret.kind());
        assertTrue(secret.description().isEmpty());
        assertTrue(secret.enabled());
        assertEquals(1, secret.version());
        assertEquals(Instant.ofEpochMilli(1765000000000L), secret.createdAt());
        assertEquals("alice", secret.updatedBy().orElseThrow());
        assertTrue(secret.disabledReason().isEmpty());
        assertTrue(secret.hasValue());
        assertTrue(secret.value().isEmpty());
        assertTrue(secret.options().isEmpty());
        assertTrue(secret.instance().isEmpty());
        final var service = resources.get(1);
        assertEquals("SERVICE", service.kind());
        assertEquals("Postgres pool", service.description().orElseThrow());
        assertFalse(service.hasValue());
        final var options = service.options().orElseThrow();
        assertEquals(OptionalLong.of(5000), options.callTimeoutMs());
        assertTrue(options.idleTimeoutMs().isEmpty());
        assertTrue(options.maxPendingCalls().isEmpty());
        assertEquals(List.of("query"), service.exports());
        assertEquals("alice", service.definer().orElseThrow());
        assertTrue(service.source().isEmpty());
        final var instance = service.instance().orElseThrow();
        assertEquals("STOPPED", instance.state());
        assertTrue(instance.startedAt().isEmpty());
        assertEquals(0, instance.pendingCallCount());
        assertTrue(instance.lastError().isEmpty());
    }

    @Test
    public void test_a_resource_row_decodes_every_field_and_defaults_the_missing_ones() {
        final var row = Document
                .parse("""
                        {"name":"pgPool","kind":"SERVICE","description":"pool","enabled":false,"version":4,"createdAt":1000,
                        "updatedAt":2000,"updatedBy":"bob","disabledReason":"definer deleted","source":"export const a = 1;",
                        "options":{"idleTimeoutMs":300000,"callTimeoutMs":5000,"maxPendingCalls":256},"exports":["a"],
                        "definer":"bob","instance":{"state":"FAILED","startedAt":3000,"pendingCallCount":2,"lastError":"boom"}}""");
        final var service = Descriptors.resource(row);
        assertFalse(service.enabled());
        assertEquals(4, service.version());
        assertEquals(Instant.ofEpochMilli(2000), service.updatedAt());
        assertEquals("definer deleted", service.disabledReason().orElseThrow());
        assertEquals("export const a = 1;", service.source().orElseThrow());
        assertEquals(OptionalLong.of(300000), service.options().orElseThrow().idleTimeoutMs());
        assertEquals(OptionalLong.of(256), service.options().orElseThrow().maxPendingCalls());
        final var instance = service.instance().orElseThrow();
        assertEquals(Instant.ofEpochMilli(3000), instance.startedAt().orElseThrow());
        assertEquals(2, instance.pendingCallCount());
        assertEquals("boom", instance.lastError().orElseThrow());
        assertEquals(row, service.raw());
        final var config = Descriptors
                .resource(Document.parse("{\"name\":\"flags\",\"kind\":\"CONFIG\",\"value\":{\"beta\":true}}"));
        assertEquals(Map.of("beta", true), config.value().orElseThrow());
        final var bare = Descriptors.resource(Document.parse("{\"name\":\"r\"}"));
        assertEquals("", bare.kind());
        assertTrue(bare.enabled());
        assertEquals(0, bare.version());
        assertEquals(Instant.EPOCH, bare.createdAt());
        assertTrue(bare.exports().isEmpty());
        assertTrue(bare.definer().isEmpty());
    }

    @Test
    public void test_list_variants_send_their_fields() {
        recorder.shop.resources().list(true);
        assertTrue(recorder.channel.last().get("includeValues").asBoolean());
        assertFalse(recorder.channel.last().has("names"));
        recorder.shop.resources().list(List.of("a", "b"), false);
        assertEquals(2, recorder.channel.last().get("names").size());
        assertFalse(recorder.channel.last().get("includeValues").asBoolean());
        recorder.shop.resources().list();
        assertFalse(recorder.channel.last().has("includeValues"));
        assertEquals("shop", recorder.channel.last().get("project").asString());
    }

    @Test
    public void test_a_config_value_is_mapped_like_a_document_value() {
        recorder.shop.resources().save(ResourceDefinition.config("limits", List.of(1, 2)).build());
        assertEquals(2, recorder.channel.last().get("value").size());
        recorder.shop.resources().save(ResourceDefinition.secret("token", Map.of("user", "u")).build());
        assertEquals("u", recorder.channel.last().get("value").get("user").asString());
        assertFalse(recorder.channel.last().has("options"));
    }

    @Test
    public void test_deleting_a_missing_resource_raises_not_found() {
        recorder.channel.replyWith(request -> FakeServer.error(request, "NOT_FOUND", "404-16"));
        final var missing = assertThrows(NotFoundException.class, () -> recorder.shop.resources().delete("gone"));
        assertTrue(missing.hasCode(ErrorCode.RESOURCE_NOT_FOUND));
    }
}
