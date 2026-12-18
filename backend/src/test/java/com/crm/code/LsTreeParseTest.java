package com.crm.code;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 回归：statTree 曾因 "\s+" 被当成空格转义而把总字节数解析成 0。 */
class LsTreeParseTest {

    @Test
    void 解析真实lsTree输出_路径在TAB后_大小在空格后() {
        String out = "100644 blob 818003b95625acc854b5914e23f92be478a384fd      47\tREADME.md\n"
                + "100644 blob a268a2b6b642ec925a196fbdbb52670211b101c3      15\tdoc/design.md\n"
                + "100644 blob 3dc8447ea58ae5eb25ec7be6e19c4a5029cd5d29      45\tsrc/app.py\n";
        long[] s = RepoPullService.parseLsTree(out);
        assertEquals(3, s[0], "文件数");
        assertEquals(107, s[1], "总字节数必须累加真实大小，不能是 0");
    }

    @Test
    void 带空格的文件名不会破坏大小解析() {
        String out = "100644 blob deadbeef00000000000000000000000000000000     123\tdocs/my design notes.md\n";
        long[] s = RepoPullService.parseLsTree(out);
        assertEquals(1, s[0]);
        assertEquals(123, s[1]);
    }

    @Test
    void 中文文件名正常计数() {
        String out = "100644 blob deadbeef00000000000000000000000000000000      15\tdoc/\u8bbe\u8ba1\u8bf4\u660e.md\n";
        long[] s = RepoPullService.parseLsTree(out);
        assertEquals(1, s[0]);
        assertEquals(15, s[1]);
    }

    @Test
    void 空输出与null安全() {
        assertEquals(0, RepoPullService.parseLsTree(null)[0]);
        assertEquals(0, RepoPullService.parseLsTree("")[0]);
        assertEquals(0, RepoPullService.parseLsTree("\n\n")[0]);
    }
}
