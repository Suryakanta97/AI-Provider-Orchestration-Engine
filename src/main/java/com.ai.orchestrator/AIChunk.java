package com.ai.orchestrator;

public record AIChunk(
        String text,
        String provider,
        String accountId
) {}