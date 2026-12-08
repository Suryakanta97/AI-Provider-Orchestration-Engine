package com.ai.orchestrator.gateway;

import com.ai.orchestrator.AIClient;
import com.ai.orchestrator.config.AIClientFactory;
import com.ai.orchestrator.config.AIConfiguration;
import com.ai.orchestrator.config.HotReloadConfigManager;
import com.ai.orchestrator.config.YamlConfigLoader;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class AiOrchestratorApplication {

    public static void main(String[] args) {
        SpringApplication.run(AiOrchestratorApplication.class, args);
    }

    @Bean
    public AIClient aiClient(@Value("${ai.config-path:config/ai-providers.yml}") String configPath) {
        YamlConfigLoader loader = new YamlConfigLoader();
        AIConfiguration config = loader.load(configPath);
        return AIClientFactory.create(config);
    }

    @Bean(destroyMethod = "close")
    public HotReloadConfigManager hotReloadConfigManager(
            @Value("${ai.config-path:config/ai-providers.yml}") String configPath,
            AIClient aiClient) {
        HotReloadConfigManager manager = new HotReloadConfigManager(configPath, new YamlConfigLoader(), aiClient);
        manager.startWatching();
        return manager;
    }
}