package com.ai.orchestrator.gateway;

import com.ai.orchestrator.AIClient;
import com.ai.orchestrator.AIRequest;
import com.ai.orchestrator.AIResponse;
import com.ai.orchestrator.config.HotReloadConfigManager;
import com.ai.orchestrator.exception.PoolExhaustedException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@RestController
@RequestMapping("/api/ai")
public class RestGatewayController {

    private final AIClient aiClient;
    private final ExecutorService streamExecutor = Executors.newCachedThreadPool();

    public RestGatewayController(AIClient aiClient, HotReloadConfigManager hotReloadConfigManager) {
        this.aiClient = aiClient;
        this.hotReloadConfigManager = hotReloadConfigManager;
    }

    public record ChatRequest(String prompt, String model, Integer maxOutputTokens) {}

    public record SwitchRequest(String mode, String accountId) {}

    @PostMapping("/generate")
    public ResponseEntity<?> generate(@RequestBody ChatRequest req) {
        try {
            AIRequest request = AIRequest.builder()
                    .prompt(req.prompt())
                    .model(req.model())
                    .maxOutputTokens(req.maxOutputTokens() != null && req.maxOutputTokens() > 0 ? req.maxOutputTokens() : 1000)
                    .build();
            AIResponse response = aiClient.generate(request);
            return ResponseEntity.ok(response);
        } catch (PoolExhaustedException ex) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("error", "AI_PROVIDER_POOL_EXHAUSTED", "details", ex.getDetails()));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
        }
    }

    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@RequestBody ChatRequest req) {
        SseEmitter emitter = new SseEmitter(180_000L);
        streamExecutor.submit(() -> {
            try {
                AIRequest request = AIRequest.builder()
                        .prompt(req.prompt())
                        .model(req.model())
                        .maxOutputTokens(req.maxOutputTokens() != null && req.maxOutputTokens() > 0 ? req.maxOutputTokens() : 1000)
                        .build();

                aiClient.stream(request, chunk -> {
                    try {
                        emitter.send(SseEmitter.event()
                                .name("chunk")
                                .data(chunk));
                    } catch (Exception sendErr) {
                        emitter.completeWithError(sendErr);
                    }
                });
                emitter.complete();
            } catch (Exception ex) {
                emitter.completeWithError(ex);
            }
        });
        return emitter;
    }

    @PostMapping("/switch")
    public ResponseEntity switchMode(@RequestBody SwitchRequest req) {
        if (req.mode() != null && !req.mode().isBlank()) {
            aiClient.setMode(AIClient.Mode.valueOf(req.mode().trim().toUpperCase()));
        }
        if (req.accountId() != null && !req.accountId().isBlank()) {
            aiClient.selectProvider(req.accountId().trim());
        }
        return ResponseEntity.ok(Map.of(
                "mode", aiClient.getMode().name(),
                "providers", aiClient.getProviderStatus()
        ));
    }

    @GetMapping("/status")
    public List status() {
        return aiClient.getProviderStatus();
    }

    @GetMapping("/usage")
    public List usage() {
        return aiClient.getUsageSummary();
    }

    @PostMapping("/reset")
    public List reset() {
        aiClient.resetHealth();
        return aiClient.getProviderStatus();
    }

    private final HotReloadConfigManager hotReloadConfigManager;

// In constructor: inject HotReloadConfigManager alongside AIClient

    @PostMapping("/reload")
    public ResponseEntity reloadConfig() {
        try {
            hotReloadConfigManager.reloadNow();
            return ResponseEntity.ok(Map.of(
                    "status", "RELOADED",
                    "mode", aiClient.getMode().name(),
                    "providers", aiClient.getProviderStatus()
            ));
        } catch (Exception ex) {
            return ResponseEntity.badRequest().body(Map.of(
                    "status", "REJECTED",
                    "error", ex.getMessage()
            ));
        }
    }
}