package com.crm.ai;

import com.crm.entity.Client;
import com.crm.entity.Proposal;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 确定性双版本方案导出器（Markdown 与 Word .doc HTML）：
 * - audience = "client"：客户交流版（六大模块，聚焦业务闭环、软硬件能力框架与交付验收边界）
 * - audience = "internal"：内部交流版（第五章补充完整技术架构、数据模型、接口契约、核心算法与 WBS）
 *
 * 所有业务字段写入 HTML 前严格转义，防止 XSS。
 */
public final class ProposalExporter {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private ProposalExporter() {
    }

    public static String toMarkdown(Proposal p, Client client) {
        return toMarkdown(p, client, "client");
    }

    public static String toMarkdown(Proposal p, Client client, String audience) {
        boolean internal = "internal".equalsIgnoreCase(audience);
        StringBuilder sb = new StringBuilder();
        String clientName = client == null ? "未指定客户" : client.getName();
        String date = p.getUpdatedAt() != null ? p.getUpdatedAt().format(DATE_FMT) : "";
        String cur = currencySymbol(p.getCurrency());
        JsonNode sec = parseObject(p.getSectionsJson());

        sb.append("# ").append(orEmpty(p.getTitle()));
        sb.append(internal ? "（内部交流版）" : "（客户交流版）");
        sb.append("\n\n");

        if (internal) {
            sb.append("> **文档说明**：本版本为内部交流版（含详细技术架构、数据模型、接口契约与 WBS 工作包），供内部研发与实施团队评估交付使用。\n\n");
        }

        sb.append("> **客户名称**：").append(clientName)
                .append(" ｜ **方案版本**：V").append(p.getVersion() == null ? 1 : p.getVersion())
                .append(" ｜ **文档版本**：").append(internal ? "内部交流版" : "客户交流版")
                .append(" ｜ **状态**：").append(statusLabel(p.getStatus()));
        if (!date.isEmpty()) sb.append(" ｜ **日期**：").append(date);
        sb.append("\n\n");

        sb.append("- **预估总工期**：").append(fmtDays(p.getTotalDays())).append(" 人日\n");
        sb.append("- **软件定制开发**：").append(cur).append(fmtMoney(p.getSoftwareSubtotal()))
                .append(" ｜ **硬件设备集成**：").append(cur).append(fmtMoney(p.getHardwareSubtotal()))
                .append(" ｜ **实施培训服务**：").append(cur).append(fmtMoney(p.getServiceSubtotal())).append("\n");
        sb.append("- **最终含税总报价**：**").append(cur).append(fmtMoney(p.getTotalAmount())).append("**\n");
        if (p.getPaymentTerms() != null && !p.getPaymentTerms().isBlank()) {
            sb.append("- **付款建议**：").append(p.getPaymentTerms().trim()).append("\n");
        }
        sb.append("\n");

        // 方案全景结构图（思维导图大纲）
        String mindmapMd = sec.path("mindmapMarkdown").asText("").trim();
        if (!mindmapMd.isEmpty()) {
            sb.append("## 方案全景结构图（思维导图大纲）\n\n");
            sb.append("```markmap\n").append(mindmapMd).append("\n```\n\n");
        }

        // 一、客户背景与行业背景
        JsonNode ch1 = sec.path("ch1_background");
        if (hasAnyText(ch1, "clientBackground", "industryBackground") || !orEmpty(p.getBackground()).isBlank()) {
            sb.append("## 一、客户背景与行业背景\n\n");
            appendMdField(sb, "### 1.1 行业背景与趋势", ch1.path("industryBackground").asText(""));
            appendMdField(sb, "### 1.2 客户背景与现状", nonBlank(ch1.path("clientBackground").asText(""), p.getBackground()));
        }

        // 二、业务经营管理模型（现状、未来规划战略）
        JsonNode ch2 = sec.path("ch2_business_model");
        if (hasAnyText(ch2, "currentModel", "futureStrategy", "targetAlignment", "valueUnderstanding")) {
            sb.append("## 二、业务经营管理模型（现状与未来规划战略）\n\n");
            appendMdField(sb, "### 2.1 现状业务经营管理模型", ch2.path("currentModel").asText(""));
            appendMdField(sb, "### 2.2 未来规划与经营战略", ch2.path("futureStrategy").asText(""));
            appendMdField(sb, "### 2.3 匹配未来目标", ch2.path("targetAlignment").asText(""));
            appendMdField(sb, "### 2.4 经营价值理解", ch2.path("valueUnderstanding").asText(""));
        }

        // 三、详细需求梳理和痛点 ☆（突出关键痛点）
        JsonNode ch3 = sec.path("ch3_requirements");
        if (ch3.isObject() && (!ch3.path("summary").asText("").isBlank()
                || ch3.path("keyPainPoints").isArray() && !ch3.path("keyPainPoints").isEmpty()
                || ch3.path("requirementGroups").isArray() && !ch3.path("requirementGroups").isEmpty())) {
            sb.append("## 三、详细需求梳理和痛点（重点：关键痛点）\n\n");
            if (!ch3.path("summary").asText("").isBlank()) {
                sb.append(ch3.path("summary").asText("").trim()).append("\n\n");
            }
            JsonNode pains = ch3.path("keyPainPoints");
            if (pains.isArray() && !pains.isEmpty()) {
                sb.append("### 3.1 核心关键痛点 ☆\n\n");
                sb.append("| 序号 | 关键痛点 | 现状问题 | 经营影响 | 紧急度 |\n|---:|---|---|---|---|\n");
                int i = 1;
                for (JsonNode kp : pains) {
                    sb.append("| ").append(i++)
                            .append(" | **").append(mdCell(kp.path("title").asText(""))).append("**")
                            .append(" | ").append(mdCell(kp.path("problem").asText("")))
                            .append(" | ").append(mdCell(kp.path("businessImpact").asText("")))
                            .append(" | ").append(mdCell(kp.path("severity").asText("HIGH")))
                            .append(" |\n");
                }
                sb.append("\n");
            }
            JsonNode groups = ch3.path("requirementGroups");
            if (groups.isArray() && !groups.isEmpty()) {
                sb.append("### 3.2 需求分类梳理清单\n\n");
                for (JsonNode g : groups) {
                    sb.append("#### ").append(g.path("category").asText("业务模块")).append("\n\n");
                    if (g.path("items").isArray()) {
                        for (JsonNode it : g.path("items")) {
                            sb.append("- **").append(it.path("title").asText("")).append("**");
                            String desc = it.path("summary").asText(it.path("detail").asText("")).trim();
                            if (!desc.isEmpty()) sb.append("：").append(desc);
                            sb.append("\n");
                        }
                    }
                    sb.append("\n");
                }
            }
        }

        // 四、建设规划（分期建设 · 预算概算 · 持续经营产出）
        JsonNode ch4 = sec.path("ch4_roadmap");
        if (ch4.isObject() && (!ch4.path("overallStrategy").asText("").isBlank()
                || (ch4.path("phases").isArray() && !ch4.path("phases").isEmpty()))) {
            sb.append("## 四、建设规划（分期建设、预算概算与持续经营产出）\n\n");
            if (!ch4.path("overallStrategy").asText("").isBlank()) {
                sb.append(ch4.path("overallStrategy").asText("").trim()).append("\n\n");
            }
            JsonNode phases = ch4.path("phases");
            if (phases.isArray() && !phases.isEmpty()) {
                sb.append("| 期次 | 建设主题 | 核心建设范围 | 预算概算 | 周期预期 | 持续经营产出 / ROI |\n|---|---|---|---|---|---|\n");
                for (JsonNode ph : phases) {
                    String outcome = ph.path("businessOutcome").asText("");
                    String kpi = ph.path("kpiMetrics").asText("");
                    String combined = outcome + (kpi.isBlank() ? "" : "（指标：" + kpi + "）");
                    sb.append("| **").append(mdCell(ph.path("phase").asText(""))).append("**")
                            .append(" | ").append(mdCell(ph.path("name").asText("")))
                            .append(" | ").append(mdCell(ph.path("scope").asText("")))
                            .append(" | ").append(mdCell(ph.path("budgetEstimate").asText("")))
                            .append(" | ").append(mdCell(ph.path("durationHint").asText("")))
                            .append(" | ").append(mdCell(combined))
                            .append(" |\n");
                }
                sb.append("\n");
            }
        }

        // 五、详细方案说明（客户交流版 / 内部交流版）
        JsonNode ch5Client = sec.path("ch5_solution_client");
        JsonNode ch5Internal = sec.path("ch5_solution_internal");
        if (ch5Client.isObject() && !ch5Client.isEmpty()) {
            sb.append("## 五、详细方案说明（开发规格说明书框架 · 软件 / 硬件）\n\n");
            appendMdField(sb, "### 5.1 总体方案与软硬件架构", ch5Client.path("overview").asText(""));
            appendMdField(sb, "### 5.2 软件架构与核心业务闭环", nonBlank(ch5Client.path("softwareArchitecture").asText(""), ch5Client.path("businessFlow").asText("")));
            if (!ch5Client.path("businessFlow").asText("").isBlank() && !ch5Client.path("softwareArchitecture").asText("").isBlank()) {
                sb.append("**核心业务闭环**：").append(ch5Client.path("businessFlow").asText("").trim()).append("\n\n");
            }
            JsonNode swMods = ch5Client.path("softwareModules");
            if (swMods.isArray() && !swMods.isEmpty()) {
                sb.append("### 5.3 软件功能模块规格框架\n\n");
                sb.append("| 模块名称 | 解决痛点 | 核心能力概述 | 交付边界 |\n|---|---|---|---|\n");
                for (JsonNode m : swMods) {
                    sb.append("| **").append(mdCell(m.path("moduleName").asText(""))).append("**")
                            .append(" | ").append(mdCell(m.path("solvedPainPoint").asText("")))
                            .append(" | ").append(mdCell(m.path("capabilities").asText("")))
                            .append(" | ").append(mdCell(m.path("boundary").asText("")))
                            .append(" |\n");
                }
                sb.append("\n");
            }
            JsonNode hwPlan = ch5Client.path("hardwarePlan");
            if (hwPlan.isArray() && !hwPlan.isEmpty()) {
                sb.append("### 5.4 硬件设备与外设集成方案\n\n");
                sb.append("| 硬件/外设类型 | 应用场景与用途 | 建议规格参考 | 集成方式 |\n|---|---|---|---|\n");
                for (JsonNode h : hwPlan) {
                    sb.append("| **").append(mdCell(h.path("deviceType").asText(""))).append("**")
                            .append(" | ").append(mdCell(h.path("purpose").asText("")))
                            .append(" | ").append(mdCell(h.path("specHint").asText("")))
                            .append(" | ").append(mdCell(h.path("integrationMode").asText("")))
                            .append(" |\n");
                }
                sb.append("\n");
            }
            appendMdField(sb, "### 5.5 交付边界与 PMP 项目治理",
                    joinNonBlank(ch5Client.path("deliveryBoundary").asText(""), ch5Client.path("pmpGovernance").asText("")));
        }

        if (internal && ch5Internal.isObject() && !ch5Internal.isEmpty()) {
            sb.append("## 五（附篇）、内部交流版技术实现与开发规格\n\n");
            appendMdField(sb, "### I.1 技术架构与选型细则", ch5Internal.path("technicalArchitecture").asText(""));
            appendMdField(sb, "### I.2 核心数据模型与库表设计", ch5Internal.path("dataModelDesign").asText(""));
            appendMdField(sb, "### I.3 核心算法与业务规则实现", ch5Internal.path("coreAlgorithmsAndRules").asText(""));
            appendMdField(sb, "### I.4 接口契约与第三方系统集成规范", ch5Internal.path("apiAndIntegrationSpec").asText(""));
            appendMdField(sb, "### I.5 硬件通信协议与现场部署拓扑",
                    joinNonBlank(ch5Internal.path("hardwareProtocols").asText(""), ch5Internal.path("deploymentTopology").asText("")));
            appendMdField(sb, "### I.6 PMP WBS 工作包分解", ch5Internal.path("wbsWorkPackages").asText(""));
            appendMdField(sb, "### I.7 研发实施风险与对策", ch5Internal.path("devRisksAndMitigations").asText(""));
        }

        // 六、报价与实施时间安排
        sb.append("## 六、报价与实施时间安排\n\n");
        sb.append("### 6.1 收费项与报价明细（按软件 / 硬件 / 实施服务分列）\n\n");
        sb.append("| 序号 | 费用大类 | 分类模块 | 对应问题点 | 收费项与交付内容 | 数量/单位 | 单价(").append(cur)
                .append(") | 最终报价(").append(cur).append(") |\n");
        sb.append("|---:|---|---|---|---|---:|---:|---:|\n");

        JsonNode items = parseArray(p.getPricingItemsJson());
        int idx = 1;
        for (JsonNode item : items) {
            String costType = ProposalPricing.costTypeLabel(item.path("costType").asText("SOFTWARE"));
            String deliverables = item.path("deliverables").asText("").trim();
            String nameAndDeliv = "**" + mdCell(item.path("itemName").asText("")) + "**"
                    + (deliverables.isEmpty() ? "" : "<br>" + mdCell(deliverables));
            String qtyUnit = fmtQty(item.path("quantity").decimalValue()) + " " + mdCell(item.path("unit").asText("人日"));
            String finalStr = fmtMoney(item.path("finalAmount").decimalValue());
            if (item.path("manualOverride").asBoolean(false)) {
                finalStr += " *(调价)*";
            }
            sb.append("| ").append(idx++)
                    .append(" | ").append(costType)
                    .append(" | ").append(mdCell(item.path("category").asText("")))
                    .append(" | ").append(mdCell(item.path("problemPoint").asText("")))
                    .append(" | ").append(nameAndDeliv)
                    .append(" | ").append(qtyUnit)
                    .append(" | ").append(fmtMoney(item.path("unitPrice").decimalValue()))
                    .append(" | ").append(finalStr)
                    .append(" |\n");
        }
        sb.append("\n");

        BigDecimal subtotal = safeMoney(p.getSubtotalAmount());
        BigDecimal discount = safeMoney(p.getDiscountAmount());
        BigDecimal taxRate = safeMoney(p.getTaxRate());
        BigDecimal taxable = subtotal.subtract(discount).max(BigDecimal.ZERO);
        BigDecimal taxAmt = safeMoney(p.getTotalAmount()).subtract(taxable).max(BigDecimal.ZERO);

        sb.append("- **软件定制开发小计**：").append(cur).append(fmtMoney(p.getSoftwareSubtotal())).append("\n");
        sb.append("- **硬件设备与集成小计**：").append(cur).append(fmtMoney(p.getHardwareSubtotal())).append("\n");
        sb.append("- **实施部署与服务小计**：").append(cur).append(fmtMoney(p.getServiceSubtotal())).append("\n");
        sb.append("- **税前小计**：").append(cur).append(fmtMoney(subtotal)).append("\n");
        if (discount.compareTo(BigDecimal.ZERO) > 0) {
            sb.append("- **整单优惠**：-").append(cur).append(fmtMoney(discount)).append("\n");
        }
        if (taxRate.compareTo(BigDecimal.ZERO) > 0) {
            sb.append("- **税费（").append(fmtQty(taxRate)).append("%）**：").append(cur).append(fmtMoney(taxAmt)).append("\n");
        }
        sb.append("- **最终含税总报价**：**").append(cur).append(fmtMoney(p.getTotalAmount())).append("**\n\n");

        JsonNode schedule = parseArray(p.getScheduleJson());
        if (!schedule.isEmpty()) {
            sb.append("### 6.2 具体实施时间安排表（PMP 里程碑）\n\n");
            sb.append("| 阶段 | 工作内容 | 时间周期 | 工期(天) | 核心交付物 | 责任方 | 依赖/配合 |\n");
            sb.append("|---|---|---|---:|---|---|---|\n");
            for (JsonNode s : schedule) {
                sb.append("| ").append(mdCell(s.path("phase").asText("")))
                        .append(" | ").append(mdCell(s.path("name").asText("")))
                        .append(" | ").append(mdCell(s.path("period").asText("")))
                        .append(" | ").append(fmtQty(s.path("durationDays").decimalValue()))
                        .append(" | ").append(mdCell(s.path("deliverables").asText("")))
                        .append(" | ").append(mdCell(s.path("owner").asText("")))
                        .append(" | ").append(mdCell(s.path("dependency").asText("")))
                        .append(" |\n");
            }
            sb.append("\n");
        }

        JsonNode notes = parseArray(p.getNotesJson());
        if (!notes.isEmpty()) {
            sb.append("### 6.3 补充注意事项\n\n");
            int nIdx = 1;
            for (JsonNode n : notes) {
                String cat = n.path("category").asText("").trim();
                String title = n.path("title").asText("").trim();
                String content = n.path("content").asText("").trim();
                sb.append(nIdx++).append(". ");
                if (!cat.isEmpty()) sb.append("【").append(cat).append("】");
                if (!title.isEmpty()) sb.append("**").append(title).append("**：");
                sb.append(content).append("\n");
            }
            sb.append("\n");
        }
        return sb.toString();
    }

