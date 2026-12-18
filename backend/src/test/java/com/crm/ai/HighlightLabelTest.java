package com.crm.ai;

import com.crm.entity.Client;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HighlightLabelTest {

    private Client client() {
        Client c = new Client();
        c.setName("惠州市银嘉环保科技有限公司");
        c.setShortName("银嘉");
        c.setCode("CUS-202611-0001");
        c.setIndustry("金属加工");
        return c;
    }

    @Test
    void overrideUsedWhenNoSourceClient() {
        assertEquals("本团队内部实现", HighlightService.resolveLabel(null, " 本团队内部实现 "));
    }

    @Test
    void clientLabelWinsWhenSourceClientPresent() {
        // 有来源客户时忽略覆盖值，避免有人用覆盖绕过脱敏
        assertEquals("某金属加工客户", HighlightService.resolveLabel(client(), "随便写"));
    }

    @Test
    void defaultsWhenNeither() {
        assertEquals("某客户", HighlightService.resolveLabel(null, null));
        assertEquals("某客户", HighlightService.resolveLabel(null, "   "));
    }

    @Test
    void overrideIsTruncated() {
        String longLabel = "甲".repeat(80);
        String out = HighlightService.resolveLabel(null, longLabel);
        assertNotNull(out);
        assertTrue(out.length() <= 40, "长度应被截断，实际 " + out.length());
    }
}
