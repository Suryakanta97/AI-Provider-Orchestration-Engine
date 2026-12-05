package com.ai.orchestrator;

public class AIRequest {

    private final String prompt;
    private final String model;
    private final int maxOutputTokens;

    private AIRequest(String prompt, String model, int maxOutputTokens) {
        this.prompt = prompt;
        this.model = model;
        this.maxOutputTokens = maxOutputTokens;
    }

    public String getPrompt() {
        return prompt;
    }

    public String getModel() {
        return model;
    }

    public int getMaxOutputTokens() {
        return maxOutputTokens;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static class Builder {
        private String prompt;
        private String model;
        private int maxOutputTokens = 1000;

        public Builder prompt(String prompt) {
            this.prompt = prompt;
            return this;
        }

        public Builder model(String model) {
            this.model = model;
            return this;
        }

        public Builder maxOutputTokens(int maxOutputTokens) {
            this.maxOutputTokens = maxOutputTokens;
            return this;
        }

        public AIRequest build() {
            if (prompt == null || prompt.isBlank()) {
                throw new IllegalArgumentException("Prompt cannot be empty");
            }
            return new AIRequest(prompt, model, maxOutputTokens);
        }
    }
}