    public static String toWordHtml(Proposal p, Client client) {
        return toWordHtml(p, client, "client");
    }

    /** 生成可被 Word / WPS 直接打开的双版本排版 HTML (.doc)，严格转义所有业务字段。 */
    public static String toWordHtml(Proposal p, Client client, String audience) {
        boolean internal = "internal".equalsIgnoreCase(audience);
        String clientName = client == null ? "未指定客户" : client.getName();
        String date = p.getUpdatedAt() != null ? p.getUpdatedAt().format(DATE_FMT) : "";
        String cur = currencySymbol(p.getCurrency());
        BigDecimal subtotal = safeMoney(p.getSubtotalAmount());
        BigDecimal discount = safeMoney(p.getDiscountAmount());
        BigDecimal taxRate = safeMoney(p.getTaxRate());
        BigDecimal taxable = subtotal.subtract(discount).max(BigDecimal.ZERO);
        BigDecimal taxAmt = safeMoney(p.getTotalAmount()).subtract(taxable).max(BigDecimal.ZERO);
        JsonNode sec = parseObject(p.getSectionsJson());

        StringBuilder html = new StringBuilder();
        html.append("<html xmlns:o=\"urn:schemas-microsoft-com:office:office\" ")
                .append("xmlns:w=\"urn:schemas-microsoft-com:office:word\" ")
                .append("xmlns=\"http://www.w3.org/TR/REC-html40\">\n<head>\n")
                .append("<meta charset=\"UTF-8\">\n")
                .append("<title>").append(esc(p.getTitle())).append("</title>\n")
                .append("<style>\n")
                .append("@page { size: A4; margin: 18mm 15mm; }\n")
                .append("body { font-family: 'PingFang SC', 'Microsoft YaHei', sans-serif; color: #1f2329; font-size: 10pt; line-height: 1.65; }\n")
                .append(".secret { background: #fff2f0; border: 1.5pt solid #ff4d4f; color: #a8071a; padding: 7pt 10pt; margin-bottom: 12pt; font-weight: bold; }\n")
                .append(".cover { border-bottom: 2.5pt solid #1677ff; padding-bottom: 12pt; margin-bottom: 14pt; }\n")
                .append(".cover h1 { margin: 0 0 6pt; font-size: 18pt; color: #001529; }\n")
                .append(".meta { color: #595959; font-size: 9.2pt; }\n")
                .append(".kpi-table { width: 100%; border-collapse: collapse; margin: 10pt 0 16pt; }\n")
                .append(".kpi-table td { border: 1px solid #d9d9d9; padding: 7pt 9pt; background: #fafafa; }\n")
                .append(".kpi-label { font-size: 8.2pt; color: #8c8c8c; display: block; }\n")
                .append(".kpi-val { font-size: 12pt; font-weight: bold; color: #001529; }\n")
                .append(".kpi-val.primary { color: #1677ff; }\n")
                .append("h2 { font-size: 13pt; color: #001529; border-left: 3.5pt solid #1677ff; padding-left: 8pt; margin: 18pt 0 8pt; }\n")
                .append("h2.internal { border-left-color: #cf1322; color: #a8071a; }\n")
                .append("h3 { font-size: 10.8pt; color: #1f2329; margin: 12pt 0 5pt; }\n")
                .append("p { margin: 4pt 0 8pt; }\n")
                .append(".box { border: 1px solid #e5e7eb; background: #fafafa; padding: 8pt 10pt; margin: 6pt 0 10pt; }\n")
                .append("table.data { width: 100%; border-collapse: collapse; margin: 6pt 0 12pt; font-size: 9.2pt; }\n")
                .append("table.data th { background: #001529; color: #ffffff; text-align: left; padding: 6pt 7pt; border: 1px solid #001529; font-weight: 600; }\n")
                .append("table.data td { border: 1px solid #d9d9d9; padding: 6pt 7pt; vertical-align: top; }\n")
                .append("table.data tr:nth-child(even) td { background: #fafafa; }\n")
                .append(".num { text-align: right; white-space: nowrap; }\n")
                .append(".sub { color: #595959; font-size: 8.6pt; margin-top: 3pt; }\n")
                .append(".tag { display: inline-block; background: #e6f4ff; color: #0958d9; padding: 1pt 5pt; font-size: 8.2pt; }\n")
                .append(".tag-hw { background: #fff7e6; color: #ad4e00; }\n")
                .append(".tag-sv { background: #f6ffed; color: #237804; }\n")
                .append(".totals { width: 290pt; margin-left: auto; border-collapse: collapse; margin-top: 8pt; }\n")
                .append(".totals td { padding: 4pt 6pt; border-bottom: 1px solid #f0f0f0; }\n")
                .append(".totals .grand td { font-size: 11.5pt; font-weight: bold; color: #1677ff; border-top: 1.5pt solid #1677ff; border-bottom: none; padding-top: 7pt; }\n")
                .append(".note-box { border: 1px solid #d9d9d9; padding: 7pt 10pt; margin-bottom: 7pt; background: #fcfcfc; }\n")
                .append(".sign { margin-top: 24pt; width: 100%; border-collapse: collapse; }\n")
                .append(".sign td { width: 50%; padding: 10pt 8pt; vertical-align: top; border: 1px solid #d9d9d9; }\n")
                .append("</style>\n</head>\n<body>\n");

        if (internal) {
            html.append("<div class=\"secret\">【内部交流版】包含详细技术架构、数据模型、接口契约与 WBS 工作包，供内部研发与实施团队评估交付使用。</div>\n");
        }

        html.append("<div class=\"cover\">\n")
                .append("<h1>").append(esc(p.getTitle())).append(internal ? "（内部交流版）" : "（客户交流版）").append("</h1>\n")
                .append("<div class=\"meta\">客户名称：<b>").append(esc(clientName))
                .append("</b> &nbsp;|&nbsp; 版本：V").append(p.getVersion() == null ? 1 : p.getVersion())
                .append(" &nbsp;|&nbsp; 文档版本：").append(internal ? "内部交流版" : "客户交流版")
                .append(" &nbsp;|&nbsp; 状态：").append(esc(statusLabel(p.getStatus())));
        if (!date.isEmpty()) html.append(" &nbsp;|&nbsp; 日期：").append(esc(date));
        html.append("</div>\n</div>\n");

        html.append("<table class=\"kpi-table\"><tr>")
                .append("<td><span class=\"kpi-label\">软件定制开发</span><span class=\"kpi-val\">").append(esc(cur + fmtMoney(p.getSoftwareSubtotal()))).append("</span></td>")
                .append("<td><span class=\"kpi-label\">硬件设备集成</span><span class=\"kpi-val\">").append(esc(cur + fmtMoney(p.getHardwareSubtotal()))).append("</span></td>")
                .append("<td><span class=\"kpi-label\">实施培训服务</span><span class=\"kpi-val\">").append(esc(cur + fmtMoney(p.getServiceSubtotal()))).append("</span></td>")
                .append("<td><span class=\"kpi-label\">预估总工期</span><span class=\"kpi-val\">").append(esc(fmtDays(p.getTotalDays()))).append(" 人日</span></td>")
                .append("<td><span class=\"kpi-label\">最终含税报价</span><span class=\"kpi-val primary\">").append(esc(cur + fmtMoney(p.getTotalAmount()))).append("</span></td>")
                .append("</tr></table>\n");

        // 方案全景结构图（思维导图大纲）
        String mindmapMd = sec.path("mindmapMarkdown").asText("").trim();
        if (!mindmapMd.isEmpty()) {
            appendMindmapHtml(html, mindmapMd);
        }

        // 一、客户背景与行业背景
        JsonNode ch1 = sec.path("ch1_background");
        if (hasAnyText(ch1, "clientBackground", "industryBackground") || !orEmpty(p.getBackground()).isBlank()) {
            html.append("<h2>一、客户背景与行业背景</h2>\n");
            appendHtmlField(html, "1.1 行业背景与趋势", ch1.path("industryBackground").asText(""));
            appendHtmlField(html, "1.2 客户背景与现状", nonBlank(ch1.path("clientBackground").asText(""), p.getBackground()));
        }

        // 二、业务经营管理模型
        JsonNode ch2 = sec.path("ch2_business_model");
        if (hasAnyText(ch2, "currentModel", "futureStrategy", "targetAlignment", "valueUnderstanding")) {
            html.append("<h2>二、业务经营管理模型（现状与未来规划战略）</h2>\n");
            appendHtmlField(html, "2.1 现状业务经营管理模型", ch2.path("currentModel").asText(""));
            appendHtmlField(html, "2.2 未来规划与经营战略", ch2.path("futureStrategy").asText(""));
            appendHtmlField(html, "2.3 匹配未来目标", ch2.path("targetAlignment").asText(""));
            appendHtmlField(html, "2.4 经营价值理解", ch2.path("valueUnderstanding").asText(""));
        }

        // 三、详细需求梳理和痛点 ☆
        JsonNode ch3 = sec.path("ch3_requirements");
        if (ch3.isObject() && !ch3.isEmpty()) {
            html.append("<h2>三、详细需求梳理和痛点（重点：关键痛点）</h2>\n");
            if (!ch3.path("summary").asText("").isBlank()) {
                html.append("<p>").append(escMultiline(ch3.path("summary").asText(""))).append("</p>\n");
            }
            JsonNode pains = ch3.path("keyPainPoints");
            if (pains.isArray() && !pains.isEmpty()) {
                html.append("<h3>3.1 核心关键痛点 ☆</h3>\n")
                        .append("<table class=\"data\"><thead><tr>")
                        .append("<th style=\"width:30pt\">序号</th><th style=\"width:110pt\">关键痛点</th>")
                        .append("<th>现状问题</th><th>经营影响</th><th style=\"width:52pt\">级别</th></tr></thead><tbody>\n");
                int i = 1;
                for (JsonNode kp : pains) {
                    html.append("<tr><td class=\"num\">").append(i++)
                            .append("</td><td><b>").append(esc(kp.path("title").asText(""))).append("</b></td>")
                            .append("<td>").append(escMultiline(kp.path("problem").asText(""))).append("</td>")
                            .append("<td>").append(escMultiline(kp.path("businessImpact").asText(""))).append("</td>")
                            .append("<td>").append(esc(kp.path("severity").asText("HIGH"))).append("</td></tr>\n");
                }
                html.append("</tbody></table>\n");
            }
            JsonNode groups = ch3.path("requirementGroups");
            if (groups.isArray() && !groups.isEmpty()) {
                html.append("<h3>3.2 需求分类梳理</h3>\n");
                for (JsonNode g : groups) {
                    html.append("<div class=\"box\"><b>").append(esc(g.path("category").asText("业务模块"))).append("</b><ul>");
                    if (g.path("items").isArray()) {
                        for (JsonNode it : g.path("items")) {
                            String desc = it.path("summary").asText(it.path("detail").asText("")).trim();
                            html.append("<li><b>").append(esc(it.path("title").asText(""))).append("</b>");
                            if (!desc.isEmpty()) html.append("：").append(esc(desc));
                            html.append("</li>");
                        }
                    }
                    html.append("</ul></div>\n");
                }
            }
        }

        // 四、建设规划（分期建设 · 预算概算 · 持续经营产出）
        JsonNode ch4 = sec.path("ch4_roadmap");
        if (ch4.isObject() && !ch4.isEmpty()) {
            html.append("<h2>四、建设规划（分期建设、预算概算与持续经营产出）</h2>\n");
            if (!ch4.path("overallStrategy").asText("").isBlank()) {
                html.append("<p>").append(escMultiline(ch4.path("overallStrategy").asText(""))).append("</p>\n");
            }
            JsonNode phases = ch4.path("phases");
            if (phases.isArray() && !phases.isEmpty()) {
                html.append("<table class=\"data\"><thead><tr>")
                        .append("<th style=\"width:58pt\">期次</th><th style=\"width:92pt\">主题</th>")
                        .append("<th>建设范围</th><th style=\"width:82pt\">预算概算</th><th style=\"width:64pt\">周期</th>")
                        .append("<th>持续经营产出 / ROI</th></tr></thead><tbody>\n");
                for (JsonNode ph : phases) {
                    String kpi = ph.path("kpiMetrics").asText("").trim();
                    html.append("<tr><td><b>").append(esc(ph.path("phase").asText(""))).append("</b></td>")
                            .append("<td>").append(esc(ph.path("name").asText(""))).append("</td>")
                            .append("<td>").append(escMultiline(ph.path("scope").asText(""))).append("</td>")
                            .append("<td>").append(esc(ph.path("budgetEstimate").asText(""))).append("</td>")
                            .append("<td>").append(esc(ph.path("durationHint").asText(""))).append("</td>")
                            .append("<td>").append(escMultiline(ph.path("businessOutcome").asText("")))
                            .append(kpi.isEmpty() ? "" : "<div class=\"sub\">衡量指标：" + esc(kpi) + "</div>")
                            .append("</td></tr>\n");
                }
                html.append("</tbody></table>\n");
            }
        }

        // 五、详细方案说明（客户交流版）
        JsonNode ch5Client = sec.path("ch5_solution_client");
        if (ch5Client.isObject() && !ch5Client.isEmpty()) {
            html.append("<h2>五、详细方案说明（开发规格说明书框架 · 软件 / 硬件）</h2>\n");
            appendHtmlField(html, "5.1 总体架构思路", ch5Client.path("overview").asText(""));
            appendHtmlField(html, "5.2 软件架构与业务闭环", joinNonBlank(ch5Client.path("softwareArchitecture").asText(""), ch5Client.path("businessFlow").asText("")));
            JsonNode swMods = ch5Client.path("softwareModules");
            if (swMods.isArray() && !swMods.isEmpty()) {
                html.append("<h3>5.3 软件功能模块规格框架</h3>\n")
                        .append("<table class=\"data\"><thead><tr>")
                        .append("<th style=\"width:110pt\">模块名称</th><th style=\"width:115pt\">对应痛点</th>")
                        .append("<th>核心能力</th><th style=\"width:120pt\">交付边界</th></tr></thead><tbody>\n");
                for (JsonNode m : swMods) {
                    html.append("<tr><td><b>").append(esc(m.path("moduleName").asText(""))).append("</b></td>")
                            .append("<td>").append(escMultiline(m.path("solvedPainPoint").asText(""))).append("</td>")
                            .append("<td>").append(escMultiline(m.path("capabilities").asText(""))).append("</td>")
                            .append("<td>").append(escMultiline(m.path("boundary").asText(""))).append("</td></tr>\n");
                }
                html.append("</tbody></table>\n");
            }
            JsonNode hwPlan = ch5Client.path("hardwarePlan");
            if (hwPlan.isArray() && !hwPlan.isEmpty()) {
                html.append("<h3>5.4 硬件设备与外设方案</h3>\n")
                        .append("<table class=\"data\"><thead><tr>")
                        .append("<th style=\"width:100pt\">硬件类型</th><th>用途与场景</th>")
                        .append("<th style=\"width:120pt\">参考规格</th><th style=\"width:110pt\">集成方式</th></tr></thead><tbody>\n");
                for (JsonNode h : hwPlan) {
                    html.append("<tr><td><b>").append(esc(h.path("deviceType").asText(""))).append("</b></td>")
                            .append("<td>").append(escMultiline(h.path("purpose").asText(""))).append("</td>")
                            .append("<td>").append(escMultiline(h.path("specHint").asText(""))).append("</td>")
                            .append("<td>").append(escMultiline(h.path("integrationMode").asText(""))).append("</td></tr>\n");
                }
                html.append("</tbody></table>\n");
            }
            appendHtmlField(html, "5.5 交付边界与 PMP 项目治理",
                    joinNonBlank(ch5Client.path("deliveryBoundary").asText(""), ch5Client.path("pmpGovernance").asText("")));
        }

        // 五（内部附篇）：仅 internal 导出
        JsonNode ch5Internal = sec.path("ch5_solution_internal");
        if (internal && ch5Internal.isObject() && !ch5Internal.isEmpty()) {
            html.append("<h2 class=\"internal\">五（附篇）、内部交流版技术实现与开发规格</h2>\n");
            appendHtmlField(html, "技术架构与选型细则", ch5Internal.path("technicalArchitecture").asText(""));
            appendHtmlField(html, "核心数据模型与库表设计", ch5Internal.path("dataModelDesign").asText(""));
            appendHtmlField(html, "核心算法与业务规则实现", ch5Internal.path("coreAlgorithmsAndRules").asText(""));
            appendHtmlField(html, "接口契约与第三方集成规范", ch5Internal.path("apiAndIntegrationSpec").asText(""));
            appendHtmlField(html, "硬件通信协议与部署拓扑", joinNonBlank(ch5Internal.path("hardwareProtocols").asText(""), ch5Internal.path("deploymentTopology").asText("")));
            appendHtmlField(html, "PMP WBS 工作包分解", ch5Internal.path("wbsWorkPackages").asText(""));
            appendHtmlField(html, "研发实施风险与对策", ch5Internal.path("devRisksAndMitigations").asText(""));
        }

        // 六、报价与实施时间安排
        JsonNode items = parseArray(p.getPricingItemsJson());
        html.append("<h2>六、报价与实施时间安排</h2>\n")
                .append("<h3>6.1 收费项与报价明细（软硬件及实施服务分列）</h3>\n")
                .append("<table class=\"data\"><thead><tr>")
                .append("<th style=\"width:28pt\">序号</th>")
                .append("<th style=\"width:66pt\">费用大类</th>")
                .append("<th style=\"width:118pt\">对应客户问题点</th>")
                .append("<th>收费项与交付内容</th>")
                .append("<th style=\"width:54pt\" class=\"num\">数量</th>")
                .append("<th style=\"width:62pt\" class=\"num\">单价(").append(esc(cur)).append(")</th>")
                .append("<th style=\"width:70pt\" class=\"num\">最终报价(").append(esc(cur)).append(")</th>")
                .append("</tr></thead><tbody>\n");
        int idx = 1;
        for (JsonNode item : items) {
            String ct = item.path("costType").asText("SOFTWARE");
            String tagClass = ProposalPricing.COST_HARDWARE.equalsIgnoreCase(ct) ? "tag tag-hw"
                    : ProposalPricing.COST_SERVICE.equalsIgnoreCase(ct) ? "tag tag-sv" : "tag";
            String deliv = item.path("deliverables").asText("").trim();
            String remark = item.path("remark").asText("").trim();
            html.append("<tr>")
                    .append("<td class=\"num\">").append(idx++).append("</td>")
                    .append("<td><span class=\"").append(tagClass).append("\">").append(esc(ProposalPricing.costTypeLabel(ct))).append("</span>")
                    .append("<div class=\"sub\">").append(esc(item.path("category").asText(""))).append("</div></td>")
                    .append("<td>").append(escMultiline(item.path("problemPoint").asText(""))).append("</td>")
                    .append("<td><b>").append(esc(item.path("itemName").asText(""))).append("</b>");
            if (!deliv.isEmpty()) html.append("<div class=\"sub\">").append(escMultiline(deliv)).append("</div>");
            if (!remark.isEmpty()) html.append("<div class=\"sub\">说明：").append(esc(remark)).append("</div>");
            html.append("</td>")
                    .append("<td class=\"num\">").append(esc(fmtQty(item.path("quantity").decimalValue()) + " " + item.path("unit").asText("人日"))).append("</td>")
                    .append("<td class=\"num\">").append(esc(fmtMoney(item.path("unitPrice").decimalValue()))).append("</td>")
                    .append("<td class=\"num\"><b>").append(esc(fmtMoney(item.path("finalAmount").decimalValue()))).append("</b>")
                    .append(item.path("manualOverride").asBoolean(false) ? "<div class=\"sub\">已调价</div>" : "")
                    .append("</td></tr>\n");
        }
        html.append("</tbody></table>\n");

        html.append("<table class=\"totals\">")
                .append("<tr><td>软件定制开发小计</td><td class=\"num\">").append(esc(cur + fmtMoney(p.getSoftwareSubtotal()))).append("</td></tr>")
                .append("<tr><td>硬件设备集成小计</td><td class=\"num\">").append(esc(cur + fmtMoney(p.getHardwareSubtotal()))).append("</td></tr>")
                .append("<tr><td>实施部署与服务小计</td><td class=\"num\">").append(esc(cur + fmtMoney(p.getServiceSubtotal()))).append("</td></tr>")
                .append("<tr><td><b>税前合计</b></td><td class=\"num\"><b>").append(esc(cur + fmtMoney(subtotal))).append("</b></td></tr>");
        if (discount.compareTo(BigDecimal.ZERO) > 0) {
            html.append("<tr><td>整单优惠</td><td class=\"num\">-").append(esc(cur + fmtMoney(discount))).append("</td></tr>");
        }
        if (taxRate.compareTo(BigDecimal.ZERO) > 0) {
            html.append("<tr><td>税费（").append(esc(fmtQty(taxRate))).append("%）</td><td class=\"num\">")
                    .append(esc(cur + fmtMoney(taxAmt))).append("</td></tr>");
        }
        html.append("<tr class=\"grand\"><td>最终含税总报价</td><td class=\"num\">")
                .append(esc(cur + fmtMoney(p.getTotalAmount()))).append("</td></tr></table>\n");

        if (p.getPaymentTerms() != null && !p.getPaymentTerms().isBlank()) {
            html.append("<p><b>付款节奏建议：</b>").append(esc(p.getPaymentTerms())).append("</p>\n");
        }

        JsonNode schedule = parseArray(p.getScheduleJson());
        if (!schedule.isEmpty()) {
            html.append("<h3>6.2 具体实施时间安排表（PMP 里程碑）</h3>\n")
                    .append("<table class=\"data\"><thead><tr>")
                    .append("<th style=\"width:68pt\">阶段</th>")
                    .append("<th style=\"width:100pt\">工作内容</th>")
                    .append("<th style=\"width:70pt\">时间周期</th>")
                    .append("<th style=\"width:46pt\" class=\"num\">工期(天)</th>")
                    .append("<th>核心交付物</th>")
                    .append("<th style=\"width:56pt\">责任方</th>")
                    .append("<th style=\"width:88pt\">前置依赖</th>")
                    .append("</tr></thead><tbody>\n");
            for (JsonNode s : schedule) {
                html.append("<tr>")
                        .append("<td><b>").append(esc(s.path("phase").asText(""))).append("</b></td>")
                        .append("<td>").append(esc(s.path("name").asText(""))).append("</td>")
                        .append("<td>").append(esc(s.path("period").asText(""))).append("</td>")
                        .append("<td class=\"num\">").append(esc(fmtQty(s.path("durationDays").decimalValue()))).append("</td>")
                        .append("<td>").append(escMultiline(s.path("deliverables").asText(""))).append("</td>")
                        .append("<td>").append(esc(s.path("owner").asText(""))).append("</td>")
                        .append("<td>").append(esc(s.path("dependency").asText(""))).append("</td>")
                        .append("</tr>\n");
            }
            html.append("</tbody></table>\n");
        }

        JsonNode notes = parseArray(p.getNotesJson());
        if (!notes.isEmpty()) {
            html.append("<h3>6.3 补充注意事项</h3>\n");
            for (JsonNode n : notes) {
                String cat = n.path("category").asText("").trim();
                String title = n.path("title").asText("").trim();
                String content = n.path("content").asText("").trim();
                html.append("<div class=\"note-box\">");
                if (!cat.isEmpty()) html.append("<span class=\"tag\">").append(esc(cat)).append("</span> ");
                if (!title.isEmpty()) html.append("<b>").append(esc(title)).append("</b>");
                html.append("<div style=\"margin-top:3pt\">").append(escMultiline(content)).append("</div></div>\n");
            }
        }

        html.append("<table class=\"sign\"><tr>")
                .append("<td><b>客户确认签字 / 盖章</b><br><br><br>日期：____ 年 __ 月 __ 日</td>")
                .append("<td><b>实施方确认签字 / 盖章</b><br><br><br>日期：____ 年 __ 月 __ 日</td>")
                .append("</tr></table>\n</body>\n</html>");
        return html.toString();
    }

