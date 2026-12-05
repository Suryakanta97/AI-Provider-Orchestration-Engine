package com.ai.orchestrator.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class YamlConfigLoader {

    private static final Pattern ENV_PATTERN = Pattern.compile("\\$\\{([A-Z0-9_]+)}");
    private final ObjectMapper mapper = new ObjectMapper(new YAMLFactory());

    public AIConfiguration load(String filePath) {
        try {
            String rawYaml = Files.readString(Path.of(filePath), StandardCharsets.UTF_8);
            String resolvedYaml = resolveEnvironmentVariables(rawYaml);
            return mapper.readValue(resolvedYaml, AIConfiguration.class);
        } catch (Exception e) {
            throw new IllegalStateException("Unable to load AI configuration from " + filePath + ": " + e.getMessage(), e);
        }
    }

    private String resolveEnvironmentVariables(String yaml) {
        Matcher matcher = ENV_PATTERN.matcher(yaml);
        StringBuffer sb = new StringBuffer();
        while (matcher.find()) {
            String envName = matcher.group(1);
            String value = System.getenv(envName);
            if (value == null || value.isBlank()) {
                throw new IllegalStateException("Missing required environment variable: " + envName);
            }
            matcher.appendReplacement(sb, Matcher.quoteReplacement(value));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }
}