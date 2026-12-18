package com.crm.ai;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;

/**
 * 解析扫描任务的模型输出：先给「这批代码在系统里做什么」的总体判断，再给候选条目与入库建议。
 * 兼容旧格式（纯数组），空输出也能拿到可展示的 summary。
 */
public final class ScanResultParser {

    /** 单次最多保留多少条候选。 */
    public static final int MAX_CANDIDATES = 10;

    private ScanResultParser() {
    }

    public record Candidate(
            String title, String path, int startLine, String language,
            String role, String impact, String pattern, String reason,
            String verdict, String verdictReason, List<String> tags, String snippet) {
    }

    public record Result(String summary, List<Candidate> candidates) {
    }

    /** 入库建议归一化：RECOMMEND / MAYBE / SKIP。中文与英文都认，认不出就 MAYBE。 */
    public static String normalizeVerdict(String raw) {
        if (raw == null) return "MAYBE";
        String v = raw.trim().toLowerCase();
        if (v.isEmpty()) return "MAYBE";
        if (v.contains("不建议") || v.contains("不入库") || v.contains("不必")
                || v.contains("skip") || v.contains("reject")) {
            return "SKIP";
        }
        if (v.contains("建议入库") || v.contains("推荐") || v.contains("值得")
                || v.contains("recommend") || v.equals("建议") || v.equals("入库")) {
            return "RECOMMEND";
        }
        return "MAYBE";
    }

    public static Result parse(JsonNode node) {
        if (node == null || node.isNull()) return new Result("", List.of());

        String summary = "";
        JsonNode arr = null;
        if (node.isObject()) {
            summary = text(node, "summary");
            JsonNode c = node.get("candidates");
            if (c != null && c.isArray()) arr = c;
        } else if (node.isArray()) {
            arr = node;
        }

        List<Candidate> out = new ArrayList<>();
        if (arr != null) {
            for (JsonNode item : arr) {
                if (out.size() >= MAX_CANDIDATES) break;
                String title = text(item, "title");
                if (title.isEmpty()) continue;
                out.add(new Candidate(
                        cut(title, 300),
                        cut(text(item, "path"), 1000),
                        item.path("startLine").asInt(0),
                        cut(text(item, "language").toLowerCase(), 40),
                        cut(text(item, "role"), 1000),
                        cut(text(item, "impact"), 1000),
                        cut(text(item, "pattern"), 80),
                        cut(text(item, "reason"), 2000),
                        normalizeVerdict(text(item, "verdict")),
                        cut(text(item, "verdictReason"), 1000),
                        tags(item),
                        cut(text(item, "snippet"), 20000)));
            }
        }
        return new Result(summary, out);
    }

    private static List<String> tags(JsonNode item) {
        JsonNode t = item.path("tags");
        List<String> out = new ArrayList<>();
        if (t.isArray()) {
            for (JsonNode tag : t) {
                String s = tag.asText("").trim();
                if (!s.isEmpty() && out.size() < 10) out.add(cut(s, 40));
            }
        } else if (t.isTextual()) {
            for (String s : t.asText().split("[,，]")) {
                String v = s.trim();
                if (!v.isEmpty() && out.size() < 10) out.add(cut(v, 40));
            }
        }
        return out;
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? "" : v.asText("").trim();
    }

    private static String cut(String s, int max) {
        if (s == null) return "";
        String t = s.strip();
        return t.length() <= max ? t : t.substring(0, max);
    }
}
