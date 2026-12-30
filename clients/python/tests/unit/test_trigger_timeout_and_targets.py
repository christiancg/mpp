from __future__ import annotations

from mpp import (
    AsyncProject,
    MiddlewareCriteria,
    MiddlewareDefinition,
    MiddlewareMatch,
    MiddlewarePhase,
    MiddlewareTarget,
    TriggerDefinition,
    TriggerEvent,
)
from mpp.internal.descriptors import middleware
from tests.support.protocol_fixtures import responses
from tests.support.recording_channel import RecordingChannel, ok, recording_context

FRAMES = {fixture.name: fixture.body["frame"] for fixture in responses()}


def _replying(*frames: str) -> RecordingChannel:
    channel = RecordingChannel()
    by_type = {str(FRAMES[name]["type"]): FRAMES[name] for name in frames}
    channel.replies = lambda request: by_type.get(str(request["type"]), ok(request))
    return channel


def _shop(channel: RecordingChannel) -> AsyncProject:
    return AsyncProject(recording_context(channel), "shop")


async def test_trigger_timeout_is_sent_only_when_set() -> None:
    channel = RecordingChannel()
    triggers = _shop(channel).collection("orders").triggers()
    await triggers.save(TriggerDefinition("notify", "sendReceipt", (TriggerEvent.CREATED,), timeout_ms=15000))
    assert channel.last()["timeoutMs"] == 15000
    await triggers.save(TriggerDefinition("notify", "sendReceipt", (TriggerEvent.CREATED,)))
    assert "timeoutMs" not in channel.last()


async def test_listed_trigger_decodes_its_timeout() -> None:
    timed = _shop(_replying("ok.list_triggers_timeout")).collection("orders").triggers()
    assert (await timed.list())[0].timeout_ms == 15000
    plain = _shop(_replying("ok.list_triggers")).collection("orders").triggers()
    assert (await plain.list())[0].timeout_ms == 0


async def test_targets_are_sent_in_the_match_and_in_an_exclude_rule() -> None:
    channel = RecordingChannel()
    await (
        _shop(channel)
        .middlewares()
        .save(
            MiddlewareDefinition(
                "cors",
                MiddlewarePhase.INGRESS,
                "corsPreflight",
                match=MiddlewareMatch(
                    targets=(MiddlewareTarget.ENTRYPOINT, MiddlewareTarget.UNROUTED),
                    exclude=(MiddlewareCriteria(targets=(MiddlewareTarget.FILE,)),),
                ),
            )
        )
    )
    assert channel.last()["match"] == {"targets": ["ENTRYPOINT", "UNROUTED"], "exclude": [{"targets": ["FILE"]}]}


async def test_unset_targets_are_left_out() -> None:
    channel = RecordingChannel()
    await (
        _shop(channel)
        .middlewares()
        .save(
            MiddlewareDefinition(
                "auth",
                MiddlewarePhase.INGRESS,
                "checkToken",
                match=MiddlewareMatch(path_prefix="/admin", exclude=(MiddlewareCriteria(entrypoints=("login",)),)),
            )
        )
    )
    assert channel.last()["match"] == {"pathPrefix": "/admin", "exclude": [{"entrypoints": ["login"]}]}


async def test_listed_middleware_decodes_its_targets() -> None:
    listed = (await _shop(_replying("ok.list_middlewares_targets")).middlewares().list())[0]
    assert listed.match == MiddlewareMatch(
        path_prefix="/admin",
        exclude=(
            MiddlewareCriteria(path_prefix="/admin/public", targets=(MiddlewareTarget.FILE, MiddlewareTarget.UNROUTED)),
        ),
        targets=(MiddlewareTarget.FILE,),
    )


def test_unknown_targets_are_skipped() -> None:
    decoded = middleware({"name": "m", "match": {"targets": ["FILE", "SOCKET"]}})
    assert decoded.match is not None
    assert decoded.match.targets == (MiddlewareTarget.FILE,)
