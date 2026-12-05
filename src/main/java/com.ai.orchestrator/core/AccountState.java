package com.ai.orchestrator.core;

import java.time.Instant;

public class AccountState {

    public enum Status {
        ACTIVE,
        RATE_LIMITED,
        QUOTA_EXHAUSTED,
        AUTH_FAILED,
        DISABLED
    }

    private final String providerId;
    private final String accountId;
    private Status status;
    private Instant cooldownUntil;
    private String lastError;

    public AccountState(String providerId, String accountId, boolean enabled) {
        this.providerId = providerId;
        this.accountId = accountId;
        this.status = enabled ? Status.ACTIVE : Status.DISABLED;
    }

    public synchronized boolean isAvailable(Instant now) {
        if (status == Status.ACTIVE) {
            return true;
        }
        if (status == Status.RATE_LIMITED && cooldownUntil != null && now.isAfter(cooldownUntil)) {
            status = Status.ACTIVE;
            cooldownUntil = null;
            lastError = null;
            return true;
        }
        return false;
    }

    public synchronized void markRateLimited(int cooldownSeconds, String reason) {
        this.status = Status.RATE_LIMITED;
        this.cooldownUntil = Instant.now().plusSeconds(Math.max(1, cooldownSeconds));
        this.lastError = reason;
    }

    public synchronized void markQuotaExhausted(String reason) {
        this.status = Status.QUOTA_EXHAUSTED;
        this.lastError = reason;
    }

    public synchronized void markAuthFailed(String reason) {
        this.status = Status.AUTH_FAILED;
        this.lastError = reason;
    }

    public synchronized void reset() {
        this.status = Status.ACTIVE;
        this.cooldownUntil = null;
        this.lastError = null;
    }

    public String getProviderId() {
        return providerId;
    }

    public String getAccountId() {
        return accountId;
    }

    public synchronized Status getStatus() {
        isAvailable(Instant.now());
        return status;
    }

    public synchronized Instant getCooldownUntil() {
        return cooldownUntil;
    }

    public synchronized String getLastError() {
        return lastError;
    }
}