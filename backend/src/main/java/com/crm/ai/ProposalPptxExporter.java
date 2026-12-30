package com.crm.ai;

import com.crm.entity.Client;
import com.crm.entity.Proposal;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.text.DecimalFormat;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 零第三方依赖的纯 JDK OOXML (.pptx) 汇报演示文稿生成器（16:9 宽屏，12192000 × 6858000 EMU）。
 *
 * 兼容 Microsoft PowerPoint、WPS 演示、Keynote 与 LibreOffice Impress：
 * - 封面页（深蓝商务主题）
 * - 自动根据同步生成的 pptOutlineJson 渲染每一页（含核心要点卡片与高亮指标卡）
 * - 自动附加原生态表格页：软硬件/服务报价汇总页 + PMP 实施排期页（确保价格与排期调整后始终最新）
 */
public final class ProposalPptxExporter {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final long SLIDE_W = 12_192_000L; // 13.333 in (16:9)
    private static final long SLIDE_H = 6_858_000L;  // 7.5 in

    private ProposalPptxExporter() {
    }

    public static byte[] toPptx(Proposal p, Client client) {
        String clientName = client == null ? "客户汇报" : client.getName();
        String title = nonBlank(p.getTitle(), "信息化解决方案与报价");
        String cur = "USD".equalsIgnoreCase(p.getCurrency()) ? "$" : "¥";
        String versionTag = "V" + (p.getVersion() == null ? 1 : p.getVersion());
        String footer = clientName + "  |  " + title + " (" + versionTag + ")  |  PMP 项目管理规范";

        List<String> slideXmls = new ArrayList<>();

        // 1) 封面页
        slideXmls.add(buildCoverSlide(title, clientName, versionTag, cur, p));

        // 2) 大纲正文页（优先使用 pptOutlineJson，没有时自动从六大模块确定性构造）
        List<SlideData> contentSlides = extractContentSlides(p, clientName, cur);
        int totalPages = 1 + contentSlides.size() + 2; // 封面 + 正文 + 报价汇总表页 + 排期表页
        int pageNo = 2;
        for (SlideData sd : contentSlides) {
            slideXmls.add(buildContentSlide(sd, pageNo++, totalPages, footer));
        }

        // 3) 原生报价明细汇总表页（始终与最新调价后的报价同步）
        slideXmls.add(buildPricingTableSlide(p, cur, pageNo++, totalPages, footer));

        // 4) 原生实施排期表页
        slideXmls.add(buildScheduleTableSlide(p, pageNo, totalPages, footer));

        try {
            return packPptx(slideXmls);
        } catch (IOException e) {
            throw new IllegalStateException("生成 PPTX 失败: " + e.getMessage(), e);
        }
    }

    private record SlideData(String section, String title, String subtitle,
                             List<String> bullets, String highlightMetric) {
    }

