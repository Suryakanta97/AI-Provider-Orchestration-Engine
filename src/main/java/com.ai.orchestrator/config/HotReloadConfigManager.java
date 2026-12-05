package com.ai.orchestrator.config;

import com.ai.orchestrator.AIClient;
import com.ai.orchestrator.provider.AIProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.Closeable;
import java.nio.file.*;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public class HotReloadConfigManager implements Closeable {

    private static final Logger log = LoggerFactory.getLogger(HotReloadConfigManager.class);

    private final Path configFile;
    private final YamlConfigLoader loader;
    private final AIClient aiClient;
    private final ExecutorService watcherExecutor;
    private final AtomicBoolean running = new AtomicBoolean(false);

    public HotReloadConfigManager(String configPath, YamlConfigLoader loader, AIClient aiClient) {
        this.configFile = Path.of(configPath).toAbsolutePath().normalize();
        this.loader = loader;
        this.aiClient = aiClient;
        this.watcherExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "yaml-hot-reload-watcher");
            t.setDaemon(true);
            return t;
        });
    }

    public synchronized void reloadNow() {
        AIConfiguration updated = loader.load(configFile.toString());
        List<AIProvider> providers = AIClientFactory.buildProviders(updated);
        AIClient.Mode mode = AIClientFactory.resolveMode(updated);
        int cooldown = AIClientFactory.resolveCooldownSeconds(updated);
        aiClient.applyReload(providers, mode, cooldown);
        log.info("Hot-reloaded AI provider configuration from {} (mode={}, accounts={})",
                configFile.getFileName(), mode, providers.size());
    }

    public void startWatching() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        watcherExecutor.submit(() -> {
            Path dir = configFile.getParent();
            String targetName = configFile.getFileName().toString();
            if (dir == null || !Files.isDirectory(dir)) {
                log.warn("Cannot watch non-existent directory for YAML hot-reload: {}", dir);
                return;
            }
            try (WatchService watchService = FileSystems.getDefault().newWatchService()) {
                dir.register(watchService, StandardWatchEventKinds.ENTRY_MODIFY, StandardWatchEventKinds.ENTRY_CREATE);
                while (running.get()) {
                    WatchKey key = watchService.take();
                    for (WatchEvent<?> event : key.pollEvents()) {
                        Path changed = (Path) event.context();
                        if (changed != null && targetName.equals(changed.getFileName().toString())) {
                            try {
                                Thread.sleep(150); // allow atomic file save to settle
                                reloadNow();
                            } catch (Exception ex) {
                                log.error("YAML hot-reload validation/apply failed; keeping previous active configuration: {}",
                                        ex.getMessage());
                            }
                        }
                    }
                    if (!key.reset()) {
                        break;
                    }
                }
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                log.error("YAML file watch loop stopped: {}", e.getMessage());
            }
        });
    }

    @Override
    public void close() {
        running.set(false);
        watcherExecutor.shutdownNow();
    }
}