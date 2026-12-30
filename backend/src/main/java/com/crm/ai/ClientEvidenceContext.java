package com.crm.ai;

import com.crm.entity.ClientNote;
import com.crm.entity.Document;

import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * 将客户资料库文档（含微信聊天记录）与客户备忘录按预算裁剪为统一 AI 上下文片段。
 */
public final class ClientEvidenceContext {

    public static final int DOCUMENTS_BUDGET = 14000;
    public static final int NOTES_BUDGET = 6000;

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final int WECHAT_PER_DOC = 5000;
    private static final int OTHER_PER_DOC = 2000;
    private static final int NOTE_PER_ITEM = 1500;

    private ClientEvidenceContext() {
    }

    public static String documentsBlock(List<Document> docs, int budget) {
        if (docs == null || docs.isEmpty()) return "";
        String header = "【资料 " + docs.size() + " 份（含微信聊天记录）】";
        StringBuilder sb = new StringBuilder("\n").append(header).append("\n");
        int remaining = budget - sb.length();
        int omitted = 0;

        for (Document d : docs) {
            String title = clip(oneLine(d.getTitle()), 80);
            String label = "- 《" + (title.isEmpty() ? "未命名资料" : title) + "》[" + categoryLabel(d.getCategory()) + "]\n";
            if (remaining < label.length() + 60) {
                omitted++;
                continue;
            }
            String body = d.getContentText();
            if (body == null || body.isBlank()) {
                String line = "  正文暂不可读，仅登记了文件信息\n";
                if (remaining >= line.length() + label.length()) {
                    sb.append(label).append(line);
                    remaining -= label.length() + line.length();
                } else {
                    omitted++;
                }
                continue;
            }
            int perDoc = "WECHAT".equalsIgnoreCase(d.getCategory()) ? WECHAT_PER_DOC : OTHER_PER_DOC;
            int allowed = Math.min(perDoc, remaining - label.length() - 12);
            if (allowed < 40) {
                omitted++;
                continue;
            }
            String excerpt = clip(body.strip(), allowed)
                    .replace("\r\n", "\n")
                    .replace('\r', '\n')
                    .replace("\n", "\n  ");
            sb.append(label).append("  ").append(excerpt).append("\n");
            remaining -= label.length() + excerpt.length() + 4;
        }
        if (omitted > 0) {
            sb.append("（另有 ").append(omitted).append(" 份资料未纳入，受长度上限限制）\n");
        }
        return sb.toString();
    }

    public static String notesBlock(List<ClientNote> notes, int budget) {
        if (notes == null || notes.isEmpty()) return "";
        String header = "【客户备忘录 " + notes.size() + " 条】";
        StringBuilder sb = new StringBuilder("\n").append(header).append("\n");
        int remaining = budget - sb.length();
        int omitted = 0;

        for (ClientNote n : notes) {
            String title = clip(oneLine(n.getTitle()), 80);
            String when = n.getUpdatedAt() == null ? "" : n.getUpdatedAt().format(DATE);
            String label = "- " + (Boolean.TRUE.equals(n.getPinned()) ? "[置顶] " : "")
                    + "《" + (title.isEmpty() ? "未命名备忘录" : title) + "》"
                    + (when.isEmpty() ? "" : "（" + when + "）") + "\n";
            if (remaining < label.length() + 35) {
                omitted++;
                continue;
            }
            sb.append(label);
            remaining -= label.length();
            String body = n.getContent();
            if (body == null || body.isBlank()) continue;
            int allowed = Math.min(NOTE_PER_ITEM, remaining - 10);
            if (allowed < 30) continue;
            String excerpt = clip(body.strip(), allowed)
                    .replace("\r\n", "\n")
                    .replace('\r', '\n')
                    .replace("\n", "\n  ");
            sb.append("  ").append(excerpt).append("\n");
            remaining -= excerpt.length() + 4;
        }
        if (omitted > 0) {
            sb.append("（另有 ").append(omitted).append(" 条备忘录未纳入，受长度上限限制）\n");
        }
        return sb.toString();
    }

    public static String categoryLabel(String category) {
        if (category == null) return "其他";
        return switch (category.toUpperCase(Locale.ROOT)) {
            case "CONTRACT" -> "合同";
            case "REQUIREMENT" -> "需求书";
            case "DESIGN" -> "方案设计";
            case "ACCEPTANCE" -> "验收单";
            case "WECHAT" -> "微信聊天";
            default -> "其他";
        };
    }

    private static String oneLine(String raw) {
        if (raw == null) return "";
        return raw.replaceAll("\\s+", " ").strip();
    }

    private static String clip(String text, int max) {
        if (text == null) return "";
        String t = text.strip();
        if (max <= 0) return "";
        if (t.length() <= max) return t;
        if (max == 1) return "…";
        return t.substring(0, max - 1).stripTrailing() + "…";
    }
}
