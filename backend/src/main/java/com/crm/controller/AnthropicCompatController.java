package com.crm.controller;

import com.crm.ai.AgentEngine;
import com.crm.common.BizException;
import com.crm.entity.Client;
import com.crm.mapper.ClientMapper;
import com.crm.security.AuthUser;
import com.crm.security.CurrentUser;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Anthropic Messages 协议兼容层 —— 给 DeepSeek 官方 chat-demo 用。
 *
 * chat-demo 的请求路径被构建期常量固定为 ${API_ORIGIN}/anthropic/v1/messages，
 * 不能按客户改路径。所以 clientId 从 cookie（同源自动带）或 header 取。
 */
@RestController
@RequestMapping("/api/anthropic")
public class AnthropicCompatController {

    private static final Logger log = LoggerFactory.getLogger(AnthropicCompatController.class);
    private static final ObjectMapper json = new ObjectMapper();
    private static final ExecutorService POOL = Executors.newFixedThreadPool(4);

    /** CRM 前端在打开对话前写入，值为客户 id。 */
    public static final String CLIENT_COOKIE = "crm_client";

    private final AgentEngine engine;
    private final ClientMapper clientMapper;

    public AnthropicCompatController(AgentEngine engine, ClientMapper clientMapper) {
        this.engine = engine;
        this.clientMapper = clientMapper;
    }

    @PostMapping(value = "/v1/messages", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter messages(@RequestBody Map<String, Object> body,
                               HttpServletRequest request,
                               @RequestHeader(value = "x-crm-client", required = false) String headerClient) {
        AuthUser user = CurrentUser.get();
        Long clientId = resolveClientId(request, headerClient);
        CurrentUser.assertCanRead(clientId);

        String question = extractQuestion(body);
        List<Map<String, Object>> history = extractHistory(body);

        // chat-demo 的两个开关：thinking.type=enabled / tools 里有 web_search
        boolean thinking = isThinkingEnabled(body);
        boolean webSearch = hasWebSearchTool(body);

        SseEmitter emitter = new SseEmitter(180_000L);
        String msgId = "msg_" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);

        POOL.submit(() -> {
            try {
                var auth = new UsernamePasswordAuthenticationToken(
                        user, null, List.of(new SimpleGrantedAuthority("ROLE_" + user.role())));
                SecurityContextHolder.getContext().setAuthentication(auth);
                try {
                    Map<String, Object> message = new LinkedHashMap<>();
                    message.put("id", msgId);
                    message.put("type", "message");
                    message.put("role", "assistant");
                    message.put("model", "crm-agent");
                    message.put("content", List.of());
                    message.put("stop_reason", null);
                    message.put("stop_sequence", null);
                    message.put("usage", usage(0, 0));

                    Map<String, Object> start = new LinkedHashMap<>();
                    start.put("type", "message_start");
                    start.put("message", message);
                    send(emitter, "message_start", start);

                    send(emitter, "content_block_start", Map.of(
                            "type", "content_block_start", "index", 0,
                            "content_block", Map.of("type", "text", "text", "")));

                    AgentEngine.TurnResult result = engine.runTurn(clientId, history, question, webSearch, thinking);
                    String text = result.text() == null ? "" : result.text();

                    for (String chunk : splitChunks(text)) {
                        Map<String, Object> d = new LinkedHashMap<>();
                        d.put("type", "content_block_delta");
                        d.put("index", 0);
                        d.put("delta", Map.of("type", "text_delta", "text", chunk));
                        send(emitter, "content_block_delta", d);
                    }

                    send(emitter, "content_block_stop", Map.of("type", "content_block_stop", "index", 0));

                    Map<String, Object> stopDelta = new LinkedHashMap<>();
                    stopDelta.put("stop_reason", "end_turn");
                    stopDelta.put("stop_sequence", null);
                    Map<String, Object> msgDelta = new LinkedHashMap<>();
                    msgDelta.put("type", "message_delta");
                    msgDelta.put("delta", stopDelta);
                    msgDelta.put("usage", usage(0, estimateTokens(text)));
                    send(emitter, "message_delta", msgDelta);

                    send(emitter, "message_stop", Map.of("type", "message_stop"));
                    emitter.complete();
                } finally {
                    SecurityContextHolder.clearContext();
                }
            } catch (BizException e) {
                log.warn("Agent 调用失败: {}", e.getMessage());
                sendError(emitter, e.getMessage());
                emitter.completeWithError(e);
            } catch (Exception e) {
                log.error("Anthropic 兼容层异常", e);
                sendError(emitter, e.getMessage() == null ? "服务端异常" : e.getMessage());
                emitter.completeWithError(e);
            }
        });

        return emitter;
    }

    private void sendError(SseEmitter emitter, String message) {
        try {
            Map<String, Object> err = new LinkedHashMap<>();
            err.put("type", "error");
            err.put("error", Map.of("type", "api_error", "message", message));
            send(emitter, "error", err);
        } catch (Exception ignored) {
            // 连接已断，忽略
        }
    }

