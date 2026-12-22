namespace Mpp.Client;

public sealed record QuotaLimit(long Limit, bool Unlimited, bool Overridden);
