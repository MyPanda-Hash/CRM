package com.crm.ai;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AiJsonTest {

    @Test
    void extractsArrayFromFencedAnswer() {
        String raw = "分析如下：\n```json\n[{\"title\":\"a\"}]\n```\n以上。";
        assertEquals("[{\"title\":\"a\"}]", AiJson.extract(raw));
    }

    @Test
    void extractsObjectWithNestedBraces() {
        assertEquals("{\"a\":{\"b\":1}}", AiJson.extract("前言 {\"a\":{\"b\":1}} 结尾"));
    }

    @Test
    void parseToleratesProseAroundJson() {
        JsonNode n = AiJson.parse("```json\n{\"summary\":\"x\"}\n```");
        assertNotNull(n);
        assertEquals("x", n.path("summary").asText());
    }

    @Test
    void extractReturnsNullWhenNoJson() {
        assertNull(AiJson.extract("没有 JSON"));
        assertNull(AiJson.extract(null));
        assertNull(AiJson.extract(""));
    }

    @Test
    void parseReturnsNullForBrokenJsonInsteadOfThrowing() {
        assertNull(AiJson.parse("{\"a\":"));
    }
}
