package com.ai.orchestrator.config;

import com.ai.orchestrator.AIClient;
import com.ai.orchestrator.provider.*;
import com.ai.orchestrator.storage.H2QuotaStore;
import com.ai.orchestrator.storage.QuotaStore;

import java.util.*;

public class AIClientFactory {

    public static List<AIProvider> buildProviders(AIConfiguration config) {
        validate(config);

        List<AIConfiguration.ProviderConfig> sorted = new ArrayList<>(config.ai.providers);
        sorted.sort(Comparator.comparingInt(p -> p.priority));

        Set<String> seenIds = new HashSet<>();
        List<AIProvider> providers = new ArrayList<>();
        for (AIConfiguration.ProviderConfig pc : sorted) {
            if (pc.id == null || pc.id.isBlank()) {
                throw new IllegalArgumentException("Provider id cannot be blank");
            }
            if (!seenIds.add(pc.id)) {
                throw new IllegalArgumentException("Duplicate provider id in YAML: " + pc.id);
            }
            if (pc.enabled && (pc.apiKey == null || pc.apiKey.isBlank())) {
                throw new IllegalArgumentException("Enabled provider missing apiKey: " + pc.id);
            }

            String kind = pc.provider == null ? "" : pc.provider.trim().toUpperCase(Locale.ROOT);
            AIProvider adapter = switch (kind) {
                case "OPENAI" -> new OpenAIProvider(pc.id, pc.apiKey, pc.model, pc.priority, pc.enabled);
                case "GEMINI" -> new GeminiProvider(pc.id, pc.apiKey, pc.model, pc.priority, pc.enabled);
                case "CLAUDE", "ANTHROPIC" -> new ClaudeProvider(pc.id, pc.apiKey, pc.model, pc.priority, pc.enabled);
                default -> throw new IllegalArgumentException("Unsupported provider type: " + pc.provider);
            };
            providers.add(adapter);
        }
        return providers;
    }

    public static void validate(AIConfiguration config) {
        if (config == null || config.ai == null || config.ai.providers == null || config.ai.providers.isEmpty()) {
            throw new IllegalArgumentException("At least one AI provider must be configured in YAML");
        }
        if (config.ai.mode != null && !config.ai.mode.isBlank()) {
            AIClient.Mode.valueOf(config.ai.mode.trim().toUpperCase(Locale.ROOT));
        }
    }

    public static AIClient.Mode resolveMode(AIConfiguration config) {
        if (config.ai.mode == null || config.ai.mode.isBlank()) {
            return AIClient.Mode.AUTO_FAILOVER;
        }
        return AIClient.Mode.valueOf(config.ai.mode.trim().toUpperCase(Locale.ROOT));
    }

    public static int resolveCooldownSeconds(AIConfiguration config) {
        if (config.ai.failover != null && config.ai.failover.rateLimitCooldownSeconds > 0) {
            return config.ai.failover.rateLimitCooldownSeconds;
        }
        return 30;
    }

    public static AIClient create(AIConfiguration config) {
        List<AIProvider> providers = buildProviders(config);
        QuotaStore quotaStore = new H2QuotaStore();
        return new AIClient(providers, resolveMode(config), resolveCooldownSeconds(config), quotaStore);
    }
}