    private static void appendMdField(StringBuilder sb, String heading, String content) {
        if (content == null || content.isBlank()) return;
        sb.append(heading).append("\n\n").append(content.trim()).append("\n\n");
    }

    private static void appendHtmlField(StringBuilder html, String heading, String content) {
        if (content == null || content.isBlank()) return;
        html.append("<h3>").append(esc(heading)).append("</h3>\n")
                .append("<p>").append(escMultiline(content)).append("</p>\n");
    }

    private static boolean hasAnyText(JsonNode obj, String... keys) {
        if (obj == null || !obj.isObject()) return false;
        for (String k : keys) {
            if (!obj.path(k).asText("").isBlank()) return true;
        }
        return false;
    }

    private static String joinNonBlank(String... parts) {
        List<String> valid = new ArrayList<>();
        for (String s : parts) {
            if (s != null && !s.isBlank()) valid.add(s.trim());
        }
        return String.join("\n\n", valid);
    }

    private static JsonNode parseArray(String raw) {
        if (raw == null || raw.isBlank()) return MAPPER.createArrayNode();
        try {
            JsonNode n = MAPPER.readTree(raw);
            return n.isArray() ? n : MAPPER.createArrayNode();
        } catch (Exception e) {
            return MAPPER.createArrayNode();
        }
    }

