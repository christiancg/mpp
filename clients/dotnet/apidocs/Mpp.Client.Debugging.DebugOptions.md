What a debug session stops and where its events go. Pass it to `Project.DebugAsync`.

Callbacks of one session are called one at a time and in arrival order. A callback that throws is reported to `OnError` and the session goes on.

## DebugOptions()
Creates options that stop every kind of run and report no events.

## Kinds
The kinds of run the session stops, or null for all.

## OnEnded
Called once when the session ends without `DetachAsync`: with a `DebugSessionEndedException` (`410-2`) when the server ended it, or a `ConnectionLostException` when its connection was lost. Optional.

## OnError
Called when `OnEvent` or `OnEnded` throws. Optional.

## OnEvent
Called with each event: `DebugStoppedEvent`, `DebugContinuedEvent`, `DebugOutputEvent`, `DebugEndedEvent` or `DebugReleasedEvent`. Optional.

## PauseOnThrow
True stops a run where it throws, with reason `exception`; null leaves it to the server's default, which does not.
