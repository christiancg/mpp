package org.ccg.mpp.unit.simplejs.builtins.net;

import static org.ccg.mpp.unit.simplejs.host.TestReports.assertAllPassed;

import java.util.List;
import org.ccg.mpp.simplejs.host.NetLimits;
import org.ccg.mpp.simplejs.host.ResolvedModule;
import org.ccg.mpp.unit.simplejs.host.TestingHostBindings;
import org.junit.jupiter.api.Test;

public class NetDoubleTest {
    private static final String ECHO = """
            import { test } from "node:test";
            import assert from "node:assert/strict";
            import { connect } from "net";
            async function echo(peer) {
                const buffer = new Uint8Array(64);
                for (;;) {
                    const count = await peer.read(buffer);
                    if (count === null) {
                        break;
                    }
                    await peer.write(buffer.subarray(0, count));
                }
                peer.close();
            }
            async function roundTrip(socket, text) {
                await socket.write(text);
                const buffer = new Uint8Array(64);
                const count = await socket.read(buffer);
                return new TextDecoder().decode(buffer.subarray(0, count));
            }
            """;
    private static final TestingHostBindings HOST = TestingHostBindings.testing();

    @Test
    public void test_echo_peer_tls_and_refusals() {
        assertAllPassed(HOST.run(ECHO + """
                test("echo", async (t) => {
                    const seen = [];
                    t.mock.net((peer, target) => {
                        seen.push(target);
                        echo(peer);
                    });
                    const socket = await connect({ host: "pg.example.com", port: 5432 });
                    assert.equal(await roundTrip(socket, "hello"), "hello");
                    assert.deepEqual(seen, [{ host: "pg.example.com", port: 5432, tls: false }]);
                    assert.equal(socket.tls, false);
                    await socket.startTls();
                    assert.equal(socket.tls, true);
                    socket.close();
                });
                test("refused", async (t) => {
                    t.mock.net(() => false);
                    await assert.rejects(connect({ host: "db", port: 1 }), { message: "net: no double answered db:1" });
                });
                test("handler throws", async (t) => {
                    t.mock.net(() => { throw new RangeError("nope"); });
                    await assert.rejects(connect({ host: "db", port: 1 }), RangeError);
                });
                test("tls option", async (t) => {
                    t.mock.net(() => {});
                    const socket = await connect({ host: "db", port: 2, tls: true });
                    assert.equal(socket.tls, true);
                });
                test("peer closes", async (t) => {
                    t.mock.net((peer) => peer.close());
                    const socket = await connect({ host: "db", port: 3 });
                    assert.equal(await socket.read(new Uint8Array(4)), null);
                });
                test("a failing test leaves a socket open", async (t) => {
                    t.mock.net(() => {});
                    const socket = await connect({ host: "db", port: 4 });
                    socket.read(new Uint8Array(4)).catch(() => {});
                });
                test("no double without net", async () => {
                    await assert.rejects(connect({ host: "db", port: 3 }), { message: "net is not available here" });
                });
                """));
    }

    @Test
    public void test_a_procedure_named_import_reaches_the_double() {
        final var host = HOST
                .withModules((specifier, _) -> "shared/pg".equals(specifier) ? new ResolvedModule("shared/pg", """
                        import { connect } from "net";
                        export async function ping() {
                            const socket = await connect({ host: "pg.internal", port: 5432 });
                            await socket.write("ping");
                            const buffer = new Uint8Array(8);
                            const count = await socket.read(buffer);
                            socket.close();
                            return new TextDecoder().decode(buffer.subarray(0, count));
                        }
                        """) : null);
        assertAllPassed(host.run(ECHO + """
                import { ping } from "shared/pg";
                test("ping", async (t) => {
                    t.mock.net((peer) => { echo(peer); });
                    assert.equal(await ping(), "ping");
                });
                """));
    }

    @Test
    public void test_budgets_and_read_timeout_still_apply() {
        final var limits = new NetLimits(false, List.of(), 1000, 50, 1, 8);
        assertAllPassed(HOST.withNetLimits(limits).run(ECHO + """
                test("socket budget", async (t) => {
                    t.mock.net(() => {});
                    const first = await connect({ host: "db", port: 1 });
                    await assert.rejects(connect({ host: "db", port: 2 }), { message: "net: too many sockets" });
                    first.close();
                    (await connect({ host: "db", port: 3 })).close();
                });
                test("byte budget", async (t) => {
                    t.mock.net(() => {});
                    const socket = await connect({ host: "db", port: 1 });
                    await assert.rejects(socket.write("123456789"), { message: "net: byte budget exceeded" });
                    socket.close();
                });
                test("read timeout on a silent peer", async (t) => {
                    t.mock.net(() => {});
                    const socket = await connect({ host: "db", port: 1 });
                    await assert.rejects(socket.read(new Uint8Array(4)), { message: "net: read timed out" });
                });
                """));
    }
}
