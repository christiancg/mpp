# EntrypointDefinition

An entrypoint to save: its method, its path template and exactly one of `procedure_name` and an inline `procedure`.

`live=True` makes a GET entrypoint a live one: its procedure answers with a Server-Sent Events stream. Any other method
is refused (`400-46`).
