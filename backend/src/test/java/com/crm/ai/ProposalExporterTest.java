package com.crm.ai;

import com.crm.entity.Client;
import com.crm.entity.Proposal;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

import static org.junit.jupiter.api.Assertions.*;

class ProposalExporterTest {

    @Test
    void separatesClientKeepSecretVersionFromInternalSpecAndEscapesHtml() {
        Client client = new Client();
        client.setName("鸿源制造 <script>alert(1)</script>");

        Proposal p = sampleProposal();

        // 1) 客户交流版：必须包含六大模块与软硬件小计，不泄露内部库表与算法细节，也不含敏感策略字眼
        String clientMd = ProposalExporter.toMarkdown(p, client, "client");
        assertTrue(clientMd.contains("客户交流版"), clientMd);
        assertTrue(clientMd.contains("一、客户背景与行业背景"), clientMd);
        assertTrue(clientMd.contains("二、业务经营管理模型"), clientMd);
        assertTrue(clientMd.contains("三、详细需求梳理和痛点"), clientMd);
        assertTrue(clientMd.contains("四、建设规划"), clientMd);
        assertTrue(clientMd.contains("五、详细方案说明"), clientMd);
        assertTrue(clientMd.contains("六、报价与实施时间安排"), clientMd);
        assertTrue(clientMd.contains("硬件设备集成"), clientMd);
        assertFalse(clientMd.contains("t_secret_cost_formula"), "客户交流版不能包含内部数据表与算法细节");
        assertFalse(clientMd.contains("留一手"), "客户交流版不得出现敏感字眼");

        // 2) 内部交流版：包含完整内部数据模型/算法，也不含敏感字眼
        String internalMd = ProposalExporter.toMarkdown(p, client, "internal");
        assertTrue(internalMd.contains("内部交流版"), internalMd);
        assertTrue(internalMd.contains("t_secret_cost_formula"), internalMd);
        assertFalse(internalMd.contains("留一手"), "内部交流版不得出现敏感字眼");
        assertFalse(internalMd.contains("不留手"), "内部交流版不得出现敏感字眼");

        // 3) Word HTML 转义验证
        String clientDoc = ProposalExporter.toWordHtml(p, client, "client");
        assertTrue(clientDoc.contains("urn:schemas-microsoft-com:office:word"));
        assertTrue(clientDoc.contains("客户交流版"));
        assertFalse(clientDoc.contains("<script>"));
        assertTrue(clientDoc.contains("&lt;script&gt;"));
        assertFalse(clientDoc.contains("t_secret_cost_formula"));
        assertFalse(clientDoc.contains("留一手"));

        String internalDoc = ProposalExporter.toWordHtml(p, client, "internal");
        assertTrue(internalDoc.contains("内部交流版"));
        assertTrue(internalDoc.contains("t_secret_cost_formula"));
        assertFalse(internalDoc.contains("不留手"));
    }

