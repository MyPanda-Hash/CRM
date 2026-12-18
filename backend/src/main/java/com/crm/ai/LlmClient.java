package com.crm.ai;

import com.crm.common.BizException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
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
import java.util.List;
import java.util.Map;

/**
 * 带工具能力的 OpenAI 兼容客户端。
 * 与 AiClient 分工：AiClient 只拿一段文本；这里负责 chat/completions 的完整形状
 * （messages、tools、tool_calls 回填）。
 */
@Component
public class LlmClient {

    private static final Logger log = LoggerFactory.getLogger(LlmClient.class);

    private final String baseUrl;
    private final String apiKey;
    private final String model;
    private final int timeoutSeconds;
    private final ObjectMapper json = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    public LlmClient(@Value("${crm.ai.base-url:}") String baseUrl,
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

    /** 一次 chat/completions：可带 tools，返回完整响应节点。 */
    public JsonNode chat(List<Map<String, Object>> messages, List<Map<String, Object>> tools) {
        return chat(messages, tools, false, false);
    }

    /**
     * 带能力开关的调用。
     *
     * @param webSearch true 时给 DashScope 传 enable_search，让它联网检索；
     *                  chat-demo 的「智能搜索」开关映射到这里。
     * @param thinking  true 时给传 enable_thinking；chat-demo 的「深度思考」
     *                  （Anthropic 协议的 thinking.type=enabled）映射到这里。
     */
    public JsonNode chat(List<Map<String, Object>> messages, List<Map<String, Object>> tools,
                         boolean webSearch, boolean thinking) {
        if (!enabled()) {
            throw new BizException(HttpStatus.SERVICE_UNAVAILABLE, "AI 未配置");
        }
        try {
            ObjectNode body = json.createObjectNode();
            body.put("model", model);
            ArrayNode msgArr = body.putArray("messages");
            for (Map<String, Object> m : messages) {
                msgArr.addPOJO(m);
            }
            if (tools != null && !tools.isEmpty()) {
                ArrayNode toolArr = body.putArray("tools");
                for (Map<String, Object> t : tools) {
                    toolArr.addPOJO(t);
                }
                body.put("tool_choice", "auto");
            }
            // 只有显式打开才传，避免不支持的模型因未知字段报错
            if (webSearch) {
                body.put("enable_search", true);
            }
            if (thinking) {
                body.put("enable_thinking", true);
            }
            body.put("temperature", 0.3);
            body.put("max_tokens", 2000);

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
                log.warn("LLM 调用失败 HTTP {}: {}", resp.statusCode(), brief(resp.body()));
                throw new BizException(HttpStatus.BAD_GATEWAY, "AI 服务返回 " + resp.statusCode());
            }
            return json.readTree(resp.body());
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.error("LLM 调用异常", e);
            throw new BizException(HttpStatus.BAD_GATEWAY, "AI 调用异常：" + e.getMessage());
        }
    }

    private static String brief(String s) {
        if (s == null) return "";
        return s.length() <= 300 ? s : s.substring(0, 300);
    }
}