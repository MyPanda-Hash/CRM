package com.crm.ai;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RequirementDedupeTest {

    private RequirementDedupe.Candidate cand(String title) {
        return new RequirementDedupe.Candidate(title, "detail", "MEDIUM", "NEW", null);
    }

    @Test
    void dropsExactAndContainingDuplicates() {
        List<RequirementDedupe.Candidate> out = RequirementDedupe.filter(
                List.of("生产计划与排产", "库存管理"),
                List.of(cand("生产计划与排产"), cand("生产计划与排产模块"), cand("设备点检保养")));
        assertEquals(1, out.size());
        assertEquals("设备点检保养", out.get(0).title());
    }

    @Test
    void keepsFirstOfDuplicatedCandidates() {
        List<RequirementDedupe.Candidate> out = RequirementDedupe.filter(
                List.of(), List.of(cand("报表导出"), cand("报表导出")));
        assertEquals(1, out.size());
    }

    @Test
    void handlesNullAndBlankInputs() {
        assertTrue(RequirementDedupe.filter(null, null).isEmpty());
        assertTrue(RequirementDedupe.filter(List.of(), List.of(cand("   "))).isEmpty());
    }

    @Test
    void shortTitlesAreNotTreatedAsDuplicates() {
        List<RequirementDedupe.Candidate> out = RequirementDedupe.filter(
                List.of("库存"), List.of(cand("库存台账与批次追溯")));
        assertEquals(1, out.size());
    }
}
