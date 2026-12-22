# ProjectQuota

A per-project quota, by its wire name: the number of `COLLECTIONS`, `PROCEDURES`, `SCHEDULES`, `ENTRYPOINTS`,
`MIDDLEWARES`, `STATIC_MOUNTS` and `RESOURCES`; the `CONCURRENT_SCRIPTS` running at once and the open `LIVE_STREAMS`;
`DATA_BYTES` of documents, `FILE_BYTES` and `FILE_ENTRIES` of project files; the `SERVICES` running on a node, their
`SERVICE_MEMORY_BYTES` and `SERVICE_INSTRUCTIONS_PER_SECOND`. A project at a quota is refused what would go past it,
for example `413-4` on a write past `DATA_BYTES` or `503-25` when its services fill a node, which is not retried.
