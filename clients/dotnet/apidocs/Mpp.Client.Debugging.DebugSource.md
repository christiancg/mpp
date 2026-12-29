The source of a module a paused run executes.

@param Module the module, such as `procedures/pricing`
@param Source its source text
@param SourceHash the SHA-256 of the source, or null

## DebugSource(string, string, string)
Creates the source.

@param Module the module
@param Source its source text
@param SourceHash the hash of the source, or null

## Module
The module, such as `procedures/pricing`.

## Source
The source text the run executes, which can differ from the current procedure if it was saved since.

## SourceHash
The SHA-256 (hex) of the source, or null.
