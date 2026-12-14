# ResourceInfo

A resource as `Resources.list` returns it. `value` is a config's value, and `source` a service's, only when the list
asked for values. A secret has `has_value` and never its value. A service also has its `options`, its `exports`, its
`definer` and its `instance` on the node that answered. `disabled_reason` says why the server disabled it.
