package org.ccg.mpp.unit.listen;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.ccg.mpp.listen.ListenManager;
import org.ccg.mpp.listen.ListenRegistration;
import org.ccg.mpp.ops.req.AggregateRequest;
import org.junit.jupiter.api.Test;

public class ListenRegistrationTest {

    @Test
    public void record_fieldsAreAccessible() {
        final var listenId = UUID.randomUUID();
        final var clientId = UUID.randomUUID();
        final var request = new AggregateRequest("project", "coll");
        request.setPipeline(List.of());
        final var keys = Set.of("project|coll");
        final var lastHash = new AtomicReference<>("initialHash");
        final var groupId = UUID.randomUUID();

        final var reg = new ListenRegistration(listenId, clientId, request, keys, lastHash, new AtomicBoolean(true),
                "listener", 42L, groupId, true);

        assertEquals(listenId, reg.listenId());
        assertEquals(clientId, reg.clientId());
        assertSame(request, reg.request());
        assertEquals(keys, reg.collIdentifiers());
        assertEquals("initialHash", reg.lastHash().get());
        assertTrue(reg.delivered().get());
        assertEquals("listener", reg.username());
        assertEquals(42L, reg.retainedBytes());
        assertEquals(groupId, reg.groupId());
    }

    @Test
    public void lastHash_canBeUpdated() {
        final var reg = new ListenRegistration(UUID.randomUUID(), UUID.randomUUID(),
                new AggregateRequest("project", "coll"), Set.of("project|coll"), new AtomicReference<>("hash1"),
                new AtomicBoolean(false), null, 0L, UUID.randomUUID(), false);

        reg.lastHash().set("hash2");

        assertEquals("hash2", reg.lastHash().get());
    }

    @Test
    public void register_startsUndelivered() {
        final var manager = new ListenManager();
        final var request = new AggregateRequest("project", "coll");
        request.setPipeline(List.of());

        final var listenId = manager.register(UUID.randomUUID(), request, "hash");

        assertFalse(manager.getRegistration(listenId).delivered().get());
    }

    @Test
    public void identicalRegistrationsShareOneParsedRequest() {
        final var manager = new ListenManager();
        final var first = new AggregateRequest("project", "coll");
        first.setPipeline(List.of());
        final var second = new AggregateRequest("project", "coll");
        second.setPipeline(List.of());

        final var a = manager.getRegistration(manager.register(UUID.randomUUID(), "u", first, "hash", 1L));
        final var b = manager.getRegistration(manager.register(UUID.randomUUID(), "u", second, "hash", 1L));

        assertEquals(a.groupId(), b.groupId());
        assertSame(a.request(), b.request());
        assertSame(a.collIdentifiers(), b.collIdentifiers());
    }
}
