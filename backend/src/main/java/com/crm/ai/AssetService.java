package com.crm.ai;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.crm.common.BizException;
import com.crm.entity.CodeHighlight;
import com.crm.entity.HighlightAsset;
import com.crm.mapper.CodeHighlightMapper;
import com.crm.mapper.HighlightAssetMapper;
import com.crm.security.AuthUser;
import com.crm.security.CurrentUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * 演示附件：图片/视频落 {root}/highlights/{highlightId}/，回放走短时效签名直链。
 * &lt;img&gt;/&lt;video&gt; 带不了 Authorization 头，所以不能直接复用 JWT 鉴权。
 */
@Service
public class AssetService {

    private static final Logger log = LoggerFactory.getLogger(AssetService.class);

    /** 图片 10MB、视频 100MB：演示片段够用，也免得把家宽打满。 */
    private static final long MAX_IMAGE_BYTES = 10L * 1024 * 1024;
    private static final long MAX_VIDEO_BYTES = 100L * 1024 * 1024;

    private static final Set<String> IMAGE_MIME = Set.of(
            "image/png", "image/jpeg", "image/webp", "image/gif");
    private static final Set<String> VIDEO_MIME = Set.of(
            "video/mp4", "video/webm", "video/quicktime");

    private static final long TTL_MILLIS = 2L * 60 * 60 * 1000; // 2 小时

    private final HighlightAssetMapper assetMapper;
    private final CodeHighlightMapper highlightMapper;
    private final Path root;
    private final String secret;

    public AssetService(HighlightAssetMapper assetMapper, CodeHighlightMapper highlightMapper,
                        @Value("${crm.storage.root:/opt/crm/storage}") String storageRoot,
                        @Value("${crm.security.secret-key:}") String secretKey,
                        @Value("${crm.jwt.secret:}") String jwtSecret) {
        this.assetMapper = assetMapper;
        this.highlightMapper = highlightMapper;
        this.root = Paths.get(storageRoot).toAbsolutePath().normalize();
        String effective = (secretKey != null && !secretKey.isBlank()) ? secretKey : jwtSecret;
        this.secret = effective == null ? "" : effective;
        try {
            Files.createDirectories(this.root);
        } catch (IOException e) {
            throw new IllegalStateException("无法创建存储目录 " + this.root, e);
        }
    }

    public List<HighlightAsset> list(Long highlightId) {
        return assetMapper.selectList(new QueryWrapper<HighlightAsset>()
                .eq("highlight_id", highlightId).orderByAsc("id"));
    }

