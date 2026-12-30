package com.crm.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

class ProposalPricingTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void calculatesSoftwareHardwareServiceSubtotalsOverrideTaxAndDays() throws Exception {
        String raw = """
                [
                  {
                    "costType": "SOFTWARE",
                    "category": "报价管理",
                    "problemPoint": "手工核价慢",
                    "itemName": "智能报价引擎",
                    "quantity": 10,
                    "unit": "人日",
                    "unitPrice": 1500,
                    "discountRate": 90,
                    "manualOverride": false
                  },
                  {
                    "costType": "HARDWARE",
                    "category": "车间终端",
                    "problemPoint": "现场无法扫码报工",
                    "itemName": "工业 PDA 扫码终端",
                    "quantity": 5,
                    "unit": "台",
                    "unitPrice": 2000,
                    "discountRate": 100,
                    "manualOverride": true,
                    "adjustedAmount": 8500
                  },
                  {
                    "costType": "SERVICE",
                    "category": "实施服务",
                    "problemPoint": "现场上线保障",
                    "itemName": "部署联调与培训",
                    "quantity": 1,
                    "unit": "项",
                    "unitPrice": 3000,
                    "discountRate": 100,
                    "manualOverride": false
                  }
                ]
                """;
        JsonNode items = JSON.readTree(raw);
        ProposalPricing.Totals totals = ProposalPricing.recalculate(
                items, new BigDecimal("1000"), new BigDecimal("6"));

        assertEquals(new BigDecimal("13500.00"), totals.softwareSubtotal());
        assertEquals(new BigDecimal("8500.00"), totals.hardwareSubtotal());
        assertEquals(new BigDecimal("3000.00"), totals.serviceSubtotal());
        assertEquals(new BigDecimal("25000.00"), totals.subtotalAmount());
        assertEquals(new BigDecimal("1000.00"), totals.discountAmount());
        assertEquals(new BigDecimal("24000.00"), totals.taxableAmount());
        assertEquals(new BigDecimal("1440.00"), totals.taxAmount());
        assertEquals(new BigDecimal("25440.00"), totals.totalAmount());
        // only "人日" row counted: 10.0
        assertEquals(new BigDecimal("10.0"), totals.totalDays());

        JsonNode second = totals.normalizedItems().get(1);
        assertEquals("HARDWARE", second.get("costType").asText());
        assertEquals(new BigDecimal("10000.00"), second.get("listAmount").decimalValue());
        assertEquals(new BigDecimal("8500.00"), second.get("finalAmount").decimalValue());
        assertTrue(second.get("manualOverride").asBoolean());
    }

    @Test
    void clampsExcessiveOrderDiscountToSubtotal() throws Exception {
        JsonNode items = JSON.readTree("""
                [{"itemName":"基础配置","quantity":2,"unit":"人日","unitPrice":1000}]
                """);
        ProposalPricing.Totals totals = ProposalPricing.recalculate(
                items, new BigDecimal("99999"), new BigDecimal("6"));
        assertEquals(new BigDecimal("2000.00"), totals.softwareSubtotal());
        assertEquals(new BigDecimal("2000.00"), totals.discountAmount());
        assertEquals(new BigDecimal("0.00"), totals.totalAmount());
    }
}
