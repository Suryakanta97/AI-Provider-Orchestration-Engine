package com.ai.orchestrator;

import com.ai.orchestrator.exception.ProviderException;
import com.ai.orchestrator.provider.AIProvider;
import com.ai.orchestrator.storage.QuotaStore;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

class AIClientTest {

    private static AIProvider stubProvider(String providerId, String accountId, int priority, boolean failQuota, String reply) {
        return new AIProvider() {
            @Override public String getProviderId() { return providerId; }
            @Override public String getAccountId() { return accountId; }
            @Override public String getDefaultModel() { return "test-model"; }
            @Override public int getPriority() { return priority; }
            @Override public boolean isEnabled() { return true; }

            @Override
            public AIResponse generate(AIRequest request) {
                if (failQuota) {
                    throw new ProviderException(ProviderException.FailureType.QUOTA_EXHAUSTED, "Quota exceeded");
                }
                return new AIResponse(reply, providerId, accountId, "test-model", 10, 20);
            }

            @Override
            public void stream(AIRequest request, Consumer<AIChunk> onChunk) {
                if (failQuota) {
                    throw new ProviderException(ProviderException.FailureType.QUOTA_EXHAUSTED, "Quota exceeded");
                }
                onChunk.accept(new AIChunk(reply, providerId, accountId));
            }
        };
    }

    @Test
    void failsOverWhenFirstAccountQuotaExhausted() {
        AIProvider p1 = stubProvider("openai", "openai-1", 1, true, "from-openai");
        AIProvider p2 = stubProvider("gemini", "gemini-1", 2, false, "from-gemini");

        QuotaStore quotaStore = null;
        AIClient client = new AIClient(List.of(p1, p2), AIClient.Mode.AUTO_FAILOVER, 30, quotaStore);
        AIResponse response = client.generate(AIRequest.builder().prompt("Hello WMS").build());

        assertEquals("gemini", response.provider());
        assertEquals("from-gemini", response.content());
        assertEquals(30, response.totalTokens());
    }
}