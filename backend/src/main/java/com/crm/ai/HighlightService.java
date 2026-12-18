package com.crm.ai;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.crm.common.BizException;
import com.crm.dto.HighlightRequest;
import com.crm.dto.HighlightView;
import com.crm.entity.Client;
import com.crm.entity.CodeHighlight;
import com.crm.entity.HighlightAsset;
import com.crm.mapper.ClientMapper;
import com.crm.mapper.CodeHighlightMapper;
import com.crm.security.AuthUser;
import com.crm.security.CurrentUser;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 公共代码库：跨客户共享，但入库时就把客户名/编号替换成行业标签，库里不存未脱敏版本。
 * 这样即使将来开了更开放的展示入口，也不会把客户名带出去。
 */
@Service
public class HighlightService {

    private static final int MAX_TAGS = 10;
    private static final int DEFAULT_LIMIT = 200;

    private final CodeHighlightMapper mapper;
    private final ClientMapper clientMapper;
    private final AssetService assetService;

    public HighlightService(CodeHighlightMapper mapper, ClientMapper clientMapper, AssetService assetService) {
        this.mapper = mapper;
        this.clientMapper = clientMapper;
        this.assetService = assetService;
    }

    public List<HighlightView> list(String q, String language, String tag, String pattern,
                                    String area, Integer limit) {
        QueryWrapper<CodeHighlight> qw = new QueryWrapper<>();
        if (area != null && !area.isBlank()) qw.eq("area", normalizeArea(area, null));
        if (language != null && !language.isBlank()) qw.eq("language", language.trim().toLowerCase());
        if (pattern != null && !pattern.isBlank()) qw.eq("pattern", pattern.trim());
        if (tag != null && !tag.isBlank()) qw.like("tags", tag.trim());
        if (q != null && !q.isBlank()) {
            String kw = q.trim();
            qw.and(w -> w.like("title", kw).or().like("reason", kw)
                    .or().like("tags", kw).or().like("snippet", kw));
        }
        int cap = limit == null ? DEFAULT_LIMIT : Math.max(1, Math.min(limit, 500));
        qw.orderByDesc("created_at").last("limit " + cap);
        List<HighlightView> out = new ArrayList<>();
        for (CodeHighlight h : mapper.selectList(qw)) {
            out.add(view(h, false));
        }
        return out;
    }

    public HighlightView get(Long id) {
        CodeHighlight h = mapper.selectById(id);
        if (h == null) throw new BizException(HttpStatus.NOT_FOUND, "条目不存在");
        return view(h, true);
    }

    public HighlightView create(HighlightRequest req) {
        if (req == null || req.title() == null || req.title().isBlank()) {
            throw new BizException("请填写亮点标题");
        }
        Client client = null;
        if (req.clientId() != null) {
            CurrentUser.assertCanRead(req.clientId());
            client = clientMapper.selectById(req.clientId());
            if (client == null) throw new BizException(HttpStatus.NOT_FOUND, "来源客户不存在");
        }
        // 有来源客户时标签只能由客户推导；只有内部代码（无客户）才允许自定义标签
        String label = resolveLabel(client, req.maskedClient());

        CodeHighlight h = new CodeHighlight();
        h.setClientId(req.clientId());
        h.setCodeSourceId(req.codeSourceId());
        h.setMaskedClient(label);
        applyFields(h, req, client, label);
        h.setArea(normalizeArea(req.area(), req.language()));
        h.setStatus(normalizeStatus(req.status()));
        h.setCreatedBy(CurrentUser.get().id());
        h.setUpdatedBy(CurrentUser.get().id());
        h.setCreatedAt(OffsetDateTime.now());
        h.setUpdatedAt(OffsetDateTime.now());
        mapper.insert(h);
        return view(h, true);
    }

    public HighlightView update(Long id, HighlightRequest req) {
        CodeHighlight h = mapper.selectById(id);
        if (h == null) throw new BizException(HttpStatus.NOT_FOUND, "条目不存在");
        assertCanEdit(h);
        if (req == null || req.title() == null || req.title().isBlank()) {
            throw new BizException("请填写亮点标题");
        }

        Client client = null;
        String label;
        if (req.clientId() != null) {
            CurrentUser.assertCanRead(req.clientId());
            client = clientMapper.selectById(req.clientId());
            if (client == null) throw new BizException(HttpStatus.NOT_FOUND, "来源客户不存在");
            label = MaskingService.label(client);
            h.setClientId(req.clientId());
        } else {
            String fallback = req.maskedClient() != null && !req.maskedClient().isBlank()
                    ? req.maskedClient() : h.getMaskedClient();
            label = resolveLabel(null, fallback);
        }
        h.setCodeSourceId(req.codeSourceId());
        h.setMaskedClient(label);
        applyFields(h, req, client, label);
        if (req.status() != null && !req.status().isBlank()) {
            h.setStatus(normalizeStatus(req.status()));
        }
        h.setArea(normalizeArea(req.area(),
                req.language() != null ? req.language() : h.getLanguage()));
        h.setUpdatedBy(CurrentUser.get().id());
        h.setUpdatedAt(OffsetDateTime.now());
        mapper.updateById(h);
        return view(h, true);
    }

    public void delete(Long id) {
        CodeHighlight h = mapper.selectById(id);
        if (h == null) throw new BizException(HttpStatus.NOT_FOUND, "条目不存在");
        assertCanEdit(h);
        assetService.deleteAllOf(id);
        mapper.deleteById(id);
    }

