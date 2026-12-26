package com.nmu.tripassistant.agent.llm;

import com.nmu.tripassistant.common.util.Jsons;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Set;

@Component
public class StructuredLlm {

    private static final Logger log = LoggerFactory.getLogger(StructuredLlm.class);
    private static final Set<String> PLACEHOLDERS = Set.of(
            "sk-not-configured", "sk-your-key", "your-api-key", "changeme", "change-me", "none", "null"
    );

    private final ChatClient chatClient;
    private final boolean enabled;
    private final String modelName;

    public StructuredLlm(ObjectProvider<ChatClient.Builder> builder,
                         @Value("${spring.ai.openai.api-key:}") String apiKey,
                         @Value("${trip.llm.enabled:true}") boolean configEnabled,
                         @Value("${spring.ai.openai.chat.options.model:deepseek-chat}") String modelName) {
        this.enabled = configEnabled && isValidKey(apiKey);
        ChatClient.Builder b = builder.getIfAvailable();
        this.chatClient = b == null ? null : b.build();
        this.modelName = modelName;
    }

    public record LlmResult<T>(T value, Integer totalTokens) {
        public static <T> LlmResult<T> empty() {
            return new LlmResult<>(null, null);
        }
    }

    public boolean enabled() {
        return enabled && chatClient != null;
    }

    public String modelName() {
        return modelName;
    }

    public <T> T generate(Class<T> type, String system, String user) {
        return generateWithUsage(type, system, user).value();
    }

    public <T> LlmResult<T> generateWithUsage(Class<T> type, String system, String user) {
        if (!enabled()) {
            return LlmResult.empty();
        }
        BeanOutputConverter<T> converter = new BeanOutputConverter<>(type);
        String format = converter.getFormat();
        Exception last = null;
        int accumulatedTokens = 0;
        boolean hasTokenUsage = false;
        for (int i = 0; i < 2; i++) {
            try {
                ChatResponse response = chatClient.prompt()
                        .system(system + "\n严格按以下 JSON Schema 输出，不要包含 Markdown 代码块或额外解释：\n" + format)
                        .user(user)
                        .call()
                        .chatResponse();
                Integer tokens = extractTokens(response);
                if (tokens != null) {
                    accumulatedTokens += tokens;
                    hasTokenUsage = true;
                }
                String content = response != null && response.getResult() != null
                        && response.getResult().getOutput() != null
                        ? response.getResult().getOutput().getText() : null;
                String cleaned = normalizeJson(stripFence(content));
                if (cleaned == null || cleaned.isBlank()) {
                    continue;
                }
                T value = converter.convert(cleaned);
                if (value != null) {
                    return new LlmResult<>(value, hasTokenUsage ? accumulatedTokens : null);
                }
            } catch (Exception e) {
                last = e;
                log.warn("structured llm attempt {} failed: {}", i + 1, e.getMessage());
            }
        }
        if (last != null) {
            log.warn("structured llm gave up: {}", last.getMessage());
        }
        return new LlmResult<>(null, hasTokenUsage ? accumulatedTokens : null);
    }

    public String generateText(String system, String user) {
        if (!enabled()) {
            return null;
        }
        try {
            return chatClient.prompt().system(system).user(user).call().content();
        } catch (Exception e) {
            log.warn("llm text failed: {}", e.getMessage());
            return null;
        }
    }

    public static boolean isValidKey(String apiKey) {
        if (apiKey == null) {
            return false;
        }
        String trimmed = apiKey.trim();
        if (trimmed.isEmpty()) {
            return false;
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (PLACEHOLDERS.contains(lower)) {
            return false;
        }
        return !lower.startsWith("sk-not-configured") && !lower.startsWith("sk-your-");
    }

    private Integer extractTokens(ChatResponse response) {
        if (response == null || response.getMetadata() == null) {
            return null;
        }
        Usage usage = response.getMetadata().getUsage();
        if (usage == null) {
            return null;
        }
        Integer total = usage.getTotalTokens();
        if (total != null && total > 0) {
            return total;
        }
        Integer prompt = usage.getPromptTokens();
        Integer completion = usage.getCompletionTokens();
        if (prompt != null || completion != null) {
            return (prompt == null ? 0 : prompt) + (completion == null ? 0 : completion);
        }
        return null;
    }

    public static String stripFence(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim();
        if (s.startsWith("```")) {
            int nl = s.indexOf('\n');
            int end = s.lastIndexOf("```");
            if (nl > 0 && end > nl) {
                s = s.substring(nl + 1, end).trim();
            }
        }
        int firstBrace = s.indexOf('{');
        int lastBrace = s.lastIndexOf('}');
        if (firstBrace >= 0 && lastBrace > firstBrace && (firstBrace > 0 || lastBrace < s.length() - 1)) {
            s = s.substring(firstBrace, lastBrace + 1).trim();
        }
        return s;
    }

    /**
     * LLM 偶发在同一对象内重复输出同名 key，Jackson record creator 不支持二次赋值；
     * 先读成 JsonNode 树（同名 key 保留最后一个）再序列化，避免 record 反序列化抛 InvalidDefinitionException。
     */
    public static String normalizeJson(String cleaned) {
        if (cleaned == null || cleaned.isBlank()) {
            return cleaned;
        }
        try {
            return Jsons.mapper().readTree(cleaned).toString();
        } catch (Exception e) {
            return cleaned;
        }
    }

    public <T> T parseOrNull(String json, Class<T> type) {
        try {
            return Jsons.fromJson(normalizeJson(stripFence(json)), type);
        } catch (Exception e) {
            return null;
        }
    }
}
