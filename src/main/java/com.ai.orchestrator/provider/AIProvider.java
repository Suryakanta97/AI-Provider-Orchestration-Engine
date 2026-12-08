package com.ai.orchestrator.provider;

import com.ai.orchestrator.AIRequest;
import com.ai.orchestrator.AIResponse;
import com.ai.orchestrator.AIChunk;

import java.util.function.Consumer;

public interface AIProvider {

    String getProviderId();

    String getAccountId();

    String getDefaultModel();

    int getPriority();

    boolean isEnabled();

    AIResponse generate(AIRequest request);

    void stream(AIRequest request, Consumer<AIChunk> onChunk);
}