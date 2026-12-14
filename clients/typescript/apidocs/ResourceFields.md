# ResourceFields

The fields every resource to save has, whatever its kind.

## name

Its name: 3-64 characters from `A-Z a-z 0-9 _ -`.

## description

Optional description.

## enabled

Optional; enabled by default. A script asking for a disabled resource fails as if it did not exist.

## ifVersion

Optional: save only when the stored version is this one; `0` saves only a resource that does not exist yet.
