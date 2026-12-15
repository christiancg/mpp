package io.github.christiancg.mpp.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.christiancg.mpp.client.internal.Descriptors;
import io.github.christiancg.mpp.client.scripting.MiddlewareCriteria;
import io.github.christiancg.mpp.client.scripting.MiddlewareDefinition;
import io.github.christiancg.mpp.client.scripting.MiddlewareMatch;
import io.github.christiancg.mpp.client.scripting.MiddlewarePhase;
import io.github.christiancg.mpp.client.scripting.MiddlewareTarget;
import io.github.christiancg.mpp.client.scripting.TriggerDefinition;
import io.github.christiancg.mpp.client.scripting.TriggerEvent;
import io.github.christiancg.mpp.testsupport.ProtocolFixtures;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;

public class TriggerTimeoutAndTargetsTest {
    private final Recorder recorder = new Recorder();

    private void replyWith(String fixture) {
        final var frame = (ObjectNode) ProtocolFixtures.responses().stream()
                .filter(response -> response.name().equals(fixture)).findFirst().orElseThrow().body().get("frame");
        recorder.channel.replyWith(request -> frame.deepCopy());
    }

    @Test
    public void test_a_trigger_timeout_is_sent_in_milliseconds() {
        final var trigger = TriggerDefinition.builder("notify", "sendReceipt").events(TriggerEvent.CREATED)
                .timeout(Duration.ofSeconds(15)).build();
        assertEquals(Duration.ofSeconds(15), trigger.timeout().orElseThrow());
        replyWith("ok.save_trigger");
        recorder.orders.triggers().save(trigger);
        assertEquals(15000, recorder.channel.last().get("timeoutMs").asLong());
    }

    @Test
    public void test_a_trigger_without_timeout_sends_none() {
        replyWith("ok.save_trigger");
        recorder.orders.triggers().save(TriggerDefinition.builder("t", "p").events(TriggerEvent.CREATED).build());
        assertFalse(recorder.channel.last().has("timeoutMs"));
    }

    @Test
    public void test_a_listed_trigger_decodes_its_timeout() {
        replyWith("ok.list_triggers_timeout");
        assertEquals(15000, recorder.orders.triggers().list().get(0).timeoutMs());
        replyWith("ok.list_triggers");
        assertEquals(0, recorder.orders.triggers().list().get(0).timeoutMs());
    }

    @Test
    public void test_targets_are_sent_in_match_and_exclude() {
        replyWith("ok.save_middleware");
        recorder.shop.middlewares().save(MiddlewareDefinition.builder("m", MiddlewarePhase.INGRESS).procedureName("p")
                .match(MiddlewareMatch.of(MiddlewareCriteria.builder()
                        .targets(MiddlewareTarget.ENTRYPOINT, MiddlewareTarget.UNROUTED).build(),
                        MiddlewareCriteria.builder().targets(MiddlewareTarget.FILE).build()))
                .build());
        final var match = recorder.channel.last().get("match");
        assertEquals("[\"ENTRYPOINT\",\"UNROUTED\"]", match.get("targets").toString());
        assertEquals("[\"FILE\"]", match.get("exclude").get(0).get("targets").toString());
    }

    @Test
    public void test_unset_targets_are_left_out() {
        replyWith("ok.save_middleware");
        recorder.shop.middlewares()
                .save(MiddlewareDefinition.builder("m", MiddlewarePhase.INGRESS).procedureName("p")
                        .match(MiddlewareMatch.of(MiddlewareCriteria.builder().pathPrefix("/a").build(),
                                MiddlewareCriteria.builder().entrypoints("e").build()))
                        .build());
        final var match = recorder.channel.last().get("match");
        assertFalse(match.has("targets"));
        assertFalse(match.get("exclude").get(0).has("targets"));
        assertTrue(MiddlewareCriteria.builder().build().targets().isEmpty());
    }

    @Test
    public void test_a_listed_middleware_decodes_its_targets() {
        replyWith("ok.list_middlewares_targets");
        final var match = recorder.shop.middlewares().list().get(0).match().orElseThrow();
        assertEquals(List.of(MiddlewareTarget.FILE), match.include().targets());
        assertEquals(List.of(MiddlewareTarget.FILE, MiddlewareTarget.UNROUTED), match.exclude().get(0).targets());
    }

    @Test
    public void test_unknown_targets_are_skipped() {
        final var row = Document.parse("{\"name\":\"m\",\"match\":{\"targets\":[\"FILE\",\"SOCKET\"]}}");
        assertEquals(List.of(MiddlewareTarget.FILE),
                Descriptors.middleware(row).match().orElseThrow().include().targets());
    }
}
