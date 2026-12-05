package com.ai.orchestrator.exception;

import java.util.List;

public class PoolExhaustedException extends RuntimeException {

    private final List<String> details;

    public PoolExhaustedException(List<String> details) {
        super("AI_PROVIDER_POOL_EXHAUSTED: All configured AI providers are unavailable. "
                + String.join(" | ", details));
        this.details = List.copyOf(details);
    }

    public List<String> getDetails() {
        return details;
    }
}