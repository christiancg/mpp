# ResourceListOptions

What `Resources.list` lists.

## names

Optional: only the resources with these names.

## includeValues

Optional: whether each config carries its `value` and each service its `source`. Needs script `MANAGE`, or is refused
with `403-6`. A secret's value is never returned.
