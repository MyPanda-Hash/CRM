package com.crm.ai;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class TextFileExtractorTest {

    @Test
    void extractsUtf8AndBomText() {
        byte[] bom = new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
        byte[] body = "客户需求：排程自动计算".getBytes(StandardCharsets.UTF_8);
        byte[] combined = new byte[bom.length + body.length];
        System.arraycopy(bom, 0, combined, 0, bom.length);
        System.arraycopy(body, 0, combined, bom.length, body.length);

        assertEquals("客户需求：排程自动计算", TextFileExtractor.extract(combined, "notes.txt"));
    }

    @Test
    void fallsBackToGb18030ForWindowsExports() {
        byte[] gbk = "现场调研：扫码报工与库存对账".getBytes(Charset.forName("GB18030"));
        assertEquals("现场调研：扫码报工与库存对账", TextFileExtractor.extract(gbk, "record.csv"));
    }

    @Test
    void extractsDocxParagraphs() throws Exception {
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                  <w:body>
                    <w:p><w:r><w:t>一、报价流程痛点</w:t></w:r></w:p>
                    <w:p><w:r><w:t>当前依靠 Excel 手工核算，易出错。</w:t></w:r></w:p>
                  </w:body>
                </w:document>
                """;
        byte[] docx = buildZip("word/document.xml", xml.getBytes(StandardCharsets.UTF_8));
        String out = TextFileExtractor.extract(docx, "meeting.docx");
        assertNotNull(out);
        assertTrue(out.contains("一、报价流程痛点"), out);
        assertTrue(out.contains("Excel 手工核算"), out);
    }

    @Test
    void rejectsXxeInsideDocxSafely() throws Exception {
        String xxe = """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE foo [ <!ENTITY xxe SYSTEM "file:///etc/passwd"> ]>
                <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                  <w:body><w:p><w:r><w:t>&xxe;</w:t></w:r></w:p></w:body>
                </w:document>
                """;
        byte[] docx = buildZip("word/document.xml", xxe.getBytes(StandardCharsets.UTF_8));
        assertNull(TextFileExtractor.extract(docx, "bad.docx"));
    }

    @Test
    void unsupportedBinaryReturnsNull() {
        assertNull(TextFileExtractor.extract(new byte[]{1, 2, 3, 4}, "scan.pdf"));
    }

    private static byte[] buildZip(String entryName, byte[] data) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            zos.putNextEntry(new ZipEntry(entryName));
            zos.write(data);
            zos.closeEntry();
        }
        return baos.toByteArray();
    }
}
