package com.crm.code;

import com.crm.common.BizException;
import com.crm.entity.CodeSource;
import com.crm.mapper.CodeSourceMapper;
import com.crm.security.AuthUser;
import com.crm.security.CurrentUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 本地代码上传 → 落到 uploaded 分区。
 *
 * 两种形态都在这里：
 *   uploadZip   —— 单个 zip，服务端解包
 *   uploadFiles —— 浏览器目录选择器送来的多文件 + 相对路径
 *
 * 安全：zip-slip（.. 或绝对路径逃出目标目录）由 {@link CodeStorage#sanitizeRelativePath}
 * 与 {@link CodeStorage#resolveInside} 双重拦截；条目数/总字节数有上限，防压缩炸弹。
 */
@Service
public class CodeUploadService {

    private static final Logger log = LoggerFactory.getLogger(CodeUploadService.class);

    private static final int MAX_ENTRIES = 20_000;
    private static final long MAX_TOTAL_BYTES = 500L * 1024 * 1024;
    private static final long MAX_SINGLE_BYTES = 200L * 1024 * 1024;

    private final CodeSourceMapper sourceMapper;
    private final CodeStorage storage;

    public CodeUploadService(CodeSourceMapper sourceMapper, CodeStorage storage) {
        this.sourceMapper = sourceMapper;
        this.storage = storage;
    }

    public CodeSource uploadZip(Long clientId, Long repoId, String name, MultipartFile zip) {
        CurrentUser.assertCanRead(clientId);
        if (zip == null || zip.isEmpty()) {
            throw new BizException("请选择 zip 文件");
        }
        String original = zip.getOriginalFilename() == null ? "upload.zip" : zip.getOriginalFilename();
        String lower = original.toLowerCase();
        if (!lower.endsWith(".zip")) {
            throw new BizException("只支持 .zip 压缩包，当前文件名：" + original);
        }

        String uuid = UUID.randomUUID().toString().replace("-", "");
        Path finalDir = storage.uploadDir(clientId, uuid);
        Path tmpDir = finalDir.resolveSibling("src-" + uuid + ".tmp");

        long[] stats;
        try {
            Files.createDirectories(tmpDir);
            stats = extractZip(zip, tmpDir);
            promote(tmpDir, finalDir);
        } catch (IOException e) {
            cleanupQuietly(tmpDir, finalDir);
            throw new BizException("解包失败：" + e.getMessage());
        } catch (RuntimeException e) {
            cleanupQuietly(tmpDir, finalDir);
            throw e;
        }

        String displayName = (name != null && !name.isBlank()) ? name.trim() : stripZipSuffix(original);
        try {
            return register(clientId, repoId, displayName, finalDir, stats[0], stats[1],
                    "上传 " + original);
        } catch (RuntimeException e) {
            cleanupQuietly(finalDir);
            throw e;
        }
    }

    /** 浏览器目录上传：files 与 paths 一一对应，paths 是相对路径（含顶层目录名）。 */
    public CodeSource uploadFiles(Long clientId, Long repoId, String name,
                                  List<MultipartFile> files, List<String> paths) {
        CurrentUser.assertCanRead(clientId);
        if (files == null || files.isEmpty()) {
            throw new BizException("请选择要上传的文件");
        }
        if (files.size() > MAX_ENTRIES) {
            throw new BizException("文件数量超过上限 " + MAX_ENTRIES);
        }
        if (paths == null || paths.size() != files.size()) {
            throw new BizException("文件与路径数量不一致");
        }

        String uuid = UUID.randomUUID().toString().replace("-", "");
        Path finalDir = storage.uploadDir(clientId, uuid);
        Path tmpDir = finalDir.resolveSibling("src-" + uuid + ".tmp");

        long count = 0;
        long bytes = 0;
        String topName = null;
        try {
            Files.createDirectories(tmpDir);
            for (int i = 0; i < files.size(); i++) {
                MultipartFile f = files.get(i);
                if (f == null || f.isEmpty()) continue;
                String rel = CodeStorage.sanitizeRelativePath(paths.get(i));
                if (rel.isEmpty()) continue;
                if (topName == null) {
                    int slash = rel.indexOf('/');
                    topName = slash > 0 ? rel.substring(0, slash) : null;
                }
                Path target = storage.resolveInside(tmpDir, rel);
                Files.createDirectories(target.getParent());
                try (InputStream in = f.getInputStream()) {
                    Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
                }
                count++;
                bytes += f.getSize();
                if (bytes > MAX_TOTAL_BYTES) {
                    throw new BizException("上传内容超过上限 500MB");
                }
            }
            if (count == 0) {
                throw new BizException("没有可用的文件");
            }
            promote(tmpDir, finalDir);
        } catch (IOException e) {
            cleanupQuietly(tmpDir, finalDir);
            throw new BizException("上传失败：" + e.getMessage());
        } catch (RuntimeException e) {
            cleanupQuietly(tmpDir, finalDir);
            throw e;
        }

        String displayName = (name != null && !name.isBlank()) ? name.trim()
                : (topName != null ? topName : "本地上传");
        try {
            return register(clientId, repoId, displayName, finalDir, count, bytes, "本地上传");
        } catch (RuntimeException e) {
            cleanupQuietly(finalDir);
            throw e;
        }
    }

    private CodeSource register(Long clientId, Long repoId, String name, Path dir,
                                long fileCount, long totalBytes, String message) {
        AuthUser user = CurrentUser.get();
        CodeSource s = new CodeSource();
        s.setClientId(clientId);
        s.setRepoId(repoId);
        s.setKind(CodeSource.KIND_UPLOADED);
        s.setName(name);
        s.setStoragePath(storage.relativize(dir));
        s.setFileCount((int) Math.min(fileCount, Integer.MAX_VALUE));
        s.setTotalBytes(totalBytes);
        s.setStatus("READY");
        s.setMessage(message);
        s.setCreatedBy(user.id());
        s.setCreatedAt(OffsetDateTime.now());
        s.setUpdatedAt(OffsetDateTime.now());
        sourceMapper.insert(s);
        return s;
    }

    private long[] extractZip(MultipartFile zip, Path tmpDir) throws IOException {
        long count = 0;
        long bytes = 0;
        byte[] buf = new byte[64 * 1024];
        try (InputStream in = zip.getInputStream();
             ZipInputStream zis = new ZipInputStream(in)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String raw = entry.getName();
                if (raw == null || raw.isBlank()) continue;
                // 目录条目只要建目录
                if (entry.isDirectory()) {
                    String relDir = CodeStorage.sanitizeRelativePath(raw);
                    if (!relDir.isEmpty()) {
                        Files.createDirectories(storage.resolveInside(tmpDir, relDir));
                    }
                    continue;
                }
                count++;
                if (count > MAX_ENTRIES) {
                    throw new BizException("压缩包内文件数超过上限 " + MAX_ENTRIES);
                }
                String rel = CodeStorage.sanitizeRelativePath(raw);
                if (rel.isEmpty()) continue;
                Path target = storage.resolveInside(tmpDir, rel);
                Files.createDirectories(target.getParent());
                long written = 0;
                try (var out = Files.newOutputStream(target)) {
                    int n;
                    while ((n = zis.read(buf)) > 0) {
                        written += n;
                        if (written > MAX_SINGLE_BYTES) {
                            throw new BizException("单个文件超过 200MB：" + rel);
                        }
                        out.write(buf, 0, n);
                    }
                }
                bytes += written;
                if (bytes > MAX_TOTAL_BYTES) {
                    throw new BizException("解包内容超过上限 500MB");
                }
            }
        }
        if (count == 0) {
            throw new BizException("压缩包里没有文件");
        }
        return new long[]{count, bytes};
    }

    /**
     * 临时目录 → 正式目录。若压缩包只有一个顶层目录（常见于 IDE 打包），
     * 把它提上一层当作根，浏览时不会多一层冗余目录。
     */
    private void promote(Path tmpDir, Path finalDir) throws IOException {
        List<Path> top;
        try (Stream<Path> s = Files.list(tmpDir)) {
            top = s.toList();
        }
        Path contentRoot = tmpDir;
        if (top.size() == 1 && Files.isDirectory(top.get(0))) {
            contentRoot = top.get(0);
        }
        Files.createDirectories(finalDir.getParent());
        try {
            Files.move(contentRoot, finalDir, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            Files.move(contentRoot, finalDir);
        }
        if (!contentRoot.equals(tmpDir)) {
            deleteRecursively(tmpDir);
        }
    }

    private void cleanupQuietly(Path... paths) {
        for (Path p : paths) {
            try {
                deleteRecursively(p);
            } catch (IOException e) {
                log.warn("清理失败 {}", p, e);
            }
        }
    }

    public static void deleteRecursively(Path root) throws IOException {
        if (root == null || !Files.exists(root)) return;
        try (Stream<Path> s = Files.walk(root)) {
            List<Path> all = new ArrayList<>(s.toList());
            all.sort(Comparator.reverseOrder());
            for (Path p : all) {
                Files.deleteIfExists(p);
            }
        }
    }

    private static String stripZipSuffix(String name) {
        String n = name.trim();
        if (n.toLowerCase().endsWith(".zip")) {
            n = n.substring(0, n.length() - 4);
        }
        return n.isEmpty() ? "本地上传" : n;
    }
}
