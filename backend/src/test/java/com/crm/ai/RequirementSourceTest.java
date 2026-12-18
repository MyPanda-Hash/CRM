package com.crm.ai;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 「AI 需求导入」的输入拼装：粘贴的调研记录与资料库正文要能合到一起送模型，
 * 且必须有字数上限、粘贴内容排在资料前面（现场记录优先于二手文档）。
 */
class RequirementSourceTest {

    @Test
    void pastedTextIsLabelledAndKept() {
        String s = RequirementAiService.packSources("11.24 鸿源华辉 报价-定价-ERP下单", List.of());
        assertTrue(s.contains("调研记录"), "粘贴内容要标明来源: " + s);
        assertTrue(s.contains("报价-定价-ERP下单"), s);
    }

    @Test
    void blankInputGivesEmpty() {
        assertEquals("", RequirementAiService.packSources(null, List.of()));
        assertEquals("", RequirementAiService.packSources("   ", List.of()));
        assertEquals("", RequirementAiService.packSources("", List.of()));
    }

    @Test
    void pastedTextComesBeforeDocuments() {
        String s = RequirementAiService.packSources("现场记录：要有 APS 排程",
                List.of("=== 资料：需求书A ===\n二手文档正文"));
        int pasted = s.indexOf("现场记录");
        int doc = s.indexOf("二手文档正文");
        assertTrue(pasted >= 0, s);
        assertTrue(doc > pasted, "资料应排在粘贴内容之后: " + s);
    }

    @Test
    void documentsOnlyStillWorks() {
        String s = RequirementAiService.packSources(null, List.of("=== 资料：需求书A ===\n只有文档"));
        assertTrue(s.contains("只有文档"), s);
        assertFalse(s.contains("调研记录"), "没粘贴内容就不该出现空区块: " + s);
    }

    @Test
    void totalBudgetIsEnforced() {
        String s = RequirementAiService.packSources("x".repeat(30000), List.of());
        assertTrue(s.length() <= 20000, "总量必须截断到 20000 字，实际 " + s.length());
    }
}
