package com.crm.code;

import com.crm.common.BizException;
import com.crm.entity.CodeSource;
import com.crm.mapper.CodeSourceMapper;
import com.crm.security.AuthUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;

class CodeUploadZipSlipTest {

    @TempDir
    Path tmp;

    private CodeStorage storage;
    private CodeUploadService service;

    @BeforeEach
    void setUp() {
        storage = new CodeStorage(tmp.toString());
        CodeSourceMapper mapper = Mockito.mock(CodeSourceMapper.class);
        Mockito.when(mapper.insert(any(CodeSource.class))).thenAnswer(inv -> {
            CodeSource s = inv.getArgument(0);
            s.setId(99L);
            return 1;
        });
        service = new CodeUploadService(mapper, storage);
        AuthUser admin = new AuthUser(1L, "admin", "管理员", "ADMIN", null);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(admin, null, List.of()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void 恶意zip条目不能写到分区之外() throws Exception {
        Map<String, String> entries = new LinkedHashMap<>();
        entries.put("../evil.txt", "pwned");
        MockMultipartFile file = new MockMultipartFile("file", "evil.zip",
                "application/zip", zipOf(entries));

        assertThrows(BizException.class, () -> service.uploadZip(1L, null, null, file));

        assertFalse(Files.exists(tmp.getParent().resolve("evil.txt")),
                "zip-slip 会把文件写到存储根之外，必须被拦住");
    }

    @Test
    void 绝对路径条目会被收进分区内而不是写到系统路径() throws Exception {
        Map<String, String> entries = new LinkedHashMap<>();
        entries.put("/etc/evil.txt", "should stay inside");
        MockMultipartFile file = new MockMultipartFile("file", "abs.zip",
                "application/zip", zipOf(entries));

        CodeSource src = service.uploadZip(1L, null, null, file);
        Path dir = storage.resolveByStoragePath(src.getStoragePath());
        assertTrue(dir.toAbsolutePath().startsWith(storage.uploadedRoot().toAbsolutePath()),
                "必须落在 uploaded 分区内");

        boolean found = false;
        try (var walk = Files.walk(dir)) {
            for (Path p : walk.toList()) {
                if (p.getFileName().toString().equals("evil.txt")) {
                    assertTrue(p.toAbsolutePath().startsWith(storage.uploadedRoot().toAbsolutePath()));
                    found = true;
                }
            }
        }
        assertTrue(found, "文件应被收进上传目录（可能因单层目录提升被上一级）");
        assertFalse(Files.exists(Path.of("/etc/evil.txt")));
    }

    @Test
    void 正常zip解包并去掉多余的单层根目录() throws Exception {
        Map<String, String> entries = new LinkedHashMap<>();
        entries.put("myproj/src/Main.java", "class Main {}");
        entries.put("myproj/README.md", "# hi");
        MockMultipartFile file = new MockMultipartFile("file", "myproj.zip",
                "application/zip", zipOf(entries));

        CodeSource src = service.uploadZip(1L, null, null, file);
        assertEquals(CodeSource.KIND_UPLOADED, src.getKind());
        assertEquals("myproj", src.getName(), "未指定名称时用压缩包名");

        Path dir = storage.resolveByStoragePath(src.getStoragePath());
        assertTrue(Files.exists(dir.resolve("src/Main.java")), "单层根目录应被提升掉");
        assertTrue(Files.exists(dir.resolve("README.md")));
        assertTrue(Files.isDirectory(dir), "必须落在 uploaded 分区");
        assertTrue(dir.toAbsolutePath().startsWith(storage.uploadedRoot().toAbsolutePath()));
    }

    @Test
    void 非zip文件被拒绝() {
        MockMultipartFile file = new MockMultipartFile("file", "code.tar.gz",
                "application/gzip", new byte[]{1, 2, 3});
        assertThrows(BizException.class, () -> service.uploadZip(1L, null, null, file));
    }

    private static byte[] zipOf(Map<String, String> entries) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(bos)) {
            for (Map.Entry<String, String> e : entries.entrySet()) {
                zos.putNextEntry(new ZipEntry(e.getKey()));
                zos.write(e.getValue().getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }
        }
        return bos.toByteArray();
    }
}
