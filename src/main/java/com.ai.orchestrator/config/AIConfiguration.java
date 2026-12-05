package com.ai.orchestrator.config;

import java.util.List;

public class AIConfiguration {

    public AISettings ai;

    public static class AISettings {
        public String applicationName;
        public String mode = "AUTO_FAILOVER";
        public Storage storage;
        public Streaming streaming;
        public Failover failover;
        public List<ProviderConfig> providers;
    }

    public static class Storage {
        public String type = "MEMORY";
    }

    public static class Streaming {
        public boolean enabled = true;
    }

    public static class Failover {
        public boolean enabled = true;
        public int maxAttempts = 10;
        public int retryDelaySeconds = 2;
        public int rateLimitCooldownSeconds = 30;
    }

    public static class ProviderConfig {
        public String id;
        public String provider;
        public boolean enabled = true;
        public int priority = 100;
        public String apiKey;
        public String model;
    }
}