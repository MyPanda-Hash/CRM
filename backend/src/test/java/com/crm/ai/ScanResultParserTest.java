package com.crm.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ScanResultParserTest {

    private final ObjectMapper json = new ObjectMapper();

    private JsonNode node(String s) throws Exception {
        return json.readTree(s);
    }

    @Test
    void parsesObjectWithSummaryAndVerdict() throws Exception {
        String raw = """
                {"summary":"这批代码属于 OCR 网关适配层，负责把云厂商响应转成内部模型",
                 "candidates":[{"title":"响应结构健壮解析","path":"a/AliyunOcrGateway.java","startLine":42,
                 "language":"java","role":"封装 OCR 调用并解析多层响应","impact":"OCR 全部识别路径",
                 "pattern":"防御式校验","reason":"逐层判空避免 NPE","verdict":"建议入库",
                 "verdictReason":"有可复用的解析套路","tags":["ocr","防御式"],"snippet":"if (x == null) return;"}]}
                """;
        ScanResultParser.Result r = ScanResultParser.parse(node(raw));
        assertEquals(1, r.candidates().size());
        assertTrue(r.summary().contains("OCR 网关"));
        ScanResultParser.Candidate c = r.candidates().get(0);
        assertEquals("响应结构健壮解析", c.title());
        assertEquals("RECOMMEND", c.verdict());
        assertEquals(42, c.startLine());
        assertEquals("封装 OCR 调用并解析多层响应", c.role());
        assertEquals("OCR 全部识别路径", c.impact());
        assertEquals(2, c.tags().size());
    }

    @Test
    void acceptsLegacyArrayOutput() throws Exception {
        ScanResultParser.Result r = ScanResultParser.parse(node(
                "[{\"title\":\"a\",\"reason\":\"r\",\"verdict\":\"SKIP\"}]"));
        assertEquals(1, r.candidates().size());
        assertEquals("SKIP", r.candidates().get(0).verdict());
        assertNotNull(r.summary());
    }

    @Test
    void normalizesVerdictWords() {
        assertEquals("RECOMMEND", ScanResultParser.normalizeVerdict("建议入库"));
        assertEquals("RECOMMEND", ScanResultParser.normalizeVerdict("recommend"));
        assertEquals("SKIP", ScanResultParser.normalizeVerdict("不建议"));
        assertEquals("SKIP", ScanResultParser.normalizeVerdict("skip"));
        assertEquals("MAYBE", ScanResultParser.normalizeVerdict(""));
        assertEquals("MAYBE", ScanResultParser.normalizeVerdict(null));
        assertEquals("MAYBE", ScanResultParser.normalizeVerdict("随便"));
    }

    @Test
    void dropsCandidatesWithoutTitleAndCapsCount() throws Exception {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < 15; i++) {
            if (i > 0) sb.append(',');
            sb.append("{\"title\":\"t").append(i).append("\",\"verdict\":\"MAYBE\"}");
        }
        sb.append(",{\"reason\":\"no title\"}]");
        ScanResultParser.Result r = ScanResultParser.parse(node(sb.toString()));
        assertEquals(ScanResultParser.MAX_CANDIDATES, r.candidates().size());
    }

    @Test
    void handlesNullAndGarbage() {
        ScanResultParser.Result r = ScanResultParser.parse(null);
        assertNotNull(r);
        assertTrue(r.candidates().isEmpty());
        assertNotNull(r.summary());
    }
}
