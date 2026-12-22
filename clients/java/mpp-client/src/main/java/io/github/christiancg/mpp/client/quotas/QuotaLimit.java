package io.github.christiancg.mpp.client.quotas;

import java.util.OptionalLong;

public record QuotaLimit(long limit, boolean unlimited, boolean overridden, OptionalLong used) {
}
