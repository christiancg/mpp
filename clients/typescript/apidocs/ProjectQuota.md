# ProjectQuota

One quota as it applies to a project.

## limit

The limit in force. For the quotas where 0 means no limit, `unlimited` says so.

## unlimited

Whether the quota sets no limit: true only when `limit` is 0 on a quota where 0 means unlimited.

## overridden

Whether the project overrides the server's default for this quota.
