package com.crm.ai;

import com.crm.code.CredentialCipher;
import com.crm.common.BizException;
import com.crm.security.CurrentUser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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
 * 动态 AI 模型配置服务（对应 V12 crm_ai_config 表）：
 * 支持在页面维护多套 OpenAI 兼容模型配置并随时切换当前启用模型；
 * 无数据库激活记录时自动回退到环境变量 crm.ai.* 默认值。
 */
@Service
public class AiModelConfigService {

    private final JdbcTemplate jdbc;
    private final CredentialCipher cipher;
    private final String envBaseUrl;
    private final String envApiKey;
    private final String envModel;
    private final int envTimeoutSeconds;
    private final ObjectMapper json = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();
    private volatile Snapshot cache;

    public AiModelConfigService(
            JdbcTemplate jdbc,
            CredentialCipher cipher,
            @Value("${crm.ai.base-url:}") String envBaseUrl,
            @Value("${crm.ai.api-key:}") String envApiKey,
            @Value("${crm.ai.model:qwen-plus}") String envModel,
            @Value("${crm.ai.timeout-seconds:120}") int envTimeoutSeconds) {
        this.jdbc = jdbc;
        this.cipher = cipher;
        this.envBaseUrl = normalize(envBaseUrl);
        this.envApiKey = envApiKey == null ? "" : envApiKey;
        this.envModel = (envModel == null || envModel.isBlank()) ? "qwen-plus" : envModel;
        this.envTimeoutSeconds = envTimeoutSeconds > 0 ? envTimeoutSeconds : 120;
    }

    public Snapshot current() {
        Snapshot s = this.cache;
        if (s == null) {
            synchronized (this) {
                s = this.cache;
                if (s == null) {
                    s = load();
                    this.cache = s;
                }
            }
        }
        return s;
    }

    public void evict() {
        this.cache = null;
    }

