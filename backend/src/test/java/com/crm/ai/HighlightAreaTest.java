package com.crm.ai;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HighlightAreaTest {

    @Test
    void explicitAreaWins() {
        assertEquals("FRONTEND", HighlightService.normalizeArea("frontend", "java"));
        assertEquals("BACKEND", HighlightService.normalizeArea("BACKEND", "vue"));
        assertEquals("OTHER", HighlightService.normalizeArea("other", null));
    }

    @Test
    void infersFrontendFromWebLanguage() {
        assertEquals("FRONTEND", HighlightService.normalizeArea(null, "vue"));
        assertEquals("FRONTEND", HighlightService.normalizeArea("", "javascript"));
        assertEquals("FRONTEND", HighlightService.normalizeArea(null, "TS"));
        assertEquals("FRONTEND", HighlightService.normalizeArea(null, "css"));
        assertEquals("FRONTEND", HighlightService.normalizeArea(null, "html"));
    }

    @Test
    void infersBackendFromServerLanguage() {
        assertEquals("BACKEND", HighlightService.normalizeArea(null, "java"));
        assertEquals("BACKEND", HighlightService.normalizeArea(null, "py"));
        assertEquals("BACKEND", HighlightService.normalizeArea(null, "go"));
    }

    @Test
    void unknownOrMissingFallsBack() {
        assertEquals("OTHER", HighlightService.normalizeArea(null, "sql"));
        assertEquals("OTHER", HighlightService.normalizeArea(null, "yaml"));
        assertEquals("BACKEND", HighlightService.normalizeArea(null, null));
        assertEquals("BACKEND", HighlightService.normalizeArea("  ", ""));
    }

    @Test
    void invalidExplicitAreaFallsBackToInference() {
        assertEquals("FRONTEND", HighlightService.normalizeArea("随便写", "vue"));
        assertEquals("BACKEND", HighlightService.normalizeArea("随便写", "java"));
    }
}