    static Proposal sampleProposal() {
        Proposal p = new Proposal();
        p.setVersion(2);
        p.setTitle("MES 一期实施方案");
        p.setStatus("QUOTED");
        p.setBackground("解决现场排程与手工报工问题");
        p.setCurrency("CNY");
        p.setSoftwareSubtotal(new BigDecimal("18000.00"));
        p.setHardwareSubtotal(new BigDecimal("4000.00"));
        p.setServiceSubtotal(new BigDecimal("3000.00"));
        p.setSubtotalAmount(new BigDecimal("25000.00"));
        p.setDiscountAmount(new BigDecimal("1000.00"));
        p.setTaxRate(new BigDecimal("6.00"));
        p.setTotalAmount(new BigDecimal("25440.00"));
        p.setTotalDays(new BigDecimal("12.0"));
        p.setPaymentTerms("30/40/30");
        p.setUpdatedAt(OffsetDateTime.now());
        p.setSectionsJson("""
                {
                  "ch1_background": {"industryBackground": "离散制造降本增效趋势", "clientBackground": "年产值 2 亿扩产期"},
                  "ch2_business_model": {"currentModel": "手工排单", "futureStrategy": "打造透明工厂", "targetAlignment": "支撑 3 年产值翻倍", "valueUnderstanding": "减少呆滞与漏单"},
                  "ch3_requirements": {"summary": "共梳理 8 项开放需求", "keyPainPoints": [{"title": "插单混乱", "problem": "口头通知", "businessImpact": "交期延误", "severity": "HIGH"}], "requirementGroups": []},
                  "ch4_roadmap": {"overallStrategy": "分两期推进", "phases": [{"phase": "一期", "name": "主链路打通", "scope": "排程+扫码", "budgetEstimate": "2.5万", "durationHint": "4周", "businessOutcome": "交期准时率提升", "kpiMetrics": "准交率>95%"}]},
                  "ch5_solution_client": {"overview": "软硬协同轻量化架构", "softwareModules": [{"moduleName": "APS 排程", "solvedPainPoint": "插单混乱", "capabilities": "可视化排单", "boundary": "不含外部MES改造"}], "hardwarePlan": [{"deviceType": "工业PDA", "purpose": "扫码报工", "specHint": "安卓工业级", "integrationMode": "无线对接"}]},
                  "ch5_solution_internal": {"technicalArchitecture": "SpringBoot+PG", "dataModelDesign": "核心表 t_secret_cost_formula 与 t_aps_slot", "coreAlgorithmsAndRules": "约束启发式排程"}
                }
                """);
        p.setPricingItemsJson("""
                [
                  {"costType":"SOFTWARE","category":"生产排程","problemPoint":"插单混乱","itemName":"APS 排程模块","deliverables":"可视化排程看板","quantity":12,"unit":"人日","unitPrice":1500,"finalAmount":18000,"manualOverride":false},
                  {"costType":"HARDWARE","category":"现场硬件","problemPoint":"手工录单慢","itemName":"工业 PDA","deliverables":"2台工业PDA及配置","quantity":2,"unit":"台","unitPrice":2000,"finalAmount":4000,"manualOverride":false},
                  {"costType":"SERVICE","category":"实施服务","problemPoint":"上线保障","itemName":"部署与培训","deliverables":"现场培训与上线护航","quantity":1,"unit":"项","unitPrice":3000,"finalAmount":3000,"manualOverride":false}
                ]
                """);
        p.setScheduleJson("""
                [{"phase":"阶段一","name":"调研蓝图","period":"第1周","durationDays":5,"deliverables":"需求确认书","owner":"双方","dependency":"提供BOM"}]
                """);
        p.setNotesJson("""
                [{"category":"客户配合","title":"主数据准备","content":"开工前需提供完整物料编码与<b>工艺路线</b>"}]
                """);
        return p;
    }

    @Test
    void exportsAndEscapesMindmapAndBuildsDeterministicFallback() throws Exception {
        Client client = new Client();
        client.setName("生鲜供应链测试");
        Proposal p = sampleProposal();

        // Fallback mindmap generation from existing sections
        com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        String fallback = ProposalService.buildFallbackMindmap(
                p.getTitle(),
                mapper.readTree(p.getSectionsJson()),
                mapper.readTree(p.getPricingItemsJson()),
                mapper.readTree(p.getScheduleJson()));
        assertTrue(fallback.startsWith("# MES 一期实施方案"), fallback);
        assertTrue(fallback.contains("## 定位"), fallback);
        assertTrue(fallback.contains("## 核心业务闭环"), fallback);
        assertTrue(fallback.contains("## 特色能力"), fallback);
        assertTrue(fallback.contains("## 核心价值"), fallback);
        assertTrue(fallback.contains("## 落地与评估要点"), fallback);
        assertTrue(fallback.contains("APS 排程"), fallback);

        // Normalize strips markdown code fences
        String normalized = ProposalService.normalizeMindmapMarkdown("```markdown\n## 定位\n- 垂直方案\n```", "MES 方案");
        assertTrue(normalized.startsWith("# MES 方案\n## 定位"), normalized);
        assertFalse(normalized.contains("```"), normalized);

        // Export includes mindmap and escapes HTML safely
        com.fasterxml.jackson.databind.node.ObjectNode sec =
                (com.fasterxml.jackson.databind.node.ObjectNode) mapper.readTree(p.getSectionsJson());
        sec.put("mindmapMarkdown", "# 方案全景\n## 定位\n- 垂直 SaaS <img onerror=alert(1)>");
        p.setSectionsJson(mapper.writeValueAsString(sec));

        String md = ProposalExporter.toMarkdown(p, client, "client");
        assertTrue(md.contains("方案全景结构图"), md);
        assertTrue(md.contains("```markmap"), md);

        String doc = ProposalExporter.toWordHtml(p, client, "client");
        assertTrue(doc.contains("方案全景结构图"), doc);
        assertFalse(doc.contains("<img onerror"), doc);
        assertTrue(doc.contains("&lt;img onerror=alert(1)&gt;"), doc);
    }
}
