package com.crm.ai;

import org.w3c.dom.Document;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 零第三方依赖的正文提取器：支持常见纯文本（自动兼容 UTF-8 / GB18030）与 .docx 文档。
 */
public final class TextFileExtractor {

    private static final int MAX_OUTPUT_CHARS = 120_000;
    private static final int MAX_XML_BYTES = 10 * 1024 * 1024;
    private static final Set<String> PLAIN_EXTS = Set.of(
            "txt", "md", "markdown", "csv", "json", "log", "xml", "yaml", "yml", "html", "htm"
    );

    private TextFileExtractor() {
    }

    public static String extensionOf(String filename) {
        if (filename == null) return "";
        int dot = filename.lastIndexOf('.');
        if (dot < 0 || dot == filename.length() - 1) return "";
        return filename.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    /**
     * 提取文档正文；不支持的二进制格式（如扫描件 PDF、图片）返回 null。
     */
    public static String extract(byte[] bytes, String filename) {
        if (bytes == null || bytes.length == 0) return "";
        String ext = extensionOf(filename);
        if (PLAIN_EXTS.contains(ext)) {
            return truncate(decodeText(bytes));
        }
        if ("docx".equals(ext)) {
            return truncate(extractDocx(bytes));
        }
        return null;
    }

    /** 优先严格 UTF-8 解码，遇到 Windows/WPS 常见的 GBK/GB18030 文本自动回退。 */
    static String decodeText(byte[] bytes) {
        int len = Math.min(bytes.length, 2 * 1024 * 1024);
        int offset = 0;
        // 去掉 UTF-8 BOM
        if (len >= 3 && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB && (bytes[2] & 0xFF) == 0xBF) {
            offset = 3;
            len -= 3;
        }
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes, offset, len))
                    .toString();
        } catch (CharacterCodingException e) {
            try {
                return Charset.forName("GB18030").decode(ByteBuffer.wrap(bytes, offset, len)).toString();
            } catch (Exception ignored) {
                return new String(bytes, offset, len, StandardCharsets.UTF_8);
            }
        }
    }

    /** 纯 JDK 解析 .docx 中的 word/document.xml，禁用 XXE 并限制解压体积防 zip bomb。 */
    static String extractDocx(byte[] bytes) {
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String name = entry.getName();
                if ("word/document.xml".equals(name)) {
                    byte[] xmlBytes = readBounded(zis, MAX_XML_BYTES);
                    return parseWordXml(xmlBytes);
                }
            }
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    private static byte[] readBounded(ZipInputStream zis, int maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int total = 0;
        int n;
        while ((n = zis.read(buf)) > 0) {
            total += n;
            if (total > maxBytes) {
                throw new IOException("docx XML 体积超过限制");
            }
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private static String parseWordXml(byte[] xmlBytes) throws Exception {
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        dbf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        dbf.setFeature("http://xml.org/sax/features/external-general-entities", false);
        dbf.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        dbf.setNamespaceAware(true);
        dbf.setExpandEntityReferences(false);
        DocumentBuilder builder = dbf.newDocumentBuilder();
        Document doc = builder.parse(new ByteArrayInputStream(xmlBytes));
        StringBuilder sb = new StringBuilder();
        walk(doc.getDocumentElement(), sb);
        return sb.toString().replaceAll("\n{3,}", "\n\n").trim();
    }

    private static void walk(Node node, StringBuilder sb) {
        if (node == null) return;
        String local = node.getLocalName();
        if (local == null) local = node.getNodeName();
        if ("t".equals(local)) {
            sb.append(node.getTextContent());
            return;
        }
        if ("tab".equals(local)) {
            sb.append('\t');
            return;
        }
        if ("br".equals(local) || "cr".equals(local)) {
            sb.append('\n');
            return;
        }
        NodeList children = node.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            walk(children.item(i), sb);
        }
        if ("p".equals(local) || "tr".equals(local)) {
            if (sb.length() > 0 && sb.charAt(sb.length() - 1) != '\n') {
                sb.append('\n');
            }
        } else if ("tc".equals(local)) {
            if (sb.length() > 0 && sb.charAt(sb.length() - 1) != '\t' && sb.charAt(sb.length() - 1) != '\n') {
                sb.append("  ");
            }
        }
    }

    private static String truncate(String text) {
        if (text == null) return null;
        String clean = text.replace("\r\n", "\n").replace("\r", "\n").trim();
        return clean.length() <= MAX_OUTPUT_CHARS ? clean : clean.substring(0, MAX_OUTPUT_CHARS);
    }
}
