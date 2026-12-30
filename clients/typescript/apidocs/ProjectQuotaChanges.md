# ProjectQuotaChanges

The quotas `Project.setQuotas` changes, by `ProjectQuota`: a whole number of at least 0 overrides the quota, `null`
resets it to the server's default, and a quota left out keeps what it had.
