package com.ai.orchestrator;

public record AIResponse(
        String content,
        String provider,
        String accountId,
        String model,
        int inputTokens,
        int outputTokens
) {
    public int totalTokens() {
        return inputTokens + outputTokens;
    }
}