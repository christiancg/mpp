# ServiceResourceDefinition

A `service` resource to save: a SimpleJS module started on the first call, once per node, that keeps its state between
calls. Its exported `start` and `stop` run when an instance starts and stops; every other exported function is what
scripts call.

## kind

`service`.

## source

Its SimpleJS source, parsed when it is saved.

## options

Optional: how it runs.
