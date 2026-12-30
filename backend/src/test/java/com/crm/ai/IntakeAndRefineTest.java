package com.crm.ai;

import com.crm.entity.IntakeRecord;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class IntakeAndRefineTest {

    @Test
    void packsRawVoiceAndExtraNotesWithinBudget() {
        IntakeRecord r = new IntakeRecord();
        r.setRawText("客户反映目前发货经常漏单");
        r.setVoiceText("老板刚语音补充说希望扫码出库并同步给财务");
        r.setExtraNotes("预算大概 15 万以内，要求 2 个月内上线");

        String packed = IntakeService.packInput(r);
        assertTrue(packed.contains("原始交流信息"), packed);
        assertTrue(packed.contains("语音补充内容"), packed);
        assertTrue(packed.contains("销售文字补充"), packed);
        assertTrue(packed.indexOf("原始交流信息") < packed.indexOf("语音补充内容"));

        r.setRawText("a".repeat(30000));
        assertTrue(IntakeService.packInput(r).length() <= 24000);
    }

    @Test
    void appendsAndFormatsQaHistoryAcrossRounds() {
        RequirementRefineService svc = new RequirementRefineService(null, null, null, null, null);
        String round1 = svc.appendQaHistory(
                null,
                List.of(new RequirementRefineService.QaPair("边界", "是否需要对接金蝶 ERP？", "需要同步出库单")),
                "优先支持扫码枪",
                "明确了 ERP 同步与扫码方式");
        String round2 = svc.appendQaHistory(
                round1,
                List.of(new RequirementRefineService.QaPair("并发", "仓库同时几个人扫码？", "约 20 人")),
                "",
                "明确了终端并发规模");

        String formatted = svc.formatQaHistory(round2);
        assertTrue(formatted.contains("第1轮深化"), formatted);
        assertTrue(formatted.contains("第2轮深化"), formatted);
        assertTrue(formatted.contains("同步出库单"), formatted);
        assertTrue(formatted.contains("约 20 人"), formatted);
    }
}
