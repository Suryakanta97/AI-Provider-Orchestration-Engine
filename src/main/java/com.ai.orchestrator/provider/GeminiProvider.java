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

public class GeminiProvider implements AIProvider {

    private final String accountId;
    private final String apiKey;
    private final String defaultModel;
    private final int priority;
    private final boolean enabled;

    private final HttpClient httpClient;
    private final ObjectMapper mapper = new ObjectMapper();

    public GeminiProvider(String accountId, String apiKey, String defaultModel, int priority, boolean enabled) {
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
        return "gemini";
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
            String url = String.format(
                    "https://generativelanguage.googleapis.com/v1beta/models/%s:generateContent",
                    model
            );

            var body = buildPayload(request);
            HttpRequest httpRequest = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .header("x-goog-api-key", apiKey)
                    .header("Content-Type", "application/json")
                    .timeout(Duration.ofSeconds(120))
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
                    .build();

            HttpResponse<String> response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw classifyError(response.statusCode(), response.body());
            }

            JsonNode json = mapper.readTree(response.body());
            String text = extractText(json);
            int inTokens = json.path("usageMetadata").path("promptTokenCount").asInt(0);
            int outTokens = json.path("usageMetadata").path("candidatesTokenCount").asInt(0);

            return new AIResponse(text, getProviderId(), accountId, model, inTokens, outTokens);
        } catch (ProviderException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ProviderException(TEMPORARY_FAILURE, "Gemini request interrupted");
        } catch (Exception e) {
            throw new ProviderException(TEMPORARY_FAILURE, "Gemini request failed: " + e.getMessage());
        }
    }

    @Override
    public void stream(AIRequest request, Consumer<AIChunk> onChunk) {
        try {
            String model = request.getModel() != null ? request.getModel() : defaultModel;
            String url = String.format(
                    "https://generativelanguage.googleapis.com/v1beta/models/%s:streamGenerateContent?alt=sse",
                    model
            );

            var body = buildPayload(request);
            HttpRequest httpRequest = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .header("x-goog-api-key", apiKey)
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
                    JsonNode node = mapper.readTree(data);
                    String chunkText = extractText(node);
                    if (!chunkText.isEmpty()) {
                        onChunk.accept(new AIChunk(chunkText, getProviderId(), accountId));
                    }
                }
            }
        } catch (ProviderException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ProviderException(TEMPORARY_FAILURE, "Gemini stream interrupted");
        } catch (Exception e) {
            throw new ProviderException(TEMPORARY_FAILURE, "Gemini stream failed: " + e.getMessage());
        }
    }

    private com.fasterxml.jackson.databind.node.ObjectNode buildPayload(AIRequest request) {
        var root = mapper.createObjectNode();
        var contents = root.putArray("contents");
        var contentObj = contents.addObject();
        var parts = contentObj.putArray("parts");
        parts.addObject().put("text", request.getPrompt());

        var genConfig = root.putObject("generationConfig");
        genConfig.put("maxOutputTokens", request.getMaxOutputTokens());
        return root;
    }

    private String extractText(JsonNode json) {
        StringBuilder sb = new StringBuilder();
        for (JsonNode candidate : json.path("candidates")) {
            for (JsonNode part : candidate.path("content").path("parts")) {
                sb.append(part.path("text").asText(""));
            }
        }
        return sb.toString();
    }

    private ProviderException classifyError(int status, String rawBody) {
        String msg = rawBody;
        try {
            JsonNode json = mapper.readTree(rawBody);
            msg = json.path("error").path("message").asText(rawBody);
        } catch (Exception ignored) {
        }
        String lower = msg.toLowerCase();

        if (status == 429) {
            if (lower.contains("quota") || lower.contains("billing") || lower.contains("resource_exhausted")) {
                return new ProviderException(QUOTA_EXHAUSTED, msg);
            }
            return new ProviderException(RATE_LIMITED, msg);
        }
        if (status == 401 || status == 403) {
            return new ProviderException(AUTHENTICATION_FAILED, msg);
        }
        if (status == 400 || status == 404) {
            return new ProviderException(INVALID_REQUEST, msg);
        }
        if (status >= 500) {
            return new ProviderException(TEMPORARY_FAILURE, msg);
        }
        return new ProviderException(UNKNOWN, msg);
    }
}