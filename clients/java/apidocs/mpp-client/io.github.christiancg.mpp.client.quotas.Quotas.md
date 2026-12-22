Quota overrides for `Project.create(Quotas)` and `Project.setQuotas(Quotas)`. Start with `Quotas.create()` and chain
changes: quotas are immutable, so every call returns new ones. A later change to the same quota replaces the earlier
one.

```java
project.create(Quotas.create().set(Quota.SERVICES, 4).set(Quota.DATA_BYTES, 1L << 30));
project.setQuotas(Quotas.create().set(Quota.SERVICES, 8).reset(Quota.DATA_BYTES));
```

## create()

@return quotas without changes

## set(Quota, long)

Overrides a quota.

@param quota the quota
@param limit the new limit, a whole number of at least 0
@return the quotas with this change
@throws IllegalArgumentException when `limit` is negative

## reset(Quota)

Returns a quota to the server default, sent as `null`.

@param quota the quota
@return the quotas with this change

## changes()

@return every change in the order it was made: a limit, or empty for a reset

## isEmpty()

@return whether no quota is named