    /**
     * 客户 id 三个来源，按优先级：
     * ① x-crm-client 头（脚本/调试用）
     * ② crm_client cookie（CRM 前端打开对话前写入，chat-demo 改不了路径只能走这个）
     * ③ 用户被授权的唯一客户（单客户场景自动兜底）
     */
    private Long resolveClientId(HttpServletRequest request, String headerClient) {
        if (headerClient != null && !headerClient.isBlank()) {
            return parseClientId(headerClient);
        }
        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie c : cookies) {
                if (CLIENT_COOKIE.equals(c.getName()) && c.getValue() != null && !c.getValue().isBlank()) {
                    return parseClientId(c.getValue());
                }
            }
        }
        AuthUser user = CurrentUser.get();
        Set<Long> scope = user.scopeFilter();
        if (scope != null && scope.size() == 1) {
            return scope.iterator().next();
        }
        throw new BizException("未指定当前客户。请在客户详情页内打开对话。");
    }

    private Long parseClientId(String raw) {
        try {
            Long id = Long.parseLong(raw.trim());
            Client c = clientMapper.selectById(id);
            if (c == null) {
                throw new BizException("客户不存在");
            }
            return id;
        } catch (NumberFormatException e) {
            throw new BizException("客户 id 格式不正确");
        }
    }

    private static Map<String, Object> usage(int input, int output) {
        Map<String, Object> u = new LinkedHashMap<>();
        u.put("input_tokens", input);
        u.put("cache_creation_input_tokens", 0);
        u.put("cache_read_input_tokens", 0);
        u.put("output_tokens", output);
        return u;
    }

    private static int estimateTokens(String s) {
        if (s == null) return 0;
        return Math.max(1, s.length() / 2);
    }

    private static List<String> splitChunks(String text) {
        List<String> out = new ArrayList<>();
        if (text.isEmpty()) return out;
        int step = 80;
        for (int i = 0; i < text.length(); i += step) {
            out.add(text.substring(i, Math.min(text.length(), i + step)));
        }
        return out;
    }

    private void send(SseEmitter emitter, String event, Object data) throws IOException {
        emitter.send(SseEmitter.event()
                .name(event)
                .data(json.writeValueAsString(data), MediaType.APPLICATION_JSON));
    }

    private String extractQuestion(Map<String, Object> body) {
        Object msgs = body.get("messages");
        if (!(msgs instanceof List<?> list) || list.isEmpty()) {
            throw new BizException("messages 为空");
        }
        for (int i = list.size() - 1; i >= 0; i--) {
            if (list.get(i) instanceof Map<?, ?> m && "user".equals(m.get("role"))) {
                String t = textOf(m.get("content"));
                if (!t.isBlank()) return t;
            }
        }
        throw new BizException("没有 user 消息");
    }

    private List<Map<String, Object>> extractHistory(Map<String, Object> body) {
        Object msgs = body.get("messages");
        if (!(msgs instanceof List<?> list)) return List.of();
        List<Map<String, Object>> history = new ArrayList<>();
        for (int i = 0; i < list.size() - 1; i++) {
            if (!(list.get(i) instanceof Map<?, ?> m)) continue;
            String role = String.valueOf(m.get("role"));
            if (!"user".equals(role) && !"assistant".equals(role)) continue;
            String text = textOf(m.get("content"));
            if (!text.isBlank()) {
                Map<String, Object> h = new LinkedHashMap<>();
                h.put("role", role);
                h.put("content", text);
                history.add(h);
            }
        }
        return history;
    }

    /** 深度思考：Anthropic 协议的 thinking.type = enabled|disabled */
    private boolean isThinkingEnabled(Map<String, Object> body) {
        Object t = body.get("thinking");
        if (t instanceof Map<?, ?> m) {
            return "enabled".equals(String.valueOf(m.get("type")));
        }
        return false;
    }

    /** 智能搜索：chat-demo 在 tools 里声明 deepseek_web_search 表示开启 */
    private boolean hasWebSearchTool(Map<String, Object> body) {
        Object tools = body.get("tools");
        if (!(tools instanceof List<?> list)) return false;
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> m)) continue;
            String type = String.valueOf(m.get("type"));
            String name = String.valueOf(m.get("name"));
            if (type.contains("web_search") || name.contains("web_search")) {
                return true;
            }
        }
        return false;
    }

    private static String textOf(Object content) {
        if (content instanceof String s) return s;
        if (content instanceof List<?> blocks) {
            StringBuilder sb = new StringBuilder();
            for (Object b : blocks) {
                if (b instanceof Map<?, ?> bm && "text".equals(bm.get("type"))) {
                    sb.append(bm.get("text"));
                }
            }
            return sb.toString();
        }
        return "";
    }
}