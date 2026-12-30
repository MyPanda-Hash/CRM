package com.crm.ai;

import com.crm.common.BizException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
 * 从 AiModelConfigService 动态读取当前激活模型配置。
 */
@Component
public class LlmClient {

    private static final Logger log = LoggerFactory.getLogger(LlmClient.class);

    private final AiModelConfigService config;
    private final ObjectMapper json = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    public LlmClient(AiModelConfigService config) {
        this.config = config;
    }

    public boolean enabled() {
        AiModelConfigService.Snapshot c = config.current();
        return !c.baseUrl().isBlank() && !c.apiKey().isBlank();
    }

    public String getModel() {
        return config.current().model();
    }

    /** 一次 chat/completions：可带 tools，返回完整响应节点。 */
    public JsonNode chat(List<Map<String, Object>> messages, List<Map<String, Object>> tools) {
        return chat(messages, tools, false, false);
    }

    public JsonNode chat(List<Map<String, Object>> messages, List<Map<String, Object>> tools,
                         boolean webSearch, boolean thinking) {
        AiModelConfigService.Snapshot cfg = config.current();
        if (cfg.baseUrl().isBlank() || cfg.apiKey().isBlank()) {
            throw new BizException(HttpStatus.SERVICE_UNAVAILABLE, "AI 未配置");
        }
        try {
            ObjectNode body = json.createObjectNode();
            body.put("model", cfg.model());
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
            if (webSearch) {
                body.put("enable_search", true);
            }
            if (thinking) {
                body.put("enable_thinking", true);
            }
            body.put("temperature", 0.3);
            body.put("max_tokens", 2000);

            HttpRequest.Builder rb = HttpRequest.newBuilder()
                    .uri(URI.create(cfg.baseUrl() + "/chat/completions"))
                    .timeout(Duration.ofSeconds(cfg.timeoutSeconds()))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + cfg.apiKey());
            AiModelConfigService.applyProviderHeaders(rb, cfg);

            HttpRequest req = rb.POST(HttpRequest.BodyPublishers.ofString(
                    json.writeValueAsString(body), StandardCharsets.UTF_8)).build();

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