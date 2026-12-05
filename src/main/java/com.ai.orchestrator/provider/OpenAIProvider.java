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

public class OpenAIProvider implements AIProvider {

    private final String accountId;
    private final String apiKey;
    private final String defaultModel;
    private final int priority;
    private final boolean enabled;

    private final HttpClient httpClient;
    private final ObjectMapper mapper = new ObjectMapper();

    public OpenAIProvider(String accountId, String apiKey, String defaultModel, int priority, boolean enabled) {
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
        return "openai";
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
            var body = mapper.createObjectNode();
            body.put("model", model);
            body.put("input", request.getPrompt());
            body.put("max_output_tokens", request.getMaxOutputTokens());

            HttpRequest httpRequest = HttpRequest.newBuilder()
                    .uri(URI.create("https://api.openai.com/v1/responses"))
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .timeout(Duration.ofSeconds(120))
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
                    .build();

            HttpResponse<String> response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw classifyError(response.statusCode(), response.body(), response.headers().firstValue("Retry-After").orElse(null));
            }

            JsonNode json = mapper.readTree(response.body());
            String content = extractOutputText(json);
            int inTokens = json.path("usage").path("input_tokens").asInt(0);
            int outTokens = json.path("usage").path("output_tokens").asInt(0);

            return new AIResponse(content, getProviderId(), accountId, model, inTokens, outTokens);
        } catch (ProviderException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ProviderException(TEMPORARY_FAILURE, "OpenAI request interrupted");
        } catch (Exception e) {
            throw new ProviderException(TEMPORARY_FAILURE, "OpenAI request failed: " + e.getMessage());
        }
    }

    @Override
    public void stream(AIRequest request, Consumer<AIChunk> onChunk) {
        try {
            String model = request.getModel() != null ? request.getModel() : defaultModel;
            var body = mapper.createObjectNode();
            body.put("model", model);
            body.put("input", request.getPrompt());
            body.put("max_output_tokens", request.getMaxOutputTokens());
            body.put("stream", true);

            HttpRequest httpRequest = HttpRequest.newBuilder()
                    .uri(URI.create("https://api.openai.com/v1/responses"))
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .header("Accept", "text/event-stream")
                    .timeout(Duration.ofSeconds(180))
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
                    .build();

            HttpResponse<InputStream> response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                String errBody = new String(response.body().readAllBytes(), StandardCharsets.UTF_8);
                throw classifyError(response.statusCode(), errBody, response.headers().firstValue("Retry-After").orElse(null));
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
                    if ("response.output_text.delta".equals(type)) {
                        String delta = event.path("delta").asText("");
                        if (!delta.isEmpty()) {
                            onChunk.accept(new AIChunk(delta, getProviderId(), accountId));
                        }
                    }
                }
            }
        } catch (ProviderException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ProviderException(TEMPORARY_FAILURE, "OpenAI stream interrupted");
        } catch (Exception e) {
            throw new ProviderException(TEMPORARY_FAILURE, "OpenAI stream failed: " + e.getMessage());
        }
    }

    private String extractOutputText(JsonNode json) {
        if (json.has("output_text") && !json.path("output_text").isMissingNode()) {
            return json.path("output_text").asText("");
        }
        StringBuilder sb = new StringBuilder();
        for (JsonNode item : json.path("output")) {
            for (JsonNode part : item.path("content")) {
                if ("output_text".equals(part.path("type").asText())) {
                    sb.append(part.path("text").asText(""));
                }
            }
        }
        return sb.toString();
    }

    private ProviderException classifyError(int status, String rawBody, String retryAfterHeader) {
        int retryAfter = parseRetryAfter(retryAfterHeader);
        String msg = rawBody;
        String code = "";
        try {
            JsonNode json = mapper.readTree(rawBody);
            msg = json.path("error").path("message").asText(rawBody);
            code = json.path("error").path("code").asText("");
        } catch (Exception ignored) {
        }

        if (status == 429) {
            String combined = (code + " " + msg).toLowerCase();
            if (combined.contains("insufficient_quota") || combined.contains("quota")
                    || combined.contains("credit_balance_exhausted") || combined.contains("spend_limit")) {
                return new ProviderException(QUOTA_EXHAUSTED, msg, retryAfter);
            }
            return new ProviderException(RATE_LIMITED, msg, retryAfter);
        }
        if (status == 401 || status == 403) {
            return new ProviderException(AUTHENTICATION_FAILED, msg, retryAfter);
        }
        if (status == 400 || status == 404 || status == 422) {
            return new ProviderException(INVALID_REQUEST, msg, retryAfter);
        }
        if (status >= 500) {
            return new ProviderException(TEMPORARY_FAILURE, msg, retryAfter);
        }
        return new ProviderException(UNKNOWN, msg, retryAfter);
    }

    private int parseRetryAfter(String header) {
        if (header == null || header.isBlank()) {
            return 30;
        }
        try {
            return Integer.parseInt(header.trim());
        } catch (NumberFormatException e) {
            return 30;
        }
    }
}