    public HighlightAsset upload(Long highlightId, MultipartFile file, String caption) {
        if (file == null || file.isEmpty()) throw new BizException("请选择要上传的文件");
        CodeHighlight h = highlightMapper.selectById(highlightId);
        if (h == null) throw new BizException(HttpStatus.NOT_FOUND, "条目不存在");
        assertCanEdit(h);

        String mime = file.getContentType() == null ? "" : file.getContentType().toLowerCase(Locale.ROOT);
        String kind = kindOf(mime, file.getOriginalFilename());
        long limit = "VIDEO".equals(kind) ? MAX_VIDEO_BYTES : MAX_IMAGE_BYTES;
        if (file.getSize() > limit) {
            throw new BizException(HttpStatus.PAYLOAD_TOO_LARGE,
                    "文件超过上限（" + (limit / 1024 / 1024) + "MB）");
        }

        String ext = extOf(file.getOriginalFilename(), mime);
        String rel = "highlights/" + highlightId + "/" + UUID.randomUUID() + ext;
        Path target = root.resolve(rel).normalize();
        if (!target.startsWith(root)) throw new BizException(HttpStatus.FORBIDDEN, "非法存储路径");

        try {
            Files.createDirectories(target.getParent());
            try (InputStream in = file.getInputStream()) {
                Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            log.warn("附件落盘失败 highlight={}", highlightId, e);
            throw new BizException(HttpStatus.INTERNAL_SERVER_ERROR, "附件保存失败：" + e.getMessage());
        }

        HighlightAsset a = new HighlightAsset();
        a.setHighlightId(highlightId);
        a.setKind(kind);
        a.setFilePath(rel);
        a.setMimeType(mime.isBlank() ? guessMime(ext) : mime);
        a.setSizeBytes(file.getSize());
        a.setCaption(caption == null ? null : truncate(caption.trim(), 300));
        a.setOrigin("MANUAL");
        a.setCreatedBy(CurrentUser.get().id());
        a.setCreatedAt(OffsetDateTime.now());
        assetMapper.insert(a);
        return a;
    }

    /** 自动截图：把临时 PNG 复制进存储目录后登记，origin=SCREENSHOT。 */
    public HighlightAsset storeScreenshot(Long highlightId, Path tempPng, String caption) {
        CodeHighlight h = highlightMapper.selectById(highlightId);
        if (h == null) throw new BizException(HttpStatus.NOT_FOUND, "条目不存在");
        assertCanEdit(h);

        String rel = "highlights/" + highlightId + "/shot-" + UUID.randomUUID() + ".png";
        Path target = root.resolve(rel).normalize();
        if (!target.startsWith(root)) throw new BizException(HttpStatus.FORBIDDEN, "非法存储路径");
        try {
            Files.createDirectories(target.getParent());
            Files.copy(tempPng, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            log.warn("截图落盘失败 highlight={}", highlightId, e);
            throw new BizException(HttpStatus.INTERNAL_SERVER_ERROR, "截图保存失败：" + e.getMessage());
        }

        HighlightAsset a = new HighlightAsset();
        a.setHighlightId(highlightId);
        a.setKind("IMAGE");
        a.setFilePath(rel);
        a.setMimeType("image/png");
        a.setSizeBytes(sizeOf(target));
        a.setCaption(caption == null || caption.isBlank() ? "自动截图" : truncate(caption, 300));
        a.setOrigin("SCREENSHOT");
        a.setCreatedBy(CurrentUser.get().id());
        a.setCreatedAt(OffsetDateTime.now());
        assetMapper.insert(a);
        return a;
    }

    public void delete(Long assetId) {
        HighlightAsset a = assetMapper.selectById(assetId);
        if (a == null) throw new BizException(HttpStatus.NOT_FOUND, "附件不存在");
        CodeHighlight h = highlightMapper.selectById(a.getHighlightId());
        if (h == null) throw new BizException(HttpStatus.NOT_FOUND, "条目不存在");
        assertCanEdit(h);
        try {
            Files.deleteIfExists(root.resolve(a.getFilePath()).normalize());
        } catch (IOException e) {
            log.warn("删除附件文件失败 id={}", assetId, e);
        }
        assetMapper.deleteById(assetId);
    }

    /** 删除条目时清空其附件文件。 */
    public void deleteAllOf(Long highlightId) {
        for (HighlightAsset a : list(highlightId)) {
            try {
                Files.deleteIfExists(root.resolve(a.getFilePath()).normalize());
            } catch (IOException e) {
                log.warn("删除附件文件失败 id={}", a.getId(), e);
            }
        }
    }

    /** 签名后的直链（相对本站路径）。 */
    public String playbackUrl(HighlightAsset a) {
        long exp = System.currentTimeMillis() + TTL_MILLIS;
        String sig = AssetToken.sign(a.getId(), exp, secret);
        return "/api/assets/" + a.getId() + "?e=" + exp + "&t=" + sig;
    }

    /** 校验直链签名，返回附件记录。 */
    public HighlightAsset requireByToken(Long id, long expiresAt, String sig) {
        if (!AssetToken.verify(id, expiresAt, sig, secret)) {
            throw new BizException(HttpStatus.FORBIDDEN, "链接已失效，请刷新页面");
        }
        HighlightAsset a = assetMapper.selectById(id);
        if (a == null) throw new BizException(HttpStatus.NOT_FOUND, "附件不存在");
        return a;
    }

    public HighlightAsset requireById(Long assetId) {
        HighlightAsset a = assetMapper.selectById(assetId);
        if (a == null) throw new BizException(HttpStatus.NOT_FOUND, "附件不存在");
        return a;
    }

    public Path resolve(HighlightAsset a) {
        Path p = root.resolve(a.getFilePath()).normalize();
        if (!p.startsWith(root)) throw new BizException(HttpStatus.FORBIDDEN, "非法附件路径");
        return p;
    }

    private void assertCanEdit(CodeHighlight h) {
        AuthUser u = CurrentUser.get();
        if (u.isAdmin()) return;
        if (h.getCreatedBy() == null || !h.getCreatedBy().equals(u.id())) {
            throw new BizException(HttpStatus.FORBIDDEN, "只有创建者或管理员可以修改");
        }
    }

    private String relative(Path p) {
        Path abs = p.toAbsolutePath().normalize();
        if (!abs.startsWith(root)) throw new BizException(HttpStatus.FORBIDDEN, "非法存储路径");
        return root.relativize(abs).toString().replace('\\', '/');
    }

    private static long sizeOf(Path p) {
        try {
            return Files.size(p);
        } catch (IOException e) {
            return 0L;
        }
    }

    private static String kindOf(String mime, String filename) {
        if (VIDEO_MIME.contains(mime)) return "VIDEO";
        if (IMAGE_MIME.contains(mime)) return "IMAGE";
        String lower = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".mp4") || lower.endsWith(".webm") || lower.endsWith(".mov")) return "VIDEO";
        if (lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg")
                || lower.endsWith(".webp") || lower.endsWith(".gif")) return "IMAGE";
        throw new BizException("只支持图片（png/jpg/webp/gif）与视频（mp4/webm/mov）");
    }

    private static String extOf(String filename, String mime) {
        String lower = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
        int dot = lower.lastIndexOf('.');
        if (dot >= 0 && dot < lower.length() - 1) {
            String ext = lower.substring(dot);
            if (ext.matches("\\.[a-z0-9]{1,5}")) return ext;
        }
        return switch (mime) {
            case "image/png" -> ".png";
            case "image/jpeg" -> ".jpg";
            case "image/webp" -> ".webp";
            case "image/gif" -> ".gif";
            case "video/mp4" -> ".mp4";
            case "video/webm" -> ".webm";
            case "video/quicktime" -> ".mov";
            default -> ".bin";
        };
    }

    private static String guessMime(String ext) {
        return switch (ext) {
            case ".png" -> "image/png";
            case ".jpg", ".jpeg" -> "image/jpeg";
            case ".webp" -> "image/webp";
            case ".gif" -> "image/gif";
            case ".mp4" -> "video/mp4";
            case ".webm" -> "video/webm";
            case ".mov" -> "video/quicktime";
            default -> "application/octet-stream";
        };
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
