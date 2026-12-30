One quota's effective limit, as `Project.setQuotas(ProjectQuotaChanges)` and `Project.quotas()` read it.

@param limit the limit in force, the override or else the server default
@param unlimited whether the quota caps nothing, for a quota where 0 is unlimited
@param overridden whether the project overrides the server default
@param used what the project holds against it, read only by `Project.quotas()`; empty when the server could not
read it