    private static JsonNode parseObject(String raw) {
        if (raw == null || raw.isBlank()) return MAPPER.createObjectNode();
        try {
            JsonNode n = MAPPER.readTree(raw);
            return n.isObject() ? n : MAPPER.createObjectNode();
        } catch (Exception e) {
            return MAPPER.createObjectNode();
        }
    }

    private static String statusLabel(String s) {
        if (s == null) return "草稿";
        return switch (s.toUpperCase(Locale.ROOT)) {
            case "QUOTED" -> "已报价";
            case "CONFIRMED" -> "已确认";
            case "ARCHIVED" -> "已归档";
            default -> "草稿";
        };
    }

    private static String currencySymbol(String c) {
        return "USD".equalsIgnoreCase(c) ? "$" : "¥";
    }

    private static BigDecimal safeMoney(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static String fmtMoney(BigDecimal v) {
        DecimalFormat df = new DecimalFormat("#,##0.00");
        return df.format(safeMoney(v).setScale(2, RoundingMode.HALF_UP));
    }

    private static String fmtDays(BigDecimal v) {
        BigDecimal d = safeMoney(v).setScale(1, RoundingMode.HALF_UP).stripTrailingZeros();
        return d.scale() < 0 ? d.setScale(0, RoundingMode.HALF_UP).toPlainString() : d.toPlainString();
    }

    private static String fmtQty(BigDecimal v) {
        if (v == null) return "0";
        BigDecimal d = v.stripTrailingZeros();
        return d.scale() < 0 ? d.setScale(0, RoundingMode.HALF_UP).toPlainString() : d.toPlainString();
    }

    private static String mdCell(String s) {
        if (s == null) return "";
        return s.replace("|", "\\|").replace("\r\n", " ").replace("\n", " ").trim();
    }

    private static String nonBlank(String primary, String fallback) {
        return (primary != null && !primary.isBlank()) ? primary.trim() : orEmpty(fallback);
    }

    private static String orEmpty(String s) {
        return s == null ? "" : s;
    }

    static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }

