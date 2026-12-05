package com.ai.orchestrator.storage;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public interface QuotaStore {

    void registerAccount(String providerId, String accountId, boolean enabled);

    boolean isAvailable(String accountId, Instant now);

    void recordUsage(String providerId, String accountId, int inputTokens, int outputTokens);

    void markRateLimited(String accountId, int cooldownSeconds, String reason);

    void markQuotaExhausted(String accountId, String reason);

    void markAuthFailed(String accountId, String reason);

    void resetAll();

    List> getHealthSnapshot(Instant now);

    List> getUsageSnapshot();
}