    private static List<SlideData> extractContentSlides(Proposal p, String clientName, String cur) {
        List<SlideData> list = new ArrayList<>();
        JsonNode arr = parseArray(p.getPptOutlineJson());
        if (arr.isArray() && !arr.isEmpty()) {
            for (JsonNode n : arr) {
                if (!n.isObject()) continue;
                String layout = n.path("layout").asText("").trim().toUpperCase();
                if ("COVER".equals(layout)) continue; // 封面页由专用深蓝封面渲染
                String title = n.path("title").asText("").trim();
                if (title.isEmpty()) continue;
                List<String> bullets = new ArrayList<>();
                if (n.path("bullets").isArray()) {
                    for (JsonNode b : n.path("bullets")) {
                        String bt = b.asText("").trim();
                        if (!bt.isEmpty()) bullets.add(bt);
                    }
                }
                list.add(new SlideData(
                        n.path("section").asText("方案汇报").trim(),
                        title,
                        n.path("subtitle").asText("").trim(),
                        bullets,
                        n.path("highlightMetric").asText("").trim()
                ));
            }
        }
        if (!list.isEmpty()) return list;

        // 兜底：当方案尚未生成 pptOutlineJson 时，从六大模块确定性构造清晰汇报页
        JsonNode sec = parseObject(p.getSectionsJson());
        JsonNode ch1 = sec.path("ch1_background");
        list.add(new SlideData("一、背景洞察", "客户背景与行业趋势", clientName + " 数字化升级动因",
                nonEmptyBullets(
                        prefix("行业趋势：", ch1.path("industryBackground").asText("")),
                        prefix("客户现状：", nonBlank(ch1.path("clientBackground").asText(""), p.getBackground()))
                ), "PMP 规范"));

        JsonNode ch2 = sec.path("ch2_business_model");
        if (ch2.isObject() && !ch2.isEmpty()) {
            list.add(new SlideData("二、经营模型", "业务经营模型与未来战略匹配", "以终为始 · 匹配未来目标与价值理解",
                    nonEmptyBullets(
                            prefix("现状模型：", ch2.path("currentModel").asText("")),
                            prefix("未来战略：", ch2.path("futureStrategy").asText("")),
                            prefix("战略匹配：", ch2.path("targetAlignment").asText("")),
                            prefix("价值理解：", ch2.path("valueUnderstanding").asText(""))
                    ), "价值驱动"));
        }

        JsonNode ch3 = sec.path("ch3_requirements");
        List<String> painBullets = new ArrayList<>();
        if (ch3.path("keyPainPoints").isArray()) {
            for (JsonNode kp : ch3.path("keyPainPoints")) {
                String line = kp.path("title").asText("") + "：" + kp.path("problem").asText("");
                if (!line.equals("：")) painBullets.add(cut(line, 90));
            }
        }
        if (!painBullets.isEmpty()) {
            list.add(new SlideData("三、关键痛点", "核心痛点梳理与业务影响 ☆", "直击最影响成本、效率与交付的卡点",
                    painBullets, painBullets.size() + " 大关键痛点"));
        }

        JsonNode ch4 = sec.path("ch4_roadmap");
        List<String> roadBullets = new ArrayList<>();
        if (ch4.path("phases").isArray()) {
            for (JsonNode ph : ch4.path("phases")) {
                roadBullets.add(ph.path("phase").asText("") + " " + ph.path("name").asText("")
                        + "（" + ph.path("budgetEstimate").asText("预算待定") + "）："
                        + cut(ph.path("businessOutcome").asText(ph.path("scope").asText("")), 70));
            }
        }
        if (!roadBullets.isEmpty()) {
            list.add(new SlideData("四、分期规划", "分期建设路线与持续经营产出", "小步快跑、滚动见效、控制投入风险",
                    roadBullets, roadBullets.size() + " 期演进"));
        }

        JsonNode ch5 = sec.path("ch5_solution_client");
        if (ch5.isObject() && !ch5.isEmpty()) {
            List<String> solBullets = new ArrayList<>();
            if (!ch5.path("overview").asText("").isBlank()) solBullets.add("总体架构：" + cut(ch5.path("overview").asText(""), 85));
            if (ch5.path("softwareModules").isArray()) {
                for (JsonNode m : ch5.path("softwareModules")) {
                    if (solBullets.size() >= 6) break;
                    solBullets.add("软件 · " + m.path("moduleName").asText("") + "：" + cut(m.path("capabilities").asText(""), 65));
                }
            }
            if (ch5.path("hardwarePlan").isArray() && !ch5.path("hardwarePlan").isEmpty()) {
                solBullets.add("硬件集成：涵盖 " + ch5.path("hardwarePlan").size() + " 类现场外设与设备对接");
            }
            list.add(new SlideData("五、方案说明", "软硬件解决方案框架", "明确模块能力、硬件集成与验收边界",
                    solBullets, "软硬协同"));
        }

        list.add(new SlideData("六、商务汇总", "投资总览与付款建议", "软件 / 硬件 / 服务分列透明计价",
                nonEmptyBullets(
                        "软件定制开发：" + cur + fmtMoney(p.getSoftwareSubtotal()),
                        "硬件设备集成：" + cur + fmtMoney(p.getHardwareSubtotal()),
                        "实施部署服务：" + cur + fmtMoney(p.getServiceSubtotal()),
                        "最终含税总报价：" + cur + fmtMoney(p.getTotalAmount()) + "（预估 " + fmtDays(p.getTotalDays()) + " 人日）",
                        prefix("付款节奏：", p.getPaymentTerms())
                ), cur + fmtMoney(p.getTotalAmount())));
        return list;
    }

    private static String buildCoverSlide(String title, String clientName, String versionTag, String cur, Proposal p) {
        String date = LocalDate.now().toString();
        StringBuilder sp = new StringBuilder();
        // 左侧蓝色竖条
        sp.append(rectShape(2, "Accent", 0, 0, 220_000, SLIDE_H, "1677FF", null));
        // 顶部标签
        sp.append(textBox(3, "Badge", 780_000, 1_150_000, 5_500_000, 420_000,
                List.of("PMP 项目管理体系规范  ·  客户交流版  ·  " + versionTag),
                1300, true, "69B1FF", null, null));
        // 主标题
        sp.append(textBox(4, "Title", 780_000, 1_750_000, 10_600_000, 1_500_000,
                List.of(cut(title, 48)),
                3200, true, "FFFFFF", null, null));
        // 客户名称
        sp.append(textBox(5, "Client", 780_000, 3_350_000, 9_500_000, 620_000,
                List.of("汇报对象：" + clientName + "    |    日期：" + date),
                1600, false, "BFDBFE", null, null));
        // 底部三张 KPI 概览卡
        long cardY = 4_750_000;
        long cardW = 3_300_000;
        long cardH = 1_250_000;
        sp.append(kpiCard(6, 780_000, cardY, cardW, cardH, "软硬件与服务总报价（含税）", cur + fmtMoney(p.getTotalAmount()), "1677FF"));
        sp.append(kpiCard(8, 4_330_000, cardY, cardW, cardH, "预估核心实施工期", fmtDays(p.getTotalDays()) + " 人日", "13C2C2"));
        sp.append(kpiCard(10, 7_880_000, cardY, cardW, cardH, "方案方法论", "六大模块 · 价值导向", "52C41A"));

        return wrapSlide("001529", sp.toString());
    }

