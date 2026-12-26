package com.nmu.tripassistant.config;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Spring AI OpenAI 1.0 默认 completionsPath 为 /v1/chat/completions。
 * 仅当未自定义非 /v1 的 completions-path 时，剥离 base-url / chat.base-url 尾部多余 /v1 避免 404。
 */
public class OpenAiBaseUrlPostProcessor implements EnvironmentPostProcessor {

    private static final String BASE_URL_KEY = "spring.ai.openai.base-url";
    private static final String CHAT_BASE_URL_KEY = "spring.ai.openai.chat.base-url";
    private static final String COMPLETIONS_PATH_KEY = "spring.ai.openai.chat.completions-path";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        String customPath = environment.getProperty(COMPLETIONS_PATH_KEY);
        if (customPath != null && !customPath.isBlank() && !customPath.trim().startsWith("/v1")) {
            return;
        }
        Map<String, Object> overrides = new LinkedHashMap<>();
        normalizeKey(environment, BASE_URL_KEY, overrides);
        normalizeKey(environment, CHAT_BASE_URL_KEY, overrides);
        if (!overrides.isEmpty()) {
            environment.getPropertySources().addFirst(
                    new MapPropertySource("tripOpenAiBaseUrlNormalized", overrides)
            );
        }
    }

    private void normalizeKey(ConfigurableEnvironment env, String key, Map<String, Object> overrides) {
        String raw = env.getProperty(key);
        String normalized = normalize(raw);
        if (normalized != null && !normalized.equals(raw)) {
            overrides.put(key, normalized);
        }
    }

    public static String normalize(String raw) {
        if (raw == null || raw.isBlank()) {
            return raw;
        }
        String s = raw.trim();
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        if (s.endsWith("/v1")) {
            s = s.substring(0, s.length() - 3);
        }
        return s;
    }
}
