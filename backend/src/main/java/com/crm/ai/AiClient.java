package com.crm.ai;

import com.crm.common.BizException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * OpenAI 兼容协议的极简客户端（DashScope compatible-mode / 任意兼容端点）。
 * 只做 chat/completions 一件事，不引第三方 SDK。
 */
@Component
public class AiClient {

    private static final Logger log = LoggerFactory.getLogger(AiClient.class);

    private final String baseUrl;
    private final String apiKey;
    private final String model;
    private final int timeoutSeconds;
    private final ObjectMapper json = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    public AiClient(@Value("${crm.ai.base-url:}") String baseUrl,
                    @Value("${crm.ai.api-key:}") String apiKey,
                    @Value("${crm.ai.model:qwen-plus}") String model,
                    @Value("${crm.ai.timeout-seconds:120}") int timeoutSeconds) {
        this.baseUrl = baseUrl == null ? "" : baseUrl.replaceAll("/+$", "");
        this.apiKey = apiKey == null ? "" : apiKey;
        this.model = model;
        this.timeoutSeconds = timeoutSeconds;
    }

    public boolean enabled() {
        return !baseUrl.isBlank() && !apiKey.isBlank();
    }

    public String getModel() {
        return model;
    }

    public String complete(String systemPrompt, String userPrompt) {
        return complete(systemPrompt, userPrompt, 2000);
    }

    /**
     * maxTokens 需要按场景调大：代码亮点分析一次要吐多条 JSON，2000 会被截断成半截数组。
     */
    public String complete(String systemPrompt, String userPrompt, int maxTokens) {
        return complete(systemPrompt, userPrompt, maxTokens, 0.3);
    }

    /**
     * 需要可复现的场景（例如需求抽取后要与库内标题去重）用 temperature=0：
     * 同一段输入两次跑出不同措辞，字符串去重就永远抓不住重复。
     */
    public String complete(String systemPrompt, String userPrompt, int maxTokens, double temperature) {
        List<Map<String, String>> messages = new ArrayList<>();
        if (systemPrompt != null && !systemPrompt.isBlank()) {
            messages.add(Map.of("role", "system", "content", systemPrompt));
        }
        messages.add(Map.of("role", "user", "content", userPrompt));
        return chat(messages, maxTokens, temperature);
    }

    public String chat(List<Map<String, String>> messages) {
        return chat(messages, 2000);
    }

    public String chat(List<Map<String, String>> messages, int maxTokens) {
        return chat(messages, maxTokens, 0.3);
    }

    public String chat(List<Map<String, String>> messages, int maxTokens, double temperature) {
        if (!enabled()) {
            throw new BizException(HttpStatus.SERVICE_UNAVAILABLE,
                    "AI 未配置：缺少 crm.ai.base-url 或 crm.ai.api-key");
        }
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", model);
            body.put("messages", messages);
            body.put("temperature", temperature);
            body.put("max_tokens", maxTokens);

            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + "/chat/completions"))
                    .timeout(Duration.ofSeconds(timeoutSeconds))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + apiKey)
                    .POST(HttpRequest.BodyPublishers.ofString(
                            json.writeValueAsString(body), StandardCharsets.UTF_8))
                    .build();

            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() / 100 != 2) {
                log.warn("AI 调用失败 HTTP {}: {}", resp.statusCode(),
                        resp.body() == null ? "" : resp.body().substring(0, Math.min(300, resp.body().length())));
                throw new BizException(HttpStatus.BAD_GATEWAY, "AI 服务返回 " + resp.statusCode());
            }
            JsonNode node = json.readTree(resp.body());
            JsonNode choices = node.path("choices");
            if (!choices.isArray() || choices.isEmpty()) {
                throw new BizException(HttpStatus.BAD_GATEWAY, "AI 返回内容为空");
            }
            return choices.get(0).path("message").path("content").asText("");
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.error("AI 调用异常", e);
            throw new BizException(HttpStatus.BAD_GATEWAY, "AI 调用异常：" + e.getMessage());
        }
    }
}