    // ===== 内部 =====

    private void applyFields(CodeHighlight h, HighlightRequest req, Client client, String label) {
        h.setTitle(maskField(req.title(), client, label, 300));
        h.setSnippet(maskField(req.snippet(), client, label, 20000));
        h.setReason(maskField(req.reason(), client, label, 4000));
        h.setRole(maskField(req.role(), client, label, 2000));
        h.setSourcePath(maskField(req.sourcePath(), client, label, 1000));
        h.setLanguage(normalizeLanguage(req.language()));
        h.setPattern(maskField(req.pattern(), client, label, 80));
        h.setStartLine(req.startLine());
        h.setDemoUrl(req.demoUrl() == null ? null : trimTo(req.demoUrl(), 1000));
        h.setTags(maskField(joinTags(req.tags()), client, label, 300));
    }

    private HighlightView view(CodeHighlight h, boolean withAssets) {
        AuthUser user = CurrentUser.get();
        List<HighlightView.AssetView> assets = new ArrayList<>();
        if (withAssets) {
            for (HighlightAsset a : assetService.list(h.getId())) {
                assets.add(new HighlightView.AssetView(a.getId(), a.getKind(), a.getMimeType(),
                        a.getSizeBytes(), a.getCaption(), a.getOrigin(), assetService.playbackUrl(a)));
            }
        }
        String sourceClient = null;
        if (h.getClientId() != null && user.canRead(h.getClientId())) {
            Client c = clientMapper.selectById(h.getClientId());
            sourceClient = c == null ? null : c.getName();
        }
        boolean canEdit = user.isAdmin()
                || (h.getCreatedBy() != null && h.getCreatedBy().equals(user.id()));
        return new HighlightView(h.getId(), h.getTitle(), h.getSnippet(), h.getStartLine(),
                h.getLanguage(), h.getArea(), h.getPattern(), splitTags(h.getTags()), h.getReason(),
                h.getRole(),
                h.getSourcePath(), h.getDemoUrl(), h.getMaskedClient(), sourceClient,
                h.getStatus(), h.getCreatedAt(), h.getUpdatedAt(), canEdit, assets);
    }

    /** 区域判定：显式指定优先，否则按语言推断（vue/js/ts/css/html 算前端）。 */
    public static String normalizeArea(String requested, String language) {
        if (requested != null && !requested.isBlank()) {
            String r = requested.trim().toUpperCase();
            if ("FRONTEND".equals(r) || "BACKEND".equals(r) || "OTHER".equals(r)) return r;
        }
        if (language == null || language.isBlank()) return "BACKEND";
        return switch (language.trim().toLowerCase()) {
            case "vue", "js", "javascript", "mjs", "ts", "typescript", "tsx", "jsx",
                 "css", "scss", "less", "html", "htm", "svelte" -> "FRONTEND";
            case "java", "kt", "kotlin", "py", "python", "go", "rs", "rust",
                 "c", "cpp", "cs", "php", "rb", "sh" -> "BACKEND";
            default -> "OTHER";
        };
    }

    /** 展示标签解析：有来源客户时以客户为准，否则可用覆盖值（内部代码），再否则兜底。 */
    public static String resolveLabel(Client client, String override) {
        if (client != null) return MaskingService.label(client);
        if (override != null && !override.isBlank()) {
            String t = override.trim();
            return t.length() <= 40 ? t : t.substring(0, 40);
        }
        return "某客户";
    }

    private void assertCanEdit(CodeHighlight h) {
        AuthUser u = CurrentUser.get();
        if (u.isAdmin()) return;
        if (h.getCreatedBy() == null || !h.getCreatedBy().equals(u.id())) {
            throw new BizException(HttpStatus.FORBIDDEN, "只有创建者或管理员可以修改");
        }
    }

    private static String maskField(String value, Client client, String label, int max) {
        if (value == null) return null;
        String masked = client == null
                ? value
                : MaskingService.mask(value, client.getName(), client.getShortName(),
                        client.getCode(), label);
        return trimTo(masked, max);
    }

    private static String joinTags(List<String> tags) {
        if (tags == null || tags.isEmpty()) return null;
        List<String> clean = new ArrayList<>();
        for (String t : tags) {
            if (t == null) continue;
            String v = t.trim();
            if (v.isEmpty() || clean.contains(v)) continue;
            clean.add(trimTo(v, 40));
            if (clean.size() >= MAX_TAGS) break;
        }
        return clean.isEmpty() ? null : String.join(",", clean);
    }

    private static List<String> splitTags(String tags) {
        List<String> out = new ArrayList<>();
        if (tags == null || tags.isBlank()) return out;
        for (String t : tags.split(",")) {
            String v = t.trim();
            if (!v.isEmpty()) out.add(v);
        }
        return out;
    }

    private static String normalizeLanguage(String raw) {
        if (raw == null || raw.isBlank()) return "text";
        String v = raw.trim().toLowerCase();
        return v.length() > 40 ? v.substring(0, 40) : v;
    }

    private static String normalizeStatus(String raw) {
        if (raw == null || raw.isBlank()) return "PUBLISHED";
        return "DRAFT".equalsIgnoreCase(raw.trim()) ? "DRAFT" : "PUBLISHED";
    }

    private static String trimTo(String s, int max) {
        String t = s.strip();
        return t.length() <= max ? t : t.substring(0, max);
    }
}
