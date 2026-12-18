package com.crm.code;

import com.crm.common.BizException;
import com.crm.entity.CodeSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * 代码浏览：两个分区用两套读取方式，对外是同一组结果。
 *
 *   PULLED   —— bare mirror 里没有工作区，用 git plumbing 读：
 *               git ls-tree -l -z <commit>[:<path>]  列目录
 *               git show <commit>:<path>             取文件
 *   UPLOADED —— 直接读文件系统的解包目录
 */
@Service
public class CodeBrowseService {

    private static final Logger log = LoggerFactory.getLogger(CodeBrowseService.class);

    private static final int MAX_LIST_ENTRIES = 5000;
    private static final long PREVIEW_MAX_BYTES = 2L * 1024 * 1024;
    private static final long DOWNLOAD_MAX_BYTES = 64L * 1024 * 1024;
    private static final Duration QUERY_TIMEOUT = Duration.ofSeconds(60);

    private final CodeStorage storage;
    private final GitRunner git;

    public CodeBrowseService(CodeStorage storage, GitRunner git) {
        this.storage = storage;
        this.git = git;
    }

    public record Node(String name, String path, boolean dir, long size, String ext) {
    }

    public record FileView(String path, String name, long size, boolean binary,
                           boolean truncated, String content) {
    }

    // ===== 列目录 =====

    public List<Node> list(CodeSource src, String rawPath) {
        String sub = CodeStorage.sanitizeRelativePath(rawPath);
        if (CodeSource.KIND_PULLED.equals(src.getKind())) {
            return listFromGit(src, sub);
        }
        return listFromDisk(src, sub);
    }

    private List<Node> listFromGit(CodeSource src, String sub) {
        Path mirror = mirrorOf(src);
        String commit = src.getCommitSha();
        if (commit == null || commit.isBlank()) {
            throw new BizException("该仓库还没有成功拉取过，请先点「立即拉取」");
        }
        String treeish = sub.isEmpty() ? commit : commit + ":" + sub;
        GitRunner.Result r = git.run(null,
                List.of("--git-dir=" + mirror.toAbsolutePath(), "-c", "core.quotePath=false",
                        "ls-tree", "-l", "-z", treeish),
                Map.of(), QUERY_TIMEOUT);
        if (!r.ok()) {
            throw new BizException(HttpStatus.NOT_FOUND, "目录不存在：" + sub);
        }
        List<Node> nodes = new ArrayList<>();
        for (String rec : r.stdout().split("\u0000")) {
            if (rec == null || rec.isEmpty()) continue;
            int tab = rec.indexOf('\t');
            if (tab < 0) continue;
            String meta = rec.substring(0, tab);
            String name = rec.substring(tab + 1);
            String[] parts = meta.trim().split("\\s+");
            if (parts.length < 3) continue;
            String type = parts[1];
            long size = 0;
            if (parts.length >= 4 && !"-".equals(parts[3])) {
                try {
                    size = Long.parseLong(parts[3]);
                } catch (NumberFormatException ignored) { }
            }
            boolean isDir = "tree".equals(type);
            String childPath = sub.isEmpty() ? name : sub + "/" + name;
            nodes.add(new Node(name, childPath, isDir, isDir ? 0 : size, extOf(name)));
            if (nodes.size() >= MAX_LIST_ENTRIES) break;
        }
        sortNodes(nodes);
        return nodes;
    }

    private List<Node> listFromDisk(CodeSource src, String sub) {
        Path base = diskBaseOf(src);
        Path dir = storage.resolveInside(base, sub);
        if (!Files.isDirectory(dir)) {
            throw new BizException(HttpStatus.NOT_FOUND, "目录不存在：" + sub);
        }
        List<Node> nodes = new ArrayList<>();
        try (Stream<Path> s = Files.list(dir)) {
            for (Path p : s.toList()) {
                String name = p.getFileName().toString();
                boolean isDir = Files.isDirectory(p);
                long size = 0;
                if (!isDir) {
                    try {
                        size = Files.size(p);
                    } catch (IOException ignored) { }
                }
                String childPath = sub.isEmpty() ? name : sub + "/" + name;
                nodes.add(new Node(name, childPath, isDir, size, isDir ? "" : extOf(name)));
                if (nodes.size() >= MAX_LIST_ENTRIES) break;
            }
        } catch (IOException e) {
            throw new BizException("读取目录失败：" + e.getMessage());
        }
        sortNodes(nodes);
        return nodes;
    }