    private static String buildContentSlide(SlideData sd, int pageNo, int totalPages, String footer) {
        StringBuilder sp = new StringBuilder();
        // 顶部深蓝标题栏
        sp.append(rectShape(2, "HeaderBg", 0, 0, SLIDE_W, 960_000, "001529", null));
        sp.append(rectShape(3, "HeaderLine", 0, 960_000, SLIDE_W, 45_000, "1677FF", null));
        sp.append(textBox(4, "SecTag", 520_000, 120_000, 4_000_000, 260_000,
                List.of(cut(sd.section(), 24)), 1050, true, "69B1FF", null, null));
        sp.append(textBox(5, "SlideTitle", 520_000, 360_000, 9_800_000, 500_000,
                List.of(cut(sd.title(), 42)), 2000, true, "FFFFFF", null, null));
        sp.append(textBox(6, "PageNo", 10_600_000, 340_000, 1_100_000, 360_000,
                List.of(String.format("%02d / %02d", pageNo, totalPages)), 1100, true, "91CAFF", null, "r"));

        // 副标题摘要条
        long contentTop = 1_220_000;
        if (!sd.subtitle().isBlank()) {
            sp.append(rectShape(7, "SubBg", 520_000, 1_180_000, 11_152_000, 520_000, "E6F4FF", "91CAFF"));
            sp.append(textBox(8, "SubTxt", 680_000, 1_260_000, 10_800_000, 380_000,
                    List.of(cut(sd.subtitle(), 72)), 1250, true, "0958D9", null, null));
            contentTop = 1_880_000;
        }

        boolean hasMetric = !sd.highlightMetric().isBlank();
        long mainW = hasMetric ? 7_750_000 : 11_152_000;
        long mainH = 6_250_000 - contentTop;

        // 主要点卡片
        sp.append(rectShape(9, "BodyCard", 520_000, contentTop, mainW, mainH, "FFFFFF", "D9D9D9"));
        List<String> lines = new ArrayList<>();
        int maxBullets = Math.min(sd.bullets().size(), 7);
        for (int i = 0; i < maxBullets; i++) {
            lines.add("▪  " + cut(sd.bullets().get(i), 110));
        }
        if (lines.isEmpty()) lines.add("（待补充本页核心要点）");
        sp.append(textBox(10, "Bullets", 720_000, contentTop + 200_000, mainW - 400_000, mainH - 360_000,
                lines, 1350, false, "1F2329", null, null));

        // 右侧高亮指标卡片
        if (hasMetric) {
            long mx = 520_000 + mainW + 260_000;
            long mw = 11_152_000 - mainW - 260_000;
            sp.append(rectShape(11, "MetricCard", mx, contentTop, mw, 2_250_000, "001529", "1677FF"));
            sp.append(rectShape(12, "MetricTop", mx, contentTop, mw, 80_000, "1677FF", null));
            sp.append(textBox(13, "MetricLbl", mx + 200_000, contentTop + 260_000, mw - 400_000, 320_000,
                    List.of("核心亮点 / 经营目标"), 1100, true, "91CAFF", null, null));
            sp.append(textBox(14, "MetricVal", mx + 200_000, contentTop + 680_000, mw - 400_000, 1_300_000,
                    List.of(cut(sd.highlightMetric(), 38)), 2000, true, "FFFFFF", null, null));
        }

        // 底部页脚
        sp.append(textBox(15, "Footer", 520_000, 6_420_000, 11_152_000, 300_000,
                List.of(cut(footer, 95)), 900, false, "8C8C8C", null, null));

        return wrapSlide("F5F7FA", sp.toString());
    }

