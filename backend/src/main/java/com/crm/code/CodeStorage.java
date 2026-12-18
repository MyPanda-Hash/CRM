package com.crm.code;

import com.crm.common.BizException;
import com.crm.entity.CodeSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;

/**
 * 代码分区的物理布局。
 *
 *   {root}/code/pulled/{clientId}/repo-{repoId}/mirror.git     定时/手动拉取（bare mirror）
 *   {root}/code/uploaded/{clientId}/src-{uuid}/                本地上传（解包目录树）
 *
 * 两个分区是并列的独立根，任何写入/读取都必须经过 {@link #resolveInside} 的越界检查。
 */
@Component
public class CodeStorage {

    public static final String PULLED = "pulled";
    public static final String UPLOADED = "uploaded";

    private final Path root;
    private final Path pulledRoot;
    private final Path uploadedRoot;

    public CodeStorage(@Value("${crm.storage.root:/opt/crm/storage}") String storageRoot) {
        this.root = Paths.get(storageRoot).toAbsolutePath().normalize();
        this.pulledRoot = root.resolve("code").resolve(PULLED).normalize();
        this.uploadedRoot = root.resolve("code").resolve(UPLOADED).normalize();
        try {
            Files.createDirectories(pulledRoot);
            Files.createDirectories(uploadedRoot);
        } catch (IOException e) {
            throw new IllegalStateException("无法创建代码存储目录 " + root, e);
        }
    }

    public Path root() { return root; }
    public Path pulledRoot() { return pulledRoot; }
    public Path uploadedRoot() { return uploadedRoot; }

    /** 相对 root 的存储路径，用于入库。 */
    public String relativize(Path p) {
        Path abs = p.toAbsolutePath().normalize();
        if (!abs.startsWith(root)) {
            throw new BizException(HttpStatus.FORBIDDEN, "非法存储路径");
        }
        return root.relativize(abs).toString().replace('\\', '/');
    }

    /**
     * 把「分区根 + 相对路径」解析成绝对路径，并保证结果仍是该分区的子路径。
     * 同时挡住 ..、绝对路径、以及符号链接逃逸（toRealPath 在存在时校验）。
     */
    public Path resolveInside(Path base, String relative) {
        String rel = relative == null ? "" : relative.trim();
        if (rel.startsWith("/") || rel.startsWith("\\")) {
            throw new BizException(HttpStatus.FORBIDDEN, "非法路径");
        }
        Path target = base.resolve(rel).normalize();
        if (!target.startsWith(base)) {
            throw new BizException(HttpStatus.FORBIDDEN, "非法路径");
        }
        // 已存在时用真实路径复核，防符号链接把读操作带出分区
        if (Files.exists(target)) {
            try {
                Path real = target.toRealPath();
                Path realBase = Files.exists(base) ? base.toRealPath() : base;
                if (!real.startsWith(realBase)) {
                    throw new BizException(HttpStatus.FORBIDDEN, "非法路径");
                }
            } catch (IOException e) {
                throw new BizException(HttpStatus.FORBIDDEN, "路径校验失败");
            }
        }
        return target;
    }

    /** 从入库的 storagePath 还原绝对路径（相对 root）。 */
    public Path resolveByStoragePath(String storagePath) {
        return resolveInside(root, storagePath);
    }

    /** 某来源在哪个分区下工作。 */
    public Path baseOf(CodeSource source) {
        return CodeSource.KIND_PULLED.equals(source.getKind()) ? pulledRoot : uploadedRoot;
    }

    public Path mirrorDir(Long clientId, Long repoId) {
        return resolveInside(pulledRoot, "client-" + clientId + "/repo-" + repoId + "/mirror.git");
    }

    public Path uploadDir(Long clientId, String uuid) {
        return resolveInside(uploadedRoot, "client-" + clientId + "/src-" + uuid);
    }

    /** 上传文件名清洗：只保留安全字符，防路径注入。 */
    public static String sanitizeRelativePath(String raw) {
        if (raw == null) return "";
        String s = raw.replace('\\', '/');
        while (s.startsWith("./")) s = s.substring(2);
        if (s.startsWith("/")) s = s.substring(1);
        // 去掉空段与 . 段，拒绝 .. 段
        StringBuilder sb = new StringBuilder();
        for (String seg : s.split("/")) {
            if (seg.isEmpty() || ".".equals(seg)) continue;
            if ("..".equals(seg)) {
                throw new BizException(HttpStatus.FORBIDDEN, "上传路径包含非法的上级目录引用：" + raw);
            }
            if (sb.length() > 0) sb.append('/');
            sb.append(seg);
        }
        String out = sb.toString();
        if (out.length() > 400) {
            throw new BizException("路径过长：" + out.substring(0, 60) + "...");
        }
        return out;
    }

    /** 粗判二进制/不可预览的扩展名。 */
    public static boolean isLikelyBinary(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        int dot = lower.lastIndexOf('.');
        if (dot < 0) return false;
        String ext = lower.substring(dot + 1);
        return switch (ext) {
            case "png", "jpg", "jpeg", "gif", "webp", "ico", "bmp", "tiff",
                 "pdf", "zip", "gz", "tgz", "rar", "7z", "jar", "war", "class",
                 "exe", "dll", "so", "dylib", "bin", "o", "a",
                 "mp3", "mp4", "mov", "avi", "wav", "woff", "woff2", "ttf", "otf", "eot" -> true;
            default -> false;
        };
    }
}
