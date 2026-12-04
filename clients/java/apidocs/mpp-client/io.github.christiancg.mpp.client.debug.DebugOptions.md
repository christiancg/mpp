What a debug session pauses: the run kinds and whether a thrown exception pauses the run. Used by
`Project.debug` and `DebugSession.configure`.

## defaults()

@return options that leave every field out: every kind, and the server's `pauseOnThrow` default

## builder()

@return a builder with nothing set

## kinds()

@return the kinds to pause, in the order given; empty means every kind

## pauseOnThrow()

@return whether a thrown exception pauses the run, when set