    private static String buildPricingTableSlide(Proposal p, String cur, int pageNo, int totalPages, String footer) {
        StringBuilder sp = new StringBuilder();
        sp.append(rectShape(2, "HeaderBg", 0, 0, SLIDE_W, 960_000, "001529", null));
        sp.append(rectShape(3, "HeaderLine", 0, 960_000, SLIDE_W, 45_000, "1677FF", null));
        sp.append(textBox(4, "SecTag", 520_000, 120_000, 4_000_000, 260_000,
                List.of("六、商务报价"), 1050, true, "69B1FF", null, null));
        sp.append(textBox(5, "SlideTitle", 520_000, 360_000, 9_800_000, 500_000,
                List.of("收费项报价明细（软硬件与服务分列）"), 2000, true, "FFFFFF", null, null));
        sp.append(textBox(6, "PageNo", 10_600_000, 340_000, 1_100_000, 360_000,
                List.of(String.format("%02d / %02d", pageNo, totalPages)), 1100, true, "91CAFF", null, "r"));

        // 顶部分类汇总条
        String sumLine = "软件开发 " + cur + fmtMoney(p.getSoftwareSubtotal())
                + "   |   硬件集成 " + cur + fmtMoney(p.getHardwareSubtotal())
                + "   |   实施服务 " + cur + fmtMoney(p.getServiceSubtotal())
                + "   |   最终含税总报价：" + cur + fmtMoney(p.getTotalAmount());
        sp.append(rectShape(7, "SumBar", 520_000, 1_150_000, 11_152_000, 480_000, "E6F4FF", "91CAFF"));
        sp.append(textBox(8, "SumTxt", 680_000, 1_230_000, 10_850_000, 340_000,
                List.of(sumLine), 1150, true, "0958D9", null, null));

        // 表格行（最多展示前 9 条，超出自动汇总其余项）
        JsonNode items = parseArray(p.getPricingItemsJson());
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[]{"费用大类", "对应问题点", "收费项名称", "数量", "最终报价(" + cur + ")"});
        int limit = Math.min(items.size(), 9);
        for (int i = 0; i < limit; i++) {
            JsonNode it = items.get(i);
            rows.add(new String[]{
                    ProposalPricing.costTypeLabel(it.path("costType").asText("SOFTWARE")),
                    cut(it.path("problemPoint").asText(""), 26),
                    cut(it.path("itemName").asText(""), 26),
                    fmtQty(it.path("quantity").decimalValue()) + " " + it.path("unit").asText("人日"),
                    fmtMoney(it.path("finalAmount").decimalValue())
            });
        }
        if (items.size() > limit) {
            rows.add(new String[]{"其他", "其余 " + (items.size() - limit) + " 项", "详见完整 Word/PDF 报价明细表", "—", "—"});
        }
        long[] colW = {1_850_000, 3_050_000, 3_250_000, 1_300_000, 1_702_000};
        sp.append(tableShape(9, "PricingTbl", 520_000, 1_780_000, 11_152_000, 4_420_000, colW, rows));

