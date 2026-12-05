package com.ai.orchestrator.provider;

import com.ai.orchestrator.AIRequest;
import com.ai.orchestrator.AIResponse;
import com.ai.orchestrator.AIChunk;
import com.ai.orchestrator.exception.ProviderException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.function.Consumer;

import static com.ai.orchestrator.exception.ProviderException.FailureType.*;

public class ClaudeProvider implements AIProvider {

    private final String accountId;
    private final String apiKey;
    private final String defaultModel;
    private final int priority;
    private final boolean enabled;

    private final HttpClient httpClient;
    private final ObjectMapper mapper = new ObjectMapper();

    public ClaudeProvider(String accountId, String apiKey, String defaultModel, int priority, boolean enabled) {
        this.accountId = accountId;
        this.apiKey = apiKey;
        this.defaultModel = defaultModel;
        this.priority = priority;
        this.enabled = enabled;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(20))
                .build();
    }

    @Override
    public String getProviderId() {
        return "claude";
    }

    @Override
    public String getAccountId() {
        return accountId;
    }

    @Override
    public String getDefaultModel() {
        return defaultModel;
    }

    @Override
    public int getPriority() {
        return priority;
    }

    @Override
    public boolean isEnabled() {
        return enabled;
    }

    @Override
    public AIResponse generate(AIRequest request) {
        try {
            String model = request.getModel() != null ? request.getModel() : defaultModel;
            var body = buildPayload(request, model, false);

            HttpRequest httpRequest = HttpRequest.newBuilder()
                    .uri(URI.create("https://api.anthropic.com/v1/messages"))
                    .header("x-api-key", apiKey)
                    .header("anthropic-version", "2023-06-01")
                    .header("Content-Type", "application/json")
                    .timeout(Duration.ofSeconds(120))
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
                    .build();

            HttpResponse<String> response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw classifyError(response.statusCode(), response.body());
            }

            JsonNode json = mapper.readTree(response.body());
            StringBuilder text = new StringBuilder();
            for (JsonNode block : json.path("content")) {
                if ("text".equals(block.path("type").asText())) {
                    text.append(block.path("text").asText(""));
                }
            }
            int inTokens = json.path("usage").path("input_tokens").asInt(0);
            int outTokens = json.path("usage").path("output_tokens").asInt(0);

            return new AIResponse(text.toString(), getProviderId(), accountId, model, inTokens, outTokens);
        } catch (ProviderException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ProviderException(TEMPORARY_FAILURE, "Claude request interrupted");
        } catch (Exception e) {
            throw new ProviderException(TEMPORARY_FAILURE, "Claude request failed: " + e.getMessage());
        }
    }

    @Override
    public void stream(AIRequest request, Consumer<AIChunk> onChunk) {
        try {
            String model = request.getModel() != null ? request.getModel() : defaultModel;
            var body = buildPayload(request, model, true);

            HttpRequest httpRequest = HttpRequest.newBuilder()
                    .uri(URI.create("https://api.anthropic.com/v1/messages"))
                    .header("x-api-key", apiKey)
                    .header("anthropic-version", "2023-06-01")
                    .header("Content-Type", "application/json")
                    .header("Accept", "text/event-stream")
                    .timeout(Duration.ofSeconds(180))
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
                    .build();

            HttpResponse<InputStream> response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                String errBody = new String(response.body().readAllBytes(), StandardCharsets.UTF_8);
                throw classifyError(response.statusCode(), errBody);
            }

            try (BufferedReader reader = new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (!line.startsWith("data:")) {
                        continue;
                    }
                    String data = line.substring(5).trim();
                    if (data.isEmpty() || "[DONE]".equals(data)) {
                        continue;
                    }
                    JsonNode event = mapper.readTree(data);
                    String type = event.path("type").asText("");
                    if ("content_block_delta".equals(type)
                            && "text_delta".equals(event.path("delta").path("type").asText(""))) {
                        String deltaText = event.path("delta").path("text").asText("");
                        if (!deltaText.isEmpty()) {
                            onChunk.accept(new AIChunk(deltaText, getProviderId(), accountId));
                        }
                    }
                }
            }
        } catch (ProviderException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ProviderException(TEMPORARY_FAILURE, "Claude stream interrupted");
        } catch (Exception e) {
            throw new ProviderException(TEMPORARY_FAILURE, "Claude stream failed: " + e.getMessage());
        }
    }

    private com.fasterxml.jackson.databind.node.ObjectNode buildPayload(AIRequest request, String model, boolean stream) {
        var root = mapper.createObjectNode();
        root.put("model", model);
        root.put("max_tokens", request.getMaxOutputTokens());
        root.put("stream", stream);

        var messages = root.putArray("messages");
        var msg = messages.addObject();
        msg.put("role", "user");
        msg.put("content", request.getPrompt());
        return root;
    }

    private ProviderException classifyError(int status, String rawBody) {
        String msg = rawBody;
        String type = "";
        try {
            JsonNode json = mapper.readTree(rawBody);
            msg = json.path("error").path("message").asText(rawBody);
            type = json.path("error").path("type").asText("");
        } catch (Exception ignored) {
        }
        String combined = (type + " " + msg).toLowerCase();

        if (status == 429) {
            if (combined.contains("credit") || combined.contains("quota") || combined.contains("billing") || combined.contains("spend")) {
                return new ProviderException(QUOTA_EXHAUSTED, msg);
            }
            return new ProviderException(RATE_LIMITED, msg);
        }
        if (status == 401 || status == 403) {
            return new ProviderException(AUTHENTICATION_FAILED, msg);
        }
        if (status == 400 || status == 422) {
            return new ProviderException(INVALID_REQUEST, msg);
        }
        if (status >= 500) {
            return new ProviderException(TEMPORARY_FAILURE, msg);
        }
        return new ProviderException(UNKNOWN, msg);
    }
}