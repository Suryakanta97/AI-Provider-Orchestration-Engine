package com.ai.orchestrator.core;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

public class TokenUsageTracker {

    public static class UsageSummary {
        public final String provider;
        public final String accountId;
        public final AtomicLong inputTokens = new AtomicLong();
        public final AtomicLong outputTokens = new AtomicLong();
        public final AtomicLong requests = new AtomicLong();

        public UsageSummary(String provider, String accountId) {
            this.provider = provider;
            this.accountId = accountId;
        }
    }

    private final Map<String, UsageSummary> usageMap = new ConcurrentHashMap<>();

    public void record(String provider, String accountId, int input, int output) {
        UsageSummary summary = usageMap.computeIfAbsent(
                accountId, k -> new UsageSummary(provider, accountId));
        summary.inputTokens.addAndGet(Math.max(0, input));
        summary.outputTokens.addAndGet(Math.max(0, output));
        summary.requests.incrementAndGet();
    }

    public List> snapshot() {
        List> result = new ArrayList<>();
        for (UsageSummary u : usageMap.values()) {
            long in = u.inputTokens.get();
            long out = u.outputTokens.get();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("provider", u.provider);
            row.put("accountId", u.accountId);
            row.put("requests", u.requests.get());
            row.put("inputTokens", in);
            row.put("outputTokens", out);
            row.put("totalTokens", in + out);
            result.add(row);
        }
        return result;
    }
}