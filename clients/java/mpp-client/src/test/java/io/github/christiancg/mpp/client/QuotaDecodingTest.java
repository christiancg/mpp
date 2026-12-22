package io.github.christiancg.mpp.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.christiancg.mpp.client.error.ForbiddenException;
import io.github.christiancg.mpp.client.error.MppException;
import io.github.christiancg.mpp.client.protocol.ErrorCode;
import io.github.christiancg.mpp.client.quotas.Quota;
import io.github.christiancg.mpp.client.quotas.QuotaLimit;
import io.github.christiancg.mpp.client.quotas.Quotas;
import io.github.christiancg.mpp.testsupport.FakeServer;
import io.github.christiancg.mpp.testsupport.ProtocolFixtures;
import java.util.List;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;

public class QuotaDecodingTest {
    private final Recorder recorder = new Recorder();

    @Test
    public void test_a_set_reply_decodes_every_effective_quota() {
        final var frame = (ObjectNode) ProtocolFixtures.responses().stream()
                .filter(response -> response.name().equals("ok.set_project_quotas")).findFirst().orElseThrow().body()
                .get("frame");
        recorder.channel.replyWith(request -> frame.deepCopy());
        final var quotas = recorder.shop.setQuotas(Quotas.create().set(Quota.SERVICES, 8).reset(Quota.DATA_BYTES));
        assertEquals(List.of(Quota.DATA_BYTES, Quota.SERVICES), List.copyOf(quotas.keySet()));
        assertEquals(new QuotaLimit(8, false, true, OptionalLong.empty()), quotas.get(Quota.SERVICES));
        assertEquals(new QuotaLimit(0, true, false, OptionalLong.empty()), quotas.get(Quota.DATA_BYTES));
    }

    @Test
    public void test_an_empty_change_is_refused_before_anything_is_sent() {
        assertThrows(IllegalArgumentException.class, () -> recorder.shop.setQuotas(Quotas.create()));
        assertThrows(IllegalArgumentException.class,
                () -> recorder.shop.setQuotas(Quotas.create().set(Quota.SERVICES, -1)));
        assertTrue(recorder.channel.requests().isEmpty());
    }

    @Test
    public void test_create_without_quotas_sends_no_quotas_field() {
        recorder.shop.create(Quotas.create());
        assertFalse(recorder.channel.last().has("quotas"));
    }

    @Test
    public void test_an_unknown_quota_and_a_missing_object_are_skipped() {
        recorder.channel.replyWith(request -> {
            final var reply = FakeServer.ok(request);
            reply.putObject("quotas").putObject("futureQuota").put("limit", 1);
            return reply;
        });
        assertTrue(recorder.shop.setQuotas(Quotas.create().set(Quota.SERVICES, 3)).isEmpty());
        recorder.channel.replyWith(FakeServer::ok);
        assertTrue(recorder.shop.setQuotas(Quotas.create().set(Quota.SERVICES, 3)).isEmpty());
    }

    @Test
    public void test_quotas_reads_this_project_entry_of_the_stats_with_usage() {
        recorder.channel.replyWith(request -> {
            final var reply = FakeServer.ok(request);
            final var projects = reply.putObject("stats").putArray("projects");
            projects.add("not an object");
            projects.addObject().put("name", "other").putObject("quotas").putObject("collections").put("limit", 9);
            final var quotas = projects.addObject().put("name", "shop").putObject("quotas");
            quotas.putObject("collections").put("limit", 100).put("unlimited", false).put("overridden", false)
                    .put("used", 2);
            quotas.putObject("dataBytes").put("limit", 0).put("unlimited", true).put("overridden", true);
            return reply;
        });
        final var quotas = recorder.shop.quotas();
        assertEquals("GET_PROJECT_STATS", recorder.channel.last().get("type").asString());
        assertEquals(new QuotaLimit(100, false, false, OptionalLong.of(2)), quotas.get(Quota.COLLECTIONS));
        assertEquals(new QuotaLimit(0, true, true, OptionalLong.empty()), quotas.get(Quota.DATA_BYTES));
        assertEquals(2, quotas.size());
        recorder.channel.replyWith(FakeServer::ok);
        assertTrue(recorder.shop.quotas().isEmpty());
    }

    @Test
    public void test_quota_refusals_carry_their_codes() {
        recorder.channel.replyWith(request -> FakeServer.error(request, "FORBIDDEN", "403-8"));
        final var forbidden = assertThrows(ForbiddenException.class,
                () -> recorder.shop.setQuotas(Quotas.create().set(Quota.SERVICES, 1_000)));
        assertEquals(ErrorCode.QUOTA_ABOVE_DEFAULT, forbidden.errorCode().orElseThrow());
        recorder.channel.replyWith(request -> FakeServer.error(request, "ERROR", "503-25"));
        final var atQuota = assertThrows(MppException.class, recorder.shop::create);
        assertEquals(ErrorCode.PROJECT_SERVICES_AT_QUOTA, atQuota.errorCode().orElseThrow());
        assertFalse(ErrorCode.PROJECT_SERVICES_AT_QUOTA.isRetryable());
    }
}
