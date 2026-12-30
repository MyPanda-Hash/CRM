package com.crm.ai;

import com.crm.entity.Client;
import com.crm.entity.Proposal;
import org.junit.jupiter.api.Test;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.*;

class ProposalPptxExporterTest {

    @Test
    void generatesValidOoxmlPptxArchiveWithAllWellFormedXml() throws Exception {
        Client client = new Client();
        client.setName("鸿源制造 & 科技 <测试>");
        Proposal p = ProposalExporterTest.sampleProposal();
        p.setPptOutlineJson("""
                [
                  {
                    "pageNo": 1,
                    "section": "一、背景洞察",
                    "layout": "CONTENT",
                    "title": "行业趋势与客户现状 <关键>",
                    "subtitle": "以终为始，支撑未来 3 年翻倍增长",
                    "bullets": ["行业竞争加剧，准交率成为核心壁垒", "客户处于扩产期，手工表格难以支撑"],
                    "highlightMetric": "准交率 > 95%",
                    "speakerNotes": "先和老板对齐战略，再引出痛点。"
                  },
                  {
                    "pageNo": 2,
                    "section": "三、关键痛点",
                    "layout": "CONTENT",
                    "title": "三大核心痛点直击经营损耗",
                    "subtitle": "插单混乱 & 报工滞后",
                    "bullets": ["插单全靠口头通知", "现场缺乏 PDA 扫码报工"],
                    "highlightMetric": "损耗降 60%",
                    "speakerNotes": "重点强调经济损失。"
                  }
                ]
                """);

        byte[] pptx = ProposalPptxExporter.toPptx(p, client);
        assertTrue(pptx.length > 2000, "PPTX 字节流不应为空");

        Map<String, byte[]> entries = unzip(pptx);
        assertTrue(entries.containsKey("[Content_Types].xml"));
        assertTrue(entries.containsKey("_rels/.rels"));
        assertTrue(entries.containsKey("ppt/presentation.xml"));
        // 1 cover + 2 outline slides + 1 pricing table slide + 1 schedule table slide = 5 slides
        assertTrue(entries.containsKey("ppt/slides/slide1.xml"));
        assertTrue(entries.containsKey("ppt/slides/slide5.xml"));
        assertFalse(entries.containsKey("ppt/slides/slide6.xml"));

        // Every XML and RELS entry in the zip must be strictly well-formed XML
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        dbf.setNamespaceAware(true);
        DocumentBuilder db = dbf.newDocumentBuilder();
        for (Map.Entry<String, byte[]> e : entries.entrySet()) {
            assertDoesNotThrow(() -> db.parse(new ByteArrayInputStream(e.getValue())),
                    "XML 不合法: " + e.getKey());
        }
    }

    @Test
    void fallsBackToDeterministicSixModuleSlidesWhenOutlineMissing() throws Exception {
        Client client = new Client();
        client.setName("星辰装备");
        Proposal p = ProposalExporterTest.sampleProposal();
        p.setPptOutlineJson(null);

        byte[] pptx = ProposalPptxExporter.toPptx(p, client);
        Map<String, byte[]> entries = unzip(pptx);
        // Should still contain cover + deterministic six-module slides + pricing & schedule tables
        assertTrue(entries.containsKey("ppt/slides/slide1.xml"));
        assertTrue(entries.containsKey("ppt/slides/slide6.xml"));
    }

    private static Map<String, byte[]> unzip(byte[] zipBytes) throws Exception {
        Map<String, byte[]> map = new HashMap<>();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                map.put(entry.getName(), zis.readAllBytes());
            }
        }
        return map;
    }
}
