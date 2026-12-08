package com.ai.orchestrator;

import com.ai.orchestrator.core.ProviderHealthManager;
import com.ai.orchestrator.core.TokenUsageTracker;
import com.ai.orchestrator.exception.PoolExhaustedException;
import com.ai.orchestrator.exception.ProviderException;
import com.ai.orchestrator.provider.AIProvider;
import com.ai.orchestrator.storage.QuotaStore;

import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

public class AIClient {

    public void applyReload(List<AIProvider> providers, Mode mode, int cooldown) {
    }

    public enum Mode {
        MANUAL,
        AUTO_FAILOVER,
        ROUND_ROBIN
    }

    private final List<AIProvider> providers;
    private final AtomicReference<Mode> mode;
    private final AtomicReference<String> selectedAccountId;
    private final AtomicInteger rotation = new AtomicInteger(0);
    private final ProviderHealthManager healthManager;
    private final TokenUsageTracker usageTracker;

    public AIClient(List<AIProvider> providers, Mode mode, int rateLimitCooldownSeconds, QuotaStore quotaStore) {
        if (providers == null || providers.isEmpty()) {
            throw new IllegalArgumentException("At least one AI provider is required");
        }
        this.providers = List.copyOf(providers);
        this.mode = new AtomicReference<>(mode != null ? mode : Mode.AUTO_FAILOVER);
        this.selectedAccountId = new AtomicReference<>(providers.get(0).getAccountId());
        this.healthManager = new ProviderHealthManager(this.providers, rateLimitCooldownSeconds);
        this.usageTracker = new TokenUsageTracker();
    }

    public void setMode(Mode newMode) {
        if (newMode == null) {
            throw new IllegalArgumentException("Mode cannot be null");
        }
        this.mode.set(newMode);
    }

    public Mode getMode() {
        return mode.get();
    }

    public void selectProvider(String accountId) {
        boolean exists = providers.stream().anyMatch(p -> p.getAccountId().equals(accountId));
        if (!exists) {
            throw new IllegalArgumentException("Unknown provider accountId: " + accountId);
        }
        this.selectedAccountId.set(accountId);
    }

    public AIResponse generate(AIRequest request) {
        List<AIProvider> candidates = buildCandidates();
        List<String> failures = new ArrayList<>();

        for (AIProvider provider : candidates) {
            if (!provider.isEnabled() || !healthManager.isAvailable(provider.getAccountId())) {
                failures.add(provider.getProviderId() + "/" + provider.getAccountId() + " -> UNAVAILABLE");
                if (mode.get() == Mode.MANUAL) {
                    break;
                }
                continue;
            }

            try {
                AIResponse response = provider.generate(request);
                usageTracker.record(
                        response.provider(),
                        response.accountId(),
                        response.inputTokens(),
                        response.outputTokens()
                );
                return response;
            } catch (ProviderException pe) {
                healthManager.recordFailure(provider.getAccountId(), pe);
                failures.add(provider.getProviderId() + "/" + provider.getAccountId()
                        + " -> " + pe.getFailureType() + ": " + pe.getMessage());
                if (mode.get() == Mode.MANUAL || pe.getFailureType() == ProviderException.FailureType.INVALID_REQUEST) {
                    break;
                }
            } catch (Exception ex) {
                failures.add(provider.getProviderId() + "/" + provider.getAccountId()
                        + " -> ERROR: " + ex.getMessage());
                if (mode.get() == Mode.MANUAL) {
                    break;
                }
            }
        }

        throw new PoolExhaustedException(failures);
    }

    public void stream(AIRequest request, Consumer<AIChunk> onChunk) {
        List<AIProvider> candidates = buildCandidates();
        List<String> failures = new ArrayList<>();

        for (AIProvider provider : candidates) {
            if (!provider.isEnabled() || !healthManager.isAvailable(provider.getAccountId())) {
                failures.add(provider.getProviderId() + "/" + provider.getAccountId() + " -> UNAVAILABLE");
                if (mode.get() == Mode.MANUAL) {
                    break;
                }
                continue;
            }

            boolean[] emittedAnyChunk = {false};
            Consumer<AIChunk> guardedConsumer = chunk -> {
                emittedAnyChunk[0] = true;
                onChunk.accept(chunk);
            };

            try {
                provider.stream(request, guardedConsumer);
                usageTracker.record(provider.getProviderId(), provider.getAccountId(), 0, 0);
                return;
            } catch (ProviderException pe) {
                healthManager.recordFailure(provider.getAccountId(), pe);
                failures.add(provider.getProviderId() + "/" + provider.getAccountId()
                        + " -> " + pe.getFailureType() + ": " + pe.getMessage());
                // Never silently switch providers once chunks have already reached the consumer
                if (emittedAnyChunk[0] || mode.get() == Mode.MANUAL
                        || pe.getFailureType() == ProviderException.FailureType.INVALID_REQUEST) {
                    throw pe;
                }
            } catch (Exception ex) {
                failures.add(provider.getProviderId() + "/" + provider.getAccountId()
                        + " -> ERROR: " + ex.getMessage());
                if (emittedAnyChunk[0] || mode.get() == Mode.MANUAL) {
                    throw new ProviderException(ProviderException.FailureType.TEMPORARY_FAILURE, ex.getMessage());
                }
            }
        }

        throw new PoolExhaustedException(failures);
    }

    public List getProviderStatus() {
        return healthManager.snapshot();
    }

    public List getUsageSummary() {
        return usageTracker.snapshot();
    }

    public void resetHealth() {
        healthManager.resetAll();
    }

    private List<AIProvider> buildCandidates() {
        Mode currentMode = mode.get();
        String preferred = selectedAccountId.get();

        if (currentMode == Mode.MANUAL) {
            return providers.stream()
                    .filter(p -> p.getAccountId().equals(preferred))
                    .toList();
        }

        if (currentMode == Mode.ROUND_ROBIN) {
            List<AIProvider> list = new ArrayList<>(providers);
            Collections.rotate(list, -(rotation.getAndIncrement() % list.size()));
            return list;
        }

        // AUTO_FAILOVER: preferred account first, then remaining in priority order
        List<AIProvider> list = new ArrayList<>(providers);
        list.sort((a, b) -> {
            if (a.getAccountId().equals(preferred)) return -1;
            if (b.getAccountId().equals(preferred)) return 1;
            return Integer.compare(a.getPriority(), b.getPriority());
        });
        return list;
    }
}