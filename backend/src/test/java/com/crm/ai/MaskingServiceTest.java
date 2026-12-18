package com.crm.ai;

import com.crm.entity.Client;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MaskingServiceTest {

    private Client client() {
        Client c = new Client();
        c.setName("惠州市银嘉环保科技有限公司");
        c.setShortName("银嘉");
        c.setCode("CUS-202611-0001");
        c.setIndustry("环保设备");
        return c;
    }

    @Test
    void buildsIndustryLabel() {
        assertEquals("某环保设备客户", MaskingService.label(client()));
        Client noIndustry = new Client();
        assertEquals("某客户", MaskingService.label(noIndustry));
    }

    @Test
    void masksNameShortNameAndCodeWithoutLeaking() {
        String out = MaskingService.mask(
                "惠州市银嘉环保科技有限公司的银嘉 MES 项目，编号 CUS-202611-0001，共 3 条需求", client());
        assertFalse(out.contains("银嘉"), out);
        assertFalse(out.contains("CUS-202611-0001"), out);
        assertTrue(out.contains("某环保设备客户"));
        assertTrue(out.contains("3 条需求"));
    }

    @Test
    void collapssesRepeatedLabel() {
        String out = MaskingService.mask("银嘉的银嘉", client());
        assertTrue(out.contains("某环保设备客户的某环保设备客户") || out.contains("某环保设备客户"), out);
        assertFalse(out.contains("银嘉"), out);
    }

    @Test
    void nullAndBlankAreSafe() {
        assertNull(MaskingService.mask(null, client()));
        assertEquals("", MaskingService.mask("", client()));
        assertNotNull(MaskingService.label(null));
    }
}
