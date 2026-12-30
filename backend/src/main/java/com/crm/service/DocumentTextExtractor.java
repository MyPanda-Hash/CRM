package com.crm.service;

import org.springframework.web.util.HtmlUtils;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 资料库文档正文提取器：支持常见纯文本及 HTML（含微信聊天记录 HTML 导出），自动识别 UTF-8 / UTF-16 / GB18030。
 */
final class DocumentTextExtractor {

    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final Set<String> SUPPORTED = Set.of(
            "txt", "md", "markdown", "csv", "json", "log", "xml", "yaml", "yml",
            "sql", "java", "js", "vue", "py", "html", "htm"
    );
    private static final Pattern HTML_COMMENT = Pattern.compile("(?is)<!--.*?-->");
    private static final Pattern HTML_SCRIPT_STYLE = Pattern.compile("(?is)<(script|style|noscript)\\b[^>]*>.*?</\\1\\s*>");
    private static final Pattern HTML_BREAK = Pattern.compile("(?i)<(?:br|/p|/div|/li|/tr|/h[1-6])\\b[^>]*>");
    private static final Pattern HTML_TAG = Pattern.compile("(?is)<[^>]+>");
    private static final Pattern SPACES = Pattern.compile("[ \\t\\x0B\\f]+");

    private DocumentTextExtractor() {
    }

    static boolean supports(String ext) {
        return ext != null && SUPPORTED.contains(ext.toLowerCase(Locale.ROOT));
    }

    static String extract(Path file, String ext) throws IOException {
        if (!supports(ext)) return null;
        byte[] bytes;
        try (InputStream in = Files.newInputStream(file)) {
            bytes = in.readNBytes(MAX_BYTES);
        }
        String text = decode(bytes);
        String e = ext.toLowerCase(Locale.ROOT);
        if ("html".equals(e) || "htm".equals(e)) {
            text = htmlToText(text);
        }
        return text.length() > MAX_BYTES ? text.substring(0, MAX_BYTES) : text;
    }

    static String decode(byte[] bytes) {
        if (bytes == null || bytes.length == 0) return "";
        if (bytes.length >= 3 && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB && (bytes[2] & 0xFF) == 0xBF) {
            return new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8);
        }
        if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xFE) {
            return new String(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16LE);
        }
        if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0xFE && (bytes[1] & 0xFF) == 0xFF) {
            return new String(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16BE);
        }
        String utf8 = strictDecode(bytes, StandardCharsets.UTF_8);
        if (utf8 != null) return utf8;
        String gb = strictDecode(bytes, Charset.forName("GB18030"));
        return gb != null ? gb : new String(bytes, StandardCharsets.UTF_8);
    }

    private static String strictDecode(byte[] bytes, Charset cs) {
        try {
            return cs.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }

    static String htmlToText(String html) {
        if (html == null || html.isBlank()) return "";
        String s = html.replace("\r\n", "\n").replace('\r', '\n');
        s = HTML_COMMENT.matcher(s).replaceAll(" ");
        s = HTML_SCRIPT_STYLE.matcher(s).replaceAll(" ");
        s = HTML_BREAK.matcher(s).replaceAll("\n");
        s = HTML_TAG.matcher(s).replaceAll("");
        s = HtmlUtils.htmlUnescape(s);

        List<String> lines = new ArrayList<>();
        for (String raw : s.split("\n", -1)) {
            String line = SPACES.matcher(raw.replace('\u00A0', ' ')).replaceAll(" ").strip();
            if (line.isEmpty()) {
                if (lines.isEmpty() || lines.get(lines.size() - 1).isEmpty()) continue;
                lines.add("");
            } else {
                lines.add(line);
            }
        }
        return String.join("\n", lines).strip();
    }
}
