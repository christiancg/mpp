from __future__ import annotations

from mpp import AsyncProject, TriggerEvent
from tests.support.protocol_fixtures import responses
from tests.support.recording_channel import RecordingChannel, recording_context

REJECTED = next(fixture.body["frame"] for fixture in responses() if fixture.name == "ok.test_trigger_reject")


async def test_a_rejected_trigger_test_carries_its_reason_and_stack() -> None:
    channel = RecordingChannel()
    channel.replies = lambda request: REJECTED
    triggers = AsyncProject(recording_context(channel), "shop").collection("orders").triggers()
    tested = await triggers.test("guard", TriggerEvent.CREATED, {"_id": "o-1"})
    assert (tested.decision, tested.document, tested.logs) == ("reject", None, ("checking o-1",))
    assert tested.reason == "Before trigger 'guard' rejected this write: Error: total missing"
    assert tested.stack == ("default (main:2:33)", "main")
