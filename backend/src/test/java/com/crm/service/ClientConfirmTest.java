package com.crm.service;

import com.crm.entity.Client;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 硬删除的防误删闸门：确认串必须精确等于客户名称或编号。 */
class ClientConfirmTest {

    private Client sample() {
        Client c = new Client();
        c.setName("测试客户乙-电子厂");
        c.setCode("CUS-202611-0002");
        return c;
    }

    @Test
    void 名称精确匹配通过() {
        assertTrue(ClientService.confirmMatches(sample(), "测试客户乙-电子厂"));
    }

    @Test
    void 编号也算数() {
        assertTrue(ClientService.confirmMatches(sample(), "CUS-202611-0002"));
    }

    @Test
    void 忽略首尾空格与大小写() {
        assertTrue(ClientService.confirmMatches(sample(), "   CUS-202611-0002  "));
        assertTrue(ClientService.confirmMatches(sample(), "cus-202611-0002"));
    }

    @Test
    void 名称不符一律拒绝() {
        assertFalse(ClientService.confirmMatches(sample(), "测试客户甲-五金厂"));
        assertFalse(ClientService.confirmMatches(sample(), "测试客户乙"));
        assertFalse(ClientService.confirmMatches(sample(), "删除"));
    }

    @Test
    void 空值与null拒绝() {
        assertFalse(ClientService.confirmMatches(sample(), null));
        assertFalse(ClientService.confirmMatches(sample(), ""));
        assertFalse(ClientService.confirmMatches(sample(), "   "));
        assertFalse(ClientService.confirmMatches(null, "任意"));
    }
}