    // ===== 读文件 =====

    public FileView read(CodeSource src, String rawPath) {
        String path = CodeStorage.sanitizeRelativePath(rawPath);
        if (path.isEmpty()) {
            throw new BizException("请指定文件路径");
        }
        byte[] data = loadBytes(src, path);
        long size = data.length;
        boolean truncated = false;
        byte[] slice = data;
        if (size > PREVIEW_MAX_BYTES) {
            slice = new byte[(int) PREVIEW_MAX_BYTES];
            System.arraycopy(data, 0, slice, 0, slice.length);
            truncated = true;
        }
        String text = decodeUtf8(slice);
        boolean binary = text == null;
        return new FileView(path, nameOf(path), size, binary, truncated,
                binary ? null : text);
    }

    public byte[] download(CodeSource src, String rawPath) {
        String path = CodeStorage.sanitizeRelativePath(rawPath);
        if (path.isEmpty()) {
            throw new BizException("请指定文件路径");
        }
        byte[] data = loadBytes(src, path);
        if (data.length > DOWNLOAD_MAX_BYTES) {
            throw new BizException("文件超过 64MB，请用整包下载");
        }
        return data;
    }

    private byte[] loadBytes(CodeSource src, String path) {
        if (CodeSource.KIND_PULLED.equals(src.getKind())) {
            Path mirror = mirrorOf(src);
            String commit = src.getCommitSha();
            if (commit == null || commit.isBlank()) {
                throw new BizException("该仓库还没有成功拉取过");
            }
            GitRunner.BinaryResult r = git.runBinary(
                    List.of("--git-dir=" + mirror.toAbsolutePath(), "show", commit + ":" + path),
                    Map.of(), QUERY_TIMEOUT);
            if (!r.ok()) {
                throw new BizException(HttpStatus.NOT_FOUND, "文件不存在：" + path);
            }
            return r.data();
        }
        Path base = diskBaseOf(src);
        Path file = storage.resolveInside(base, path);
        if (!Files.isRegularFile(file)) {
            throw new BizException(HttpStatus.NOT_FOUND, "文件不存在：" + path);
        }
        try {
            long size = Files.size(file);
            if (size > DOWNLOAD_MAX_BYTES) {
                throw new BizException("文件超过 64MB，请用整包下载");
            }
            return Files.readAllBytes(file);
        } catch (IOException e) {
            throw new BizException("读取文件失败：" + e.getMessage());
        }
    }

    // ===== 辅助 =====

    public Path mirrorOf(CodeSource src) {
        if (src.getStoragePath() == null || src.getStoragePath().isBlank()) {
            throw new BizException("代码来源缺少存储路径");
        }
        Path p = storage.resolveByStoragePath(src.getStoragePath());
        if (!Files.exists(p)) {
            throw new BizException(HttpStatus.NOT_FOUND, "本地镜像已丢失，请重新拉取");
        }
        return p;
    }

    public Path diskBaseOf(CodeSource src) {
        if (src.getStoragePath() == null || src.getStoragePath().isBlank()) {
            throw new BizException("代码来源缺少存储路径");
        }
        Path p = storage.resolveByStoragePath(src.getStoragePath());
        if (!Files.isDirectory(p)) {
            throw new BizException(HttpStatus.NOT_FOUND, "本地目录已丢失");
        }
        return p;
    }

    private static void sortNodes(List<Node> nodes) {
        nodes.sort(Comparator
                .comparing(Node::dir).reversed()
                .thenComparing(n -> n.name().toLowerCase()));
    }

    private static String extOf(String name) {
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) return "";
        return name.substring(dot + 1).toLowerCase();
    }

    private static String nameOf(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? path : path.substring(slash + 1);
    }

    /** 严格 UTF-8 解码；遇到非法字节返回 null（视为二进制）。 */
    private static String decodeUtf8(byte[] data) {
        // 含 0 字节基本就是二进制
        for (byte b : data) {
            if (b == 0) return null;
        }
        try {
            CharsetDecoder dec = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT);
            return dec.decode(ByteBuffer.wrap(data)).toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }
}