    private static void appendMindmapHtml(StringBuilder html, String mindmapMd) {
        String[] palette = {"#2563eb", "#10b981", "#f59e0b", "#ef4444", "#8b5cf6", "#06b6d4"};
        html.append("<h2>方案全景结构图（思维导图大纲）</h2>\n");
        html.append("<div class=\"box\" style=\"background:#ffffff;border:1px solid #e5e7eb;\">\n");
        int branchIdx = -1;
        boolean ulOpen = false;
        for (String rawLine : mindmapMd.replace("\r\n", "\n").split("\n")) {
            String t = rawLine.trim();
            if (t.isEmpty()) continue;
            if (t.startsWith("# ")) {
                if (ulOpen) { html.append("</ul>\n"); ulOpen = false; }
                html.append("<div style=\"font-size:11.5pt;font-weight:bold;color:#001529;margin-bottom:6pt;\">")
                        .append(esc(t.substring(2).trim())).append("</div>\n");
            } else if (t.startsWith("## ")) {
                if (ulOpen) { html.append("</ul>\n"); ulOpen = false; }
                branchIdx++;
                String color = palette[branchIdx % palette.length];
                html.append("<div style=\"margin-top:7pt;padding-left:7pt;border-left:3pt solid ").append(color)
                        .append(";font-weight:bold;color:").append(color).append(";\">")
                        .append(esc(t.substring(3).trim())).append("</div>\n");
                html.append("<ul style=\"margin:3pt 0 6pt 18pt;padding:0;\">\n");
                ulOpen = true;
            } else {
                if (!ulOpen) {
                    html.append("<ul style=\"margin:3pt 0 6pt 18pt;padding:0;\">\n");
                    ulOpen = true;
                }
                String text = t.replaceFirst("^(#{3,6}\\s+|[-*+]\\s+|\\d+\\.\\s+)", "").trim();
                if (!text.isEmpty()) {
                    html.append("<li style=\"margin:2pt 0;\">").append(esc(text)).append("</li>\n");
                }
            }
        }
        if (ulOpen) html.append("</ul>\n");
        html.append("</div>\n");
    }

    private static String escMultiline(String s) {
        return esc(s).replace("\r\n", "\n").replace("\n", "<br>");
    }
}
