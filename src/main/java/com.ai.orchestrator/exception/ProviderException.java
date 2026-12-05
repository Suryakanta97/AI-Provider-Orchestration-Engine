package com.ai.orchestrator.exception;

public class ProviderException extends RuntimeException {

    public enum FailureType {
        QUOTA_EXHAUSTED,
        RATE_LIMITED,
        AUTHENTICATION_FAILED,
        TEMPORARY_FAILURE,
        INVALID_REQUEST,
        UNKNOWN
    }

    private final FailureType failureType;
    private final int retryAfterSeconds;

    public ProviderException(FailureType failureType, String message) {
        this(failureType, message, 30);
    }

    public ProviderException(FailureType failureType, String message, int retryAfterSeconds) {
        super(message);
        this.failureType = failureType;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public FailureType getFailureType() {
        return failureType;
    }

    public int getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}