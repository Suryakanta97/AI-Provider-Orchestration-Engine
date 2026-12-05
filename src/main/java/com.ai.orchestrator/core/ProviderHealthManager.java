package com.ai.orchestrator.core;

import com.ai.orchestrator.exception.ProviderException;
import com.ai.orchestrator.provider.AIProvider;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class ProviderHealthManager {

    private final Map<String, AccountState> states = new ConcurrentHashMap<>();
    private final int defaultCooldownSeconds;

    public ProviderHealthManager(List<AIProvider> providers, int defaultCooldownSeconds) {
        this.defaultCooldownSeconds = defaultCooldownSeconds;
        for (AIProvider provider : providers) {
            states.put(provider.getAccountId(),
                    new AccountState(provider.getProviderId(), provider.getAccountId(), provider.isEnabled()));
        }
    }

    public boolean isAvailable(String accountId) {
        AccountState state = states.get(accountId);
        return state != null && state.isAvailable(Instant.now());
    }

    public void recordFailure(String accountId, ProviderException ex) {
        AccountState state = states.get(accountId);
        if (state == null) {
            return;
        }
        switch (ex.getFailureType()) {
            case QUOTA_EXHAUSTED -> state.markQuotaExhausted(ex.getMessage());
            case AUTHENTICATION_FAILED -> state.markAuthFailed(ex.getMessage());
            case RATE_LIMITED -> state.markRateLimited(
                    ex.getRetryAfterSeconds() > 0 ? ex.getRetryAfterSeconds() : defaultCooldownSeconds,
                    ex.getMessage()
            );
            default -> {
                // Transient errors do not permanently disable the account
            }
        }
    }

    public void resetAll() {
        states.values().forEach(AccountState::reset);
    }

    public List> snapshot() {
        List> list = new ArrayList<>();
        for (AccountState s : states.values()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("provider", s.getProviderId());
            row.put("accountId", s.getAccountId());
            row.put("status", s.getStatus().name());
            row.put("cooldownUntil", s.getCooldownUntil());
            row.put("lastError", s.getLastError());
            list.add(row);
        }
        return list;
    }
}