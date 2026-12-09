# SharedModuleFields

The fields of a shared module to save, apart from the projects it is shared with.

## name

Its name: 3-64 characters from `A-Z a-z 0-9 _ -`.

## source

Its SimpleJS source; what it exports is what an importing script sees.

## description

Optional description.

## enabled

Optional; enabled by default. A script importing a disabled module fails.

## ifVersion

Optional: save only when the stored version is this one; `0` saves only a module that does not exist yet.
