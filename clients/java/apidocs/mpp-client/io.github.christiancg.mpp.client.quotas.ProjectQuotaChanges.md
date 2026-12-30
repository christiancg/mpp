Quota changes for `Project.create(ProjectQuotaChanges)` and `Project.setQuotas(ProjectQuotaChanges)`. Start with
`ProjectQuotaChanges.create()` and chain them: an instance is immutable, so every call returns a new one. A later change
to the same quota replaces the earlier one.

```java
project.create(ProjectQuotaChanges.create().set(ProjectQuota.SERVICES, 4).set(ProjectQuota.DATA_BYTES, 1L << 30));
project.setQuotas(ProjectQuotaChanges.create().set(ProjectQuota.SERVICES, 8).reset(ProjectQuota.DATA_BYTES));
```

## create()

@return an instance without changes

## set(ProjectQuota, long)

Overrides a quota.

@param quota the quota
@param limit the new limit, a whole number of at least 0
@return a copy with this change
@throws IllegalArgumentException when `limit` is negative

## reset(ProjectQuota)

Returns a quota to the server default, sent as `null`.

@param quota the quota
@return a copy with this change

## changes()

@return every change in the order it was made: a limit, or empty for a reset

## isEmpty()

@return whether no quota is named
