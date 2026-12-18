package com.crm.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 解析 AI 返回的 JSON：容忍 markdown 代码块与前后废话。
 * 模型经常回「好的，结果如下：```json [...] ``` 以上」，直接 readTree 会失败。
 */
public final class AiJson {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private AiJson() {
    }

    /** 取出第一段完整 JSON（{...} 或 [...]），没有则返回 null。 */
    public static String extract(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty()) return null;
        int brace = s.indexOf('{');
        int bracket = s.indexOf('[');
        if (brace < 0 && bracket < 0) return null;

        int start;
        char close;
        if (brace < 0) {
            start = bracket;
            close = ']';
        } else if (bracket < 0) {
            start = brace;
            close = '}';
        } else if (brace < bracket) {
            start = brace;
            close = '}';
        } else {
            start = bracket;
            close = ']';
        }
        int end = s.lastIndexOf(close);
        if (end <= start) return null;
        return s.substring(start, end + 1);
    }

    /** 解析失败返回 null，由调用方给出业务提示（不把 Jackson 异常抛给前端）。 */
    public static JsonNode parse(String raw) {
        String json = extract(raw);
        if (json == null) return null;
        try {
            return MAPPER.readTree(json);
        } catch (Exception e) {
            return null;
        }
    }
}
