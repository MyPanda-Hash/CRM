package com.crm.code;

import com.crm.common.BizException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class CodeStorageTest {

    @TempDir
    Path tmp;

    private CodeStorage storage;

    @BeforeEach
    void setUp() {
        storage = new CodeStorage(tmp.toString());
    }

    @Test
    void 分区根目录互相独立() {
        assertTrue(storage.pulledRoot().endsWith(Path.of("code", "pulled")));
        assertTrue(storage.uploadedRoot().endsWith(Path.of("code", "uploaded")));
        assertNotEquals(storage.pulledRoot(), storage.uploadedRoot());
    }

    @Test
    void 拒绝上级目录引用() {
        assertThrows(BizException.class, () -> CodeStorage.sanitizeRelativePath("../etc/passwd"));
        assertThrows(BizException.class, () -> CodeStorage.sanitizeRelativePath("src/../../escape.txt"));
    }

    @Test
    void 去掉开头的斜杠与当前目录标记() {
        assertEquals("a/b.txt", CodeStorage.sanitizeRelativePath("/a/b.txt"));
        assertEquals("a/b.txt", CodeStorage.sanitizeRelativePath("./a/b.txt"));
        assertEquals("a/b.txt", CodeStorage.sanitizeRelativePath("a//b.txt"));
    }

    @Test
    void Windows反斜杠按路径分隔处理() {
        assertEquals("a/b/c.txt", CodeStorage.sanitizeRelativePath("a\\b\\c.txt"));
    }

    @Test
    void resolveInside拒绝跳出base() {
        Path base = storage.pulledRoot();
        assertThrows(BizException.class, () -> storage.resolveInside(base, "../../escape.txt"));
        assertThrows(BizException.class, () -> storage.resolveInside(base, "/etc/passwd"));
        Path ok = storage.resolveInside(base, "client-1/repo-2/mirror.git");
        assertTrue(ok.startsWith(base));
    }

    @Test
    void relativize拒绝存储根之外的路径() {
        assertThrows(BizException.class, () -> storage.relativize(tmp.getParent().resolve("outside.txt")));
        String rel = storage.relativize(tmp.resolve("code/pulled/x"));
        assertEquals("code/pulled/x", rel);
    }

    @Test
    void 二进制扩展名判定() {
        assertTrue(CodeStorage.isLikelyBinary("a.png"));
        assertTrue(CodeStorage.isLikelyBinary("A.PDF"));
        assertFalse(CodeStorage.isLikelyBinary("Main.java"));
        assertFalse(CodeStorage.isLikelyBinary("LICENSE"));
    }
}