    private Snapshot load() {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT name, provider, base_url, api_key_cipher, model, timeout_seconds " +
                "FROM crm_ai_config WHERE active = TRUE ORDER BY id LIMIT 1");
        if (rows.isEmpty()) {
            return new Snapshot("环境变量默认", "env", envBaseUrl, envApiKey, envModel, envTimeoutSeconds, false);
        }
        Map<String, Object> r = rows.get(0);
        String apiKey = envApiKey;
        String enc = str(r.get("api_key_cipher"));
        if (!enc.isBlank()) {
            try {
                apiKey = cipher.decrypt(enc);
            } catch (Exception e) {
                apiKey = "";
            }
        }
        return new Snapshot(
                str(r.get("name")),
                str(r.get("provider")),
                normalize(str(r.get("base_url"))),
                apiKey,
                str(r.get("model")),
                intVal(r.get("timeout_seconds"), envTimeoutSeconds),
                true
        );
    }

    public Map<String, Object> state() {
        requireAdmin();
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT c.id, c.name, c.provider, c.base_url, c.model, c.timeout_seconds, c.active, " +
                "c.api_key_cipher IS NOT NULL AS has_key, c.api_key_hint, c.updated_at, u.username AS updated_by " +
                "FROM crm_ai_config c LEFT JOIN sys_user u ON u.id = c.updated_by " +
                "ORDER BY c.active DESC, c.id");
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", ((Number) r.get("id")).longValue());
            m.put("name", r.get("name"));
            m.put("provider", r.get("provider"));
            m.put("baseUrl", r.get("base_url"));
            m.put("model", r.get("model"));
            m.put("timeoutSeconds", intVal(r.get("timeout_seconds"), 120));
            m.put("active", Boolean.TRUE.equals(r.get("active")));
            m.put("apiKeyConfigured", Boolean.TRUE.equals(r.get("has_key")));
            m.put("apiKeyHint", r.get("api_key_hint"));
            m.put("updatedAt", r.get("updated_at") == null ? null : String.valueOf(r.get("updated_at")));
            m.put("updatedBy", r.get("updated_by"));
            items.add(m);
        }
        Snapshot s = current();
        Map<String, Object> eff = new LinkedHashMap<>();
        eff.put("name", s.name());
        eff.put("provider", s.provider());
        eff.put("baseUrl", s.baseUrl());
        eff.put("model", s.model());
        eff.put("timeoutSeconds", s.timeoutSeconds());
        eff.put("apiKeyConfigured", !s.apiKey().isBlank());
        eff.put("apiKeyHint", CredentialCipher.hint(s.apiKey()));
        eff.put("fromDb", s.fromDb());

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("items", items);
        res.put("effective", eff);
        return res;
    }

    @Transactional
    public Map<String, Object> create(SaveRequest req) {
        requireAdmin();
        String baseUrl = requireBaseUrl(req.baseUrl());
        String model = requireModel(req.model());
        int timeout = timeoutOrDefault(req.timeoutSeconds(), 120);
        String name = (req.name() == null || req.name().isBlank())
                ? deriveName(req.provider(), model)
                : req.name().trim();
        if (name.length() > 120) name = name.substring(0, 120);
        String provider = (req.provider() == null || req.provider().isBlank()) ? "custom" : req.provider().trim();
        String key = req.apiKey() == null ? "" : req.apiKey().trim();
        String enc = key.isBlank() ? null : cipher.encrypt(key);
        String hint = key.isBlank() ? null : CredentialCipher.hint(key);

        Boolean anyActive = jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM crm_ai_config WHERE active)", Boolean.class);
        boolean active = !Boolean.TRUE.equals(anyActive);
        Long uid = CurrentUser.get().id();

        jdbc.update(
                "INSERT INTO crm_ai_config (name, provider, base_url, api_key_cipher, api_key_hint, model, timeout_seconds, active, created_by, updated_by) " +
                "VALUES (?,?,?,?,?,?,?,?,?,?)",
                name, provider, baseUrl, enc, hint, model, timeout, active, uid, uid);
        evict();
        return state();
    }

    @Transactional
    public Map<String, Object> update(Long id, SaveRequest req) {
        requireAdmin();
        Integer exists = jdbc.queryForObject("SELECT count(*) FROM crm_ai_config WHERE id = ?", Integer.class, id);
        if (exists == null || exists == 0) {
            throw new BizException(HttpStatus.NOT_FOUND, "模型配置不存在");
        }
        String baseUrl = requireBaseUrl(req.baseUrl());
        String model = requireModel(req.model());
        int timeout = timeoutOrDefault(req.timeoutSeconds(), 120);
        String name = (req.name() == null || req.name().isBlank())
                ? deriveName(req.provider(), model)
                : req.name().trim();
        if (name.length() > 120) name = name.substring(0, 120);
        String provider = (req.provider() == null || req.provider().isBlank()) ? "custom" : req.provider().trim();
        String key = req.apiKey() == null ? "" : req.apiKey().trim();
        Long uid = CurrentUser.get().id();

        if (!key.isBlank()) {
            jdbc.update(
                    "UPDATE crm_ai_config SET name=?, provider=?, base_url=?, model=?, timeout_seconds=?, " +
                    "api_key_cipher=?, api_key_hint=?, updated_by=?, updated_at=now() WHERE id=?",
                    name, provider, baseUrl, model, timeout, cipher.encrypt(key), CredentialCipher.hint(key), uid, id);
        } else {
            jdbc.update(
                    "UPDATE crm_ai_config SET name=?, provider=?, base_url=?, model=?, timeout_seconds=?, " +
                    "updated_by=?, updated_at=now() WHERE id=?",
                    name, provider, baseUrl, model, timeout, uid, id);
        }
        evict();
        return state();
    }

    @Transactional
    public Map<String, Object> activate(Long id) {
        requireAdmin();
        Integer exists = jdbc.queryForObject("SELECT count(*) FROM crm_ai_config WHERE id = ?", Integer.class, id);
        if (exists == null || exists == 0) {
            throw new BizException(HttpStatus.NOT_FOUND, "模型配置不存在");
        }
        jdbc.update("UPDATE crm_ai_config SET active = FALSE WHERE active = TRUE");
        jdbc.update("UPDATE crm_ai_config SET active = TRUE, updated_at = now() WHERE id = ?", id);
        evict();
        return state();
    }

    @Transactional
    public Map<String, Object> delete(Long id) {
        requireAdmin();
        List<Boolean> actives = jdbc.queryForList("SELECT active FROM crm_ai_config WHERE id = ?", Boolean.class, id);
        if (actives.isEmpty()) {
            throw new BizException(HttpStatus.NOT_FOUND, "模型配置不存在");
        }
        boolean wasActive = Boolean.TRUE.equals(actives.get(0));
        jdbc.update("DELETE FROM crm_ai_config WHERE id = ?", id);
        if (wasActive) {
            jdbc.update("UPDATE crm_ai_config SET active = TRUE WHERE id = (SELECT min(id) FROM crm_ai_config)");
        }
        evict();
        return state();
    }

    public Map<String, Object> test(ProbeRequest req) {
        requireAdmin();
        Snapshot c = candidate(req);
        Map<String, Object> out = new LinkedHashMap<>();
        if (c.baseUrl().isBlank()) {
            throw new BizException("接口地址不能为空");
        }
        if (c.apiKey().isBlank()) {
            out.put("ok", false);
            out.put("message", "API Key 未配置");
            return out;
        }
        long t0 = System.currentTimeMillis();
        try {
            ObjectNode body = json.createObjectNode();
            body.put("model", c.model());
            body.putArray("messages").addObject().put("role", "user").put("content", "ping");
            body.put("max_tokens", 1);

            HttpRequest.Builder rb = HttpRequest.newBuilder()
                    .uri(URI.create(c.baseUrl() + "/chat/completions"))
                    .timeout(Duration.ofSeconds(Math.max(5, Math.min(c.timeoutSeconds(), 30))))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + c.apiKey());
            applyProviderHeaders(rb, c);

            HttpRequest request = rb.POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body), StandardCharsets.UTF_8)).build();
            HttpResponse<String> resp = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            out.put("latencyMs", System.currentTimeMillis() - t0);
            out.put("httpStatus", resp.statusCode());
            if (resp.statusCode() / 100 == 2) {
                out.put("ok", true);
                out.put("message", "连接成功");
            } else {
                out.put("ok", false);
                out.put("message", "HTTP " + resp.statusCode() + " " + brief(resp.body()));
            }
        } catch (Exception e) {
            out.put("ok", false);
            out.put("message", "连接失败：" + e.getClass().getSimpleName() + (e.getMessage() == null ? "" : "：" + e.getMessage()));
        }
        return out;
    }

    public Map<String, Object> listModels(ProbeRequest req) {
        requireAdmin();
        Snapshot c = candidate(req);
        Map<String, Object> out = new LinkedHashMap<>();
        if (c.baseUrl().isBlank()) {
            throw new BizException("接口地址不能为空");
        }
        if (c.apiKey().isBlank()) {
            out.put("ok", false);
            out.put("message", "API Key 未配置");
            return out;
        }
        try {
            HttpRequest.Builder rb = HttpRequest.newBuilder()
                    .uri(URI.create(c.baseUrl() + "/models"))
                    .timeout(Duration.ofSeconds(Math.max(5, Math.min(c.timeoutSeconds(), 20))))
                    .header("Authorization", "Bearer " + c.apiKey());
            applyProviderHeaders(rb, c);

            HttpRequest request = rb.GET().build();
            HttpResponse<String> resp = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() / 100 != 2) {
                out.put("ok", false);
                out.put("message", "HTTP " + resp.statusCode() + " " + brief(resp.body()));
                return out;
            }
            JsonNode node = json.readTree(resp.body());
            JsonNode data = node.path("data");
            if (!data.isArray()) {
                data = node.path("models");
            }
            List<String> ids = new ArrayList<>();
            if (data.isArray()) {
                for (JsonNode m : data) {
                    String id = m.isTextual() ? m.asText() : m.path("id").asText("");
                    if (!id.isBlank()) ids.add(id);
                }
            }
            out.put("ok", true);
            out.put("models", ids);
            out.put("message", ids.isEmpty() ? "接口未返回模型列表" : "获取到 " + ids.size() + " 个模型");
        } catch (Exception e) {
            out.put("ok", false);
            out.put("message", "获取失败：" + e.getClass().getSimpleName() + (e.getMessage() == null ? "" : "：" + e.getMessage()));
        }
        return out;
    }

    public static HttpRequest.Builder applyProviderHeaders(HttpRequest.Builder b, Snapshot c) {
        if (c.baseUrl() != null && c.baseUrl().contains("opencode.ai")) {
            b.header("x-opencode-session", "crm-opencode-go");
        }
        return b;
    }

    private Snapshot candidate(ProbeRequest req) {
        Snapshot cur = current();
        String baseUrl = (req.baseUrl() == null || req.baseUrl().isBlank()) ? cur.baseUrl() : normalize(req.baseUrl());
        String model = (req.model() == null || req.model().isBlank()) ? cur.model() : req.model().trim();
        int timeout = (req.timeoutSeconds() == null || req.timeoutSeconds() <= 0)
                ? cur.timeoutSeconds()
                : clampTimeout(req.timeoutSeconds());
        String key;
        if (req.apiKey() != null && !req.apiKey().isBlank()) {
            key = req.apiKey().trim();
        } else if (req.id() != null) {
            key = keyOf(req.id(), cur.apiKey());
        } else {
            key = cur.apiKey();
        }
        return new Snapshot("test", "test", baseUrl, key, model, timeout, true);
    }

    private String keyOf(Long id, String fallback) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT api_key_cipher FROM crm_ai_config WHERE id = ?", id);
        if (rows.isEmpty()) return fallback;
        String enc = str(rows.get(0).get("api_key_cipher"));
        if (enc.isBlank()) return fallback;
        try {
            return cipher.decrypt(enc);
        } catch (Exception e) {
            return "";
        }
    }

    private void requireAdmin() {
        if (!CurrentUser.get().isAdmin()) {
            throw new BizException(HttpStatus.FORBIDDEN, "仅管理员可配置 AI 模型");
        }
    }

    private static String normalize(String s) {
        return s == null ? "" : s.trim().replaceAll("/+$", "");
    }

    private static String requireBaseUrl(String raw) {
        String b = normalize(raw);
        if (b.isBlank()) throw new BizException("接口地址不能为空");
        if (!b.startsWith("http://") && !b.startsWith("https://")) {
            throw new BizException("接口地址需以 http:// 或 https:// 开头");
        }
        return b;
    }

    private static String requireModel(String raw) {
        String m = raw == null ? "" : raw.trim();
        if (m.isBlank()) throw new BizException("模型名称不能为空");
        return m;
    }

    private static int timeoutOrDefault(Integer v, int fallback) {
        return (v == null || v <= 0) ? fallback : clampTimeout(v);
    }

    private static int clampTimeout(int v) {
        return Math.max(5, Math.min(v, 600));
    }

    private static String deriveName(String provider, String model) {
        return (provider == null || provider.isBlank() ? "模型" : provider.trim()) + " · " + model;
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private static int intVal(Object o, int fallback) {
        if (o instanceof Number n) return n.intValue();
        if (o == null) return fallback;
        try {
            return Integer.parseInt(String.valueOf(o));
        } catch (Exception e) {
            return fallback;
        }
    }

    private static String brief(String s) {
        if (s == null) return "";
        String t = s.replaceAll("\\s+", " ").trim();
        return t.length() <= 240 ? t : t.substring(0, 240);
    }

    public record Snapshot(String name, String provider, String baseUrl, String apiKey, String model, int timeoutSeconds, boolean fromDb) {
    }

    public record SaveRequest(String name, String provider, String baseUrl, String model, Integer timeoutSeconds, String apiKey) {
    }

    public record ProbeRequest(Long id, String baseUrl, String model, Integer timeoutSeconds, String apiKey) {
    }
}