        sp.append(textBox(10, "Footer", 520_000, 6_420_000, 11_152_000, 300_000,
                List.of(cut(footer, 95)), 900, false, "8C8C8C", null, null));
        return wrapSlide("F5F7FA", sp.toString());
    }

    private static String buildScheduleTableSlide(Proposal p, int pageNo, int totalPages, String footer) {
        StringBuilder sp = new StringBuilder();
        sp.append(rectShape(2, "HeaderBg", 0, 0, SLIDE_W, 960_000, "001529", null));
        sp.append(rectShape(3, "HeaderLine", 0, 960_000, SLIDE_W, 45_000, "1677FF", null));
        sp.append(textBox(4, "SecTag", 520_000, 120_000, 4_000_000, 260_000,
                List.of("六、实施时间安排"), 1050, true, "69B1FF", null, null));
        sp.append(textBox(5, "SlideTitle", 520_000, 360_000, 9_800_000, 500_000,
                List.of("PMP 项目实施里程碑与交付排期"), 2000, true, "FFFFFF", null, null));
        sp.append(textBox(6, "PageNo", 10_600_000, 340_000, 1_100_000, 360_000,
                List.of(String.format("%02d / %02d", pageNo, totalPages)), 1100, true, "91CAFF", null, "r"));

        JsonNode sched = parseArray(p.getScheduleJson());
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[]{"阶段", "任务内容", "周期", "工期(天)", "核心交付物", "责任方"});
        int limit = Math.min(sched.size(), 8);
        for (int i = 0; i < limit; i++) {
            JsonNode s = sched.get(i);
            rows.add(new String[]{
                    cut(s.path("phase").asText(""), 14),
                    cut(s.path("name").asText(""), 22),
                    cut(s.path("period").asText(""), 18),
                    fmtQty(s.path("durationDays").decimalValue()),
                    cut(s.path("deliverables").asText(""), 36),
                    cut(s.path("owner").asText(""), 12)
            });
        }
        if (rows.size() == 1) {
            rows.add(new String[]{"阶段一", "需求蓝图与实施交付", "待排期", "—", "方案确认与系统上线", "双方"});
        }
        long[] colW = {1_250_000, 2_200_000, 1_650_000, 950_000, 3_802_000, 1_300_000};
        sp.append(tableShape(7, "ScheduleTbl", 520_000, 1_260_000, 11_152_000, 4_250_000, colW, rows));

        // 底部注意事项精要提示
        JsonNode notes = parseArray(p.getNotesJson());
        StringBuilder noteHint = new StringBuilder("关键协同与注意事项：");
        int shown = 0;
        for (JsonNode n : notes) {
            if (shown >= 2) break;
            String t = n.path("title").asText("").trim();
            if (!t.isEmpty()) {
                if (shown > 0) noteHint.append("  |  ");
                noteHint.append(t);
                shown++;
            }
        }
        if (shown == 0) noteHint.append("遵循 PMP 阶段签字确认机制与范围变更管控。");
        sp.append(rectShape(8, "NoteBar", 520_000, 5_680_000, 11_152_000, 540_000, "FFFBE6", "FFE58F"));
        sp.append(textBox(9, "NoteTxt", 680_000, 5_780_000, 10_800_000, 360_000,
                List.of(cut(noteHint.toString(), 96)), 1050, false, "AD6800", null, null));

        sp.append(textBox(10, "Footer", 520_000, 6_420_000, 11_152_000, 300_000,
                List.of(cut(footer, 95)), 900, false, "8C8C8C", null, null));
        return wrapSlide("F5F7FA", sp.toString());
    }

    private static String kpiCard(int baseId, long x, long y, long w, long h, String label, String value, String accentHex) {
        return rectShape(baseId, "KpiBg" + baseId, x, y, w, h, "0A2540", accentHex)
                + textBox(baseId + 1, "KpiTxt" + baseId, x + 180_000, y + 180_000, w - 360_000, h - 280_000,
                List.of(label, value), 1500, true, "FFFFFF", "91CAFF", null);
    }

    private static String wrapSlide(String bgHex, String shapesXml) {
        return """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <p:sld xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
                       xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
                       xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
                  <p:cSld>
                    <p:bg><p:bgPr><a:solidFill><a:srgbClr val="%s"/></a:solidFill><a:effectLst/></p:bgPr></p:bg>
                    <p:spTree>
                      <p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
                      <p:grpSpPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="0" cy="0"/><a:chOff x="0" y="0"/><a:chExt cx="0" cy="0"/></a:xfrm></p:grpSpPr>
                      %s
                    </p:spTree>
                  </p:cSld>
                  <p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr>
                </p:sld>
                """.formatted(bgHex, shapesXml);
    }

    private static String rectShape(int id, String name, long x, long y, long cx, long cy, String fillHex, String borderHex) {
        String ln = borderHex == null
                ? "<a:ln><a:noFill/></a:ln>"
                : "<a:ln w=\"12700\"><a:solidFill><a:srgbClr val=\"" + borderHex + "\"/></a:solidFill></a:ln>";
        return """
                <p:sp>
                  <p:nvSpPr><p:cNvPr id="%d" name="%s"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr>
                  <p:spPr>
                    <a:xfrm><a:off x="%d" y="%d"/><a:ext cx="%d" cy="%d"/></a:xfrm>
                    <a:prstGeom prst="rect"><a:avLst/></a:prstGeom>
                    <a:solidFill><a:srgbClr val="%s"/></a:solidFill>
                    %s
                  </p:spPr>
                </p:sp>
                """.formatted(id, xmlEsc(name), x, y, cx, cy, fillHex, ln);
    }

    private static String textBox(int id, String name, long x, long y, long cx, long cy,
                                  List<String> paragraphs, int fontSize, boolean bold,
                                  String colorHex, String firstLineColorHex, String align) {
        StringBuilder ps = new StringBuilder();
        for (int i = 0; i < paragraphs.size(); i++) {
            String txt = paragraphs.get(i);
            String clr = (i == 0 && firstLineColorHex != null) ? firstLineColorHex : colorHex;
            int sz = (i == 0 && firstLineColorHex != null) ? 1050 : fontSize;
            String algnAttr = align == null ? "" : " algn=\"" + align + "\"";
            ps.append("<a:p><a:pPr").append(algnAttr)
                    .append("><a:spcAft><a:spcPts val=\"600\"/></a:spcAft></a:pPr>")
                    .append("<a:r><a:rPr lang=\"zh-CN\" sz=\"").append(sz).append("\"")
                    .append(bold ? " b=\"1\"" : "")
                    .append(" dirty=\"0\"><a:solidFill><a:srgbClr val=\"").append(clr)
                    .append("\"/></a:solidFill><a:ea typeface=\"Microsoft YaHei\"/><a:latin typeface=\"Calibri\"/></a:rPr>")
                    .append("<a:t>").append(xmlEsc(txt)).append("</a:t></a:r></a:p>");
        }
        return """
                <p:sp>
                  <p:nvSpPr><p:cNvPr id="%d" name="%s"/><p:cNvSpPr txBox="1"/><p:nvPr/></p:nvSpPr>
                  <p:spPr>
                    <a:xfrm><a:off x="%d" y="%d"/><a:ext cx="%d" cy="%d"/></a:xfrm>
                    <a:prstGeom prst="rect"><a:avLst/></a:prstGeom>
                    <a:noFill/>
                  </p:spPr>
                  <p:txBody>
                    <a:bodyPr wrap="square" lIns="45720" tIns="22860" rIns="45720" bIns="22860"/>
                    <a:lstStyle/>
                    %s
                  </p:txBody>
                </p:sp>
                """.formatted(id, xmlEsc(name), x, y, cx, cy, ps);
    }

    private static String tableShape(int id, String name, long x, long y, long cx, long cy,
                                     long[] colWidths, List<String[]> rows) {
        StringBuilder grid = new StringBuilder();
        for (long cw : colWidths) {
            grid.append("<a:gridCol w=\"").append(cw).append("\"/>");
        }
        long rowH = Math.max(360_000L, cy / Math.max(1, rows.size()));
        StringBuilder trs = new StringBuilder();
        for (int r = 0; r < rows.size(); r++) {
            boolean header = (r == 0);
            String fill = header ? "001529" : (r % 2 == 0 ? "F5F7FA" : "FFFFFF");
            String txtClr = header ? "FFFFFF" : "1F2329";
            trs.append("<a:tr h=\"").append(header ? 430_000L : rowH).append("\">");
            String[] cols = rows.get(r);
            for (int c = 0; c < colWidths.length; c++) {
                String cell = c < cols.length ? cols[c] : "";
                trs.append("<a:tc><a:txBody><a:bodyPr/><a:lstStyle/><a:p><a:r>")
                        .append("<a:rPr lang=\"zh-CN\" sz=\"").append(header ? 1050 : 950).append("\"")
                        .append(header ? " b=\"1\"" : "")
                        .append(" dirty=\"0\"><a:solidFill><a:srgbClr val=\"").append(txtClr)
                        .append("\"/></a:solidFill><a:ea typeface=\"Microsoft YaHei\"/></a:rPr>")
                        .append("<a:t>").append(xmlEsc(cell)).append("</a:t></a:r></a:p></a:txBody>")
                        .append("<a:tcPr marL=\"72000\" marR=\"72000\" marT=\"45000\" marB=\"45000\" anchor=\"ctr\">")
                        .append("<a:lnL w=\"6350\"><a:solidFill><a:srgbClr val=\"D9D9D9\"/></a:solidFill></a:lnL>")
                        .append("<a:lnR w=\"6350\"><a:solidFill><a:srgbClr val=\"D9D9D9\"/></a:solidFill></a:lnR>")
                        .append("<a:lnT w=\"6350\"><a:solidFill><a:srgbClr val=\"D9D9D9\"/></a:solidFill></a:lnT>")
                        .append("<a:lnB w=\"6350\"><a:solidFill><a:srgbClr val=\"D9D9D9\"/></a:solidFill></a:lnB>")
                        .append("<a:solidFill><a:srgbClr val=\"").append(fill).append("\"/></a:solidFill>")
                        .append("</a:tcPr></a:tc>");
            }
            trs.append("</a:tr>");
        }
        return """
                <p:graphicFrame>
                  <p:nvGraphicFramePr>
                    <p:cNvPr id="%d" name="%s"/>
                    <p:cNvGraphicFramePr><a:graphicFrameLocks noGrp="1"/></p:cNvGraphicFramePr>
                    <p:nvPr/>
                  </p:nvGraphicFramePr>
                  <p:xfrm><a:off x="%d" y="%d"/><a:ext cx="%d" cy="%d"/></p:xfrm>
                  <a:graphic>
                    <a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/table">
                      <a:tbl>
                        <a:tblPr firstRow="1" bandRow="1"/>
                        <a:tblGrid>%s</a:tblGrid>
                        %s
                      </a:tbl>
                    </a:graphicData>
                  </a:graphic>
                </p:graphicFrame>
                """.formatted(id, xmlEsc(name), x, y, cx, cy, grid, trs);
    }

    private static byte[] packPptx(List<String> slideXmls) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            writeEntry(zos, "[Content_Types].xml", contentTypesXml(slideXmls.size()));
            writeEntry(zos, "_rels/.rels", rootRelsXml());
            writeEntry(zos, "ppt/presentation.xml", presentationXml(slideXmls.size()));
            writeEntry(zos, "ppt/_rels/presentation.xml.rels", presentationRelsXml(slideXmls.size()));
            writeEntry(zos, "ppt/slideMasters/slideMaster1.xml", slideMasterXml());
            writeEntry(zos, "ppt/slideMasters/_rels/slideMaster1.xml.rels", slideMasterRelsXml());
            writeEntry(zos, "ppt/slideLayouts/slideLayout1.xml", slideLayoutXml());
            writeEntry(zos, "ppt/slideLayouts/_rels/slideLayout1.xml.rels", slideLayoutRelsXml());
            writeEntry(zos, "ppt/theme/theme1.xml", themeXml());
            writeEntry(zos, "ppt/presProps.xml", presPropsXml());
            writeEntry(zos, "ppt/viewProps.xml", viewPropsXml());
            writeEntry(zos, "ppt/tableStyles.xml", tableStylesXml());

            for (int i = 0; i < slideXmls.size(); i++) {
                int idx = i + 1;
                writeEntry(zos, "ppt/slides/slide" + idx + ".xml", slideXmls.get(i));
                writeEntry(zos, "ppt/slides/_rels/slide" + idx + ".xml.rels", slideRelsXml());
            }
        }
        return baos.toByteArray();
    }

    private static void writeEntry(ZipOutputStream zos, String path, String content) throws IOException {
        zos.putNextEntry(new ZipEntry(path));
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }

    private static String contentTypesXml(int slideCount) {
        StringBuilder slides = new StringBuilder();
        for (int i = 1; i <= slideCount; i++) {
            slides.append("  <Override PartName=\"/ppt/slides/slide").append(i)
                    .append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slide+xml\"/>\n");
        }
        return """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                  <Default Extension="xml" ContentType="application/xml"/>
                  <Override PartName="/ppt/presentation.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml"/>
                  <Override PartName="/ppt/slideMasters/slideMaster1.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slideMaster+xml"/>
                  <Override PartName="/ppt/slideLayouts/slideLayout1.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slideLayout+xml"/>
                  <Override PartName="/ppt/theme/theme1.xml" ContentType="application/vnd.openxmlformats-officedocument.theme+xml"/>
                  <Override PartName="/ppt/presProps.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.presProps+xml"/>
                  <Override PartName="/ppt/viewProps.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.viewProps+xml"/>
                  <Override PartName="/ppt/tableStyles.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.tableStyles+xml"/>
                %s</Types>
                """.formatted(slides);
    }

    private static String rootRelsXml() {
        return """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="ppt/presentation.xml"/>
                </Relationships>
                """;
    }

    private static String presentationXml(int slideCount) {
        StringBuilder sldIds = new StringBuilder();
        for (int i = 1; i <= slideCount; i++) {
            sldIds.append("    <p:sldId id=\"").append(255 + i).append("\" r:id=\"rId").append(i + 4).append("\"/>\n");
        }
        return """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <p:presentation xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
                                xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
                                xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
                  <p:sldMasterIdLst><p:sldMasterId id="2147483648" r:id="rId1"/></p:sldMasterIdLst>
                  <p:sldIdLst>
                %s  </p:sldIdLst>
                  <p:sldSz cx="%d" cy="%d"/>
                  <p:notesSz cx="6858000" cy="9144000"/>
                </p:presentation>
                """.formatted(sldIds, SLIDE_W, SLIDE_H);
    }

    private static String presentationRelsXml(int slideCount) {
        StringBuilder rels = new StringBuilder();
        rels.append("  <Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster\" Target=\"slideMasters/slideMaster1.xml\"/>\n")
                .append("  <Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/presProps\" Target=\"presProps.xml\"/>\n")
                .append("  <Relationship Id=\"rId3\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/viewProps\" Target=\"viewProps.xml\"/>\n")
                .append("  <Relationship Id=\"rId4\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/tableStyles\" Target=\"tableStyles.xml\"/>\n");
        for (int i = 1; i <= slideCount; i++) {
            rels.append("  <Relationship Id=\"rId").append(i + 4)
                    .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide\" Target=\"slides/slide")
                    .append(i).append(".xml\"/>\n");
        }
        return """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                %s</Relationships>
                """.formatted(rels);
    }

    private static String slideMasterXml() {
        return """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <p:sldMaster xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
                             xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
                             xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
                  <p:cSld>
                    <p:bg><p:bgPr><a:solidFill><a:srgbClr val="FFFFFF"/></a:solidFill><a:effectLst/></p:bgPr></p:bg>
                    <p:spTree>
                      <p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
                      <p:grpSpPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="0" cy="0"/><a:chOff x="0" y="0"/><a:chExt cx="0" cy="0"/></a:xfrm></p:grpSpPr>
                    </p:spTree>
                  </p:cSld>
                  <p:clrMap bg1="lt1" tx1="dk1" bg2="lt2" tx2="dk2" accent1="accent1" accent2="accent2" accent3="accent3" accent4="accent4" accent5="accent5" accent6="accent6" hlink="hlink" folHlink="folHlink"/>
                  <p:sldLayoutIdLst><p:sldLayoutId id="2147483649" r:id="rId1"/></p:sldLayoutIdLst>
                </p:sldMaster>
                """;
    }

    private static String slideMasterRelsXml() {
        return """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/>
                  <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/theme" Target="../theme/theme1.xml"/>
                </Relationships>
                """;
    }

    private static String slideLayoutXml() {
        return """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <p:sldLayout xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
                             xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
                             xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" type="blank" preserve="1">
                  <p:cSld name="Blank">
                    <p:spTree>
                      <p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
                      <p:grpSpPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="0" cy="0"/><a:chOff x="0" y="0"/><a:chExt cx="0" cy="0"/></a:xfrm></p:grpSpPr>
                    </p:spTree>
                  </p:cSld>
                  <p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr>
                </p:sldLayout>
                """;
    }

    private static String slideLayoutRelsXml() {
        return """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster" Target="../slideMasters/slideMaster1.xml"/>
                </Relationships>
                """;
    }

    private static String slideRelsXml() {
        return """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/>
                </Relationships>
                """;
    }

    private static String themeXml() {
        return """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <a:theme xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" name="PandaCrmTheme">
                  <a:themeElements>
                    <a:clrScheme name="Panda">
                      <a:dk1><a:srgbClr val="1F2329"/></a:dk1>
                      <a:lt1><a:srgbClr val="FFFFFF"/></a:lt1>
                      <a:dk2><a:srgbClr val="001529"/></a:dk2>
                      <a:lt2><a:srgbClr val="F5F7FA"/></a:lt2>
                      <a:accent1><a:srgbClr val="1677FF"/></a:accent1>
                      <a:accent2><a:srgbClr val="13C2C2"/></a:accent2>
                      <a:accent3><a:srgbClr val="52C41A"/></a:accent3>
                      <a:accent4><a:srgbClr val="FAAD14"/></a:accent4>
                      <a:accent5><a:srgbClr val="722ED1"/></a:accent5>
                      <a:accent6><a:srgbClr val="EB2F96"/></a:accent6>
                      <a:hlink><a:srgbClr val="1677FF"/></a:hlink>
                      <a:folHlink><a:srgbClr val="0958D9"/></a:folHlink>
                    </a:clrScheme>
                    <a:fontScheme name="PandaFont">
                      <a:majorFont><a:latin typeface="Calibri"/><a:ea typeface="Microsoft YaHei"/><a:cs typeface=""/></a:majorFont>
                      <a:minorFont><a:latin typeface="Calibri"/><a:ea typeface="Microsoft YaHei"/><a:cs typeface=""/></a:minorFont>
                    </a:fontScheme>
                    <a:fmtScheme name="PandaFmt">
                      <a:fillStyleLst><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:fillStyleLst>
                      <a:lnStyleLst><a:ln w="9525"><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:ln></a:lnStyleLst>
                      <a:effectStyleLst><a:effectStyle><a:effectLst/></a:effectStyle></a:effectStyleLst>
                      <a:bgFillStyleLst><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:bgFillStyleLst>
                    </a:fmtScheme>
                  </a:themeElements>
                </a:theme>
                """;
    }

    private static String presPropsXml() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<p:presentationPr xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\"/>";
    }

    private static String viewPropsXml() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<p:viewPr xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\"/>";
    }

    private static String tableStylesXml() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<a:tblStyleLst xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" def=\"{5C22544A-7EE6-4342-B048-85BDC9FD1C3A}\"/>";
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

    private static List<String> nonEmptyBullets(String... items) {
        List<String> out = new ArrayList<>();
        for (String s : items) {
            if (s != null && !s.isBlank()) out.add(s.trim());
        }
        return out;
    }

    private static String prefix(String p, String s) {
        if (s == null || s.isBlank()) return "";
        return p + cut(s.replaceAll("\\s+", " ").trim(), 95);
    }

    private static String fmtMoney(BigDecimal v) {
        DecimalFormat df = new DecimalFormat("#,##0.00");
        return df.format((v == null ? BigDecimal.ZERO : v).setScale(2, RoundingMode.HALF_UP));
    }

    private static String fmtDays(BigDecimal v) {
        BigDecimal d = (v == null ? BigDecimal.ZERO : v).setScale(1, RoundingMode.HALF_UP).stripTrailingZeros();
        return d.scale() < 0 ? d.setScale(0, RoundingMode.HALF_UP).toPlainString() : d.toPlainString();
    }

    private static String fmtQty(BigDecimal v) {
        if (v == null) return "0";
        BigDecimal d = v.stripTrailingZeros();
        return d.scale() < 0 ? d.setScale(0, RoundingMode.HALF_UP).toPlainString() : d.toPlainString();
    }

    private static String nonBlank(String a, String b) {
        if (a != null && !a.isBlank()) return a.trim();
        return b == null ? "" : b.trim();
    }

    private static String cut(String s, int max) {
        if (s == null) return "";
        String t = s.trim();
        return t.length() <= max ? t : t.substring(0, max) + "…";
    }

    static String xmlEsc(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x20 && c != '\t' && c != '\n' && c != '\r') continue;
            switch (c) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '"' -> sb.append("&quot;");
                case '\'' -> sb.append("&apos;");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }
}
