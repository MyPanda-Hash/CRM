package com.crm.ai;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.crm.common.BizException;
import com.crm.dto.RequirementBatchRequest;
import com.crm.entity.Client;
import com.crm.entity.Document;
import com.crm.entity.Requirement;
import com.crm.mapper.ClientMapper;
import com.crm.mapper.DocumentMapper;
import com.crm.mapper.RequirementMapper;
import com.crm.security.CurrentUser;
import com.crm.service.RequirementService;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * AI 需求补全：把客户资料里的正文抽成候选需求，人工确认后才入库。
 * 抽取本身不写库，避免模型幻觉直接污染需求列表。
 */
@Service
public class RequirementAiService {

    /** 单次最多读几份资料 / 每份取多少字 / 总共取多少字，控制 token 与延迟。 */
    private static final int MAX_DOCS = 5;
    private static final int PER_DOC_CHARS = 8000;
    private static final int TOTAL_CHARS = 20000;

    private static final String SYSTEM = """
            你是 MES/ERP 工业软件交付团队的需求分析师。
            你只从给定资料里抽取需求，不编造资料中没有的内容；用中文，短句。
            """;

    private final ClientMapper clientMapper;
    private final DocumentMapper documentMapper;
    private final RequirementMapper requirementMapper;
    private final RequirementService requirementService;
    private final AiClient ai;

    public RequirementAiService(ClientMapper clientMapper, DocumentMapper documentMapper,
                                RequirementMapper requirementMapper, RequirementService requirementService,
                                AiClient ai) {
        this.clientMapper = clientMapper;
        this.documentMapper = documentMapper;
        this.requirementMapper = requirementMapper;
        this.requirementService = requirementService;
        this.ai = ai;
    }

    public record SuggestResult(List<RequirementDedupe.Candidate> candidates,
                                int scannedDocs, int skippedDuplicates, String model,
                                int sourceChars) {
    }

    /**
     * 把「现场粘贴的调研记录」与「资料库正文」拼成一份送模型的输入。
     * 纯函数：便于测试字数上限与顺序；粘贴内容排前面（现场记录优先于二手文档）。
     */
    public static String packSources(String rawText, List<String> docBlocks) {
        StringBuilder sb = new StringBuilder();
        String text = rawText == null ? "" : rawText.strip();
        if (!text.isEmpty()) {
            sb.append("=== 调研记录（现场粘贴，日期/客户/人名等信息仅供参考）===\n")
              .append(text).append("\n\n");
        }
        if (docBlocks != null) {
            for (String block : docBlocks) {
                if (block == null || block.isBlank()) continue;
                if (sb.length() >= TOTAL_CHARS) break;
                sb.append(block.strip()).append("\n\n");
            }
        }
        return sb.length() > TOTAL_CHARS ? sb.substring(0, TOTAL_CHARS) : sb.toString();
    }

    /** 兼容旧调用：只从资料库文档抽取。 */
    public SuggestResult suggest(Long clientId, Long projectId, List<Long> documentIds) {
        return suggest(clientId, projectId, documentIds, null);
    }

    /**
     * 抽取候选需求：不落库，只返回给人确认。
     * pastedText 非空时只吃粘贴文本（不再读资料库），成本与结果都更可控。
     */
    public SuggestResult suggest(Long clientId, Long projectId, List<Long> documentIds, String pastedText) {
        CurrentUser.assertCanRead(clientId);
        if (!ai.enabled()) {
            throw new BizException(HttpStatus.SERVICE_UNAVAILABLE, "AI 未配置：缺少 crm.ai.base-url 或 crm.ai.api-key");
        }
        Client client = clientMapper.selectById(clientId);
        if (client == null) throw new BizException(HttpStatus.NOT_FOUND, "客户不存在");

        boolean hasPasted = pastedText != null && !pastedText.isBlank();
        List<Document> docs = hasPasted ? List.of() : pickDocuments(clientId, documentIds);
        String corpus = hasPasted
                ? packSources(pastedText, List.of())
                : packSources(null, List.of(buildCorpus(docs)));
        if (corpus.isBlank()) {
            throw new BizException(docs.isEmpty()
                    ? "还没有可用的输入：请把调研记录粘贴进来，或先在资料库上传需求书（纯文本 / 已提取正文的文档）"
                    : "选中的资料没有可解析的正文，暂不支持扫描件与图片");
        }

        List<String> existingTitles = new ArrayList<>();
        QueryWrapper<Requirement> qw = new QueryWrapper<Requirement>().eq("client_id", clientId);
        if (projectId != null) qw.eq("project_id", projectId);
        for (Requirement r : requirementMapper.selectList(qw.orderByDesc("updated_at").last("limit 200"))) {
            existingTitles.add(r.getTitle());
        }

        String prompt = """
                从下面的客户资料中抽取「需求条目」。严格输出 JSON 数组，不要解释、不要 markdown 代码块：
                [{"title":"不超过30字","detail":"具体要求，不超过120字","priority":"HIGH|MEDIUM|LOW","reqType":"NEW|CHANGE|DEFECT","nextStep":"下一步动作，可为空字符串"}]
                规则：
                1. 只抽资料里明确写到或能直接推出的需求，不要脑补功能清单。
                2. 已有需求已经覆盖的内容不要重复输出——**即使措辞不同，只要讲的是同一件事就跳过**，
                   标题尽量沿用已有需求的说法，便于人去比对。
                3. 抽不出就返回 []。
                4. 一段话里含多条诉求时按「能独立验收的能力」拆成多条，一条需求只讲一件事。
                5. 客户背景（人员规模、联系人、老厂搬新厂、对 AI 的了解程度、预算与部署偏好）
                   本身不是需求；只有当它约束交付时才并入相关需求的 detail（例如「偏好本地部署」）。
                6. 保留原文的业务词（报价、询价、比价、议价、APS、AGV、WMS、考勤、报销…），
                   不要改写成泛泛的「系统集成」「数字化」。
                7. priority 按「对客户价值 × 上线先后」判断：报价-下单主链路与数据打通的为 HIGH。
                8. 记录者本人对工具的抱怨不是客户需求：例如「一个一个写进去太麻烦了」「新建需求不够便捷」
                   「系统不好用」这类，是写记录的人对我们工具的吐槽，**绝对不要输出成需求条目**。
                   客户是工厂方，只抽工厂提出的诉求。

                【已有需求】
                %s

                【客户资料】
                %s
                """.formatted(existingTitles.isEmpty() ? "（暂无）" : String.join("\n", existingTitles), corpus);

        // temperature=0：同一段调研记录重复拆，标题应稳定，才能靠标题去重
        String raw = ai.complete(SYSTEM, prompt, 2500, 0.0);
        JsonNode node = AiJson.parse(raw);
        if (node == null || !node.isArray()) {
            throw new BizException(HttpStatus.BAD_GATEWAY, "AI 返回无法解析为 JSON 数组，请重试");
        }
        List<RequirementDedupe.Candidate> parsed = new ArrayList<>();
        for (JsonNode item : node) {
            String title = item.path("title").asText("").trim();
            if (title.isEmpty()) continue;
            parsed.add(new RequirementDedupe.Candidate(
                    cut(title, 300),
                    cut(item.path("detail").asText("").trim(), 2000),
                    normalizePriority(item.path("priority").asText("")),
                    normalizeType(item.path("reqType").asText("")),
                    cut(item.path("nextStep").asText("").trim(), 300)));
        }
        List<RequirementDedupe.Candidate> filtered = RequirementDedupe.filter(existingTitles, parsed);
        return new SuggestResult(filtered, docs.size(), parsed.size() - filtered.size(),
                ai.getModel(), corpus.length());
    }

    /** 人工确认后的批量入库。 */
    public List<Requirement> batchCreate(RequirementBatchRequest req) {
        if (req == null || req.clientId() == null) {
            throw new BizException("缺少 clientId");
        }
        if (req.items() == null || req.items().isEmpty()) {
            throw new BizException("没有选中任何需求");
        }
        if (req.items().size() > 50) {
            throw new BizException("单次最多导入 50 条需求");
        }
        CurrentUser.assertCanRead(req.clientId());

        List<Requirement> created = new ArrayList<>();
        for (RequirementDedupe.Candidate c : req.items()) {
            if (c == null || c.title() == null || c.title().isBlank()) continue;
            Requirement r = new Requirement();
            r.setClientId(req.clientId());
            r.setProjectId(req.projectId());
            r.setTitle(cut(c.title().trim(), 300));
            r.setDetail(c.detail());
            r.setPriority(normalizePriority(c.priority()));
            r.setReqType(normalizeType(c.reqType()));
            r.setNextStep(c.nextStep());
            r.setSource("AI");
            r.setStatus("PENDING");
            created.add(requirementService.create(r));
        }
        if (created.isEmpty()) throw new BizException("没有有效条目可导入");
        return created;
    }

    // ===== 资料选择与拼装 =====

    private List<Document> pickDocuments(Long clientId, List<Long> documentIds) {
        List<Document> picked = new ArrayList<>();
        if (documentIds != null && !documentIds.isEmpty()) {
            Set<Long> ids = new LinkedHashSet<>(documentIds);
            for (Document d : documentMapper.selectBatchIds(ids)) {
                if (d.getClientId() != null && d.getClientId().equals(clientId) && hasText(d)) picked.add(d);
            }
        } else {
            List<Document> docs = documentMapper.selectList(new QueryWrapper<Document>()
                    .eq("client_id", clientId)
                    .orderByDesc("created_at")
                    .last("limit 30"));
            // 需求书优先，其次其他有正文的资料
            for (Document d : docs) {
                if (picked.size() >= MAX_DOCS) break;
                if (!hasText(d)) continue;
                boolean isReq = "REQUIREMENT".equalsIgnoreCase(d.getCategory());
                if (isReq) picked.add(d);
            }
            for (Document d : docs) {
                if (picked.size() >= MAX_DOCS) break;
                if (!hasText(d) || picked.contains(d)) continue;
                picked.add(d);
            }
        }
        return picked.size() > MAX_DOCS ? picked.subList(0, MAX_DOCS) : picked;
    }

    private static boolean hasText(Document d) {
        return d.getContentText() != null && !d.getContentText().isBlank();
    }

    private String buildCorpus(List<Document> docs) {
        StringBuilder sb = new StringBuilder();
        Set<String> seen = new LinkedHashSet<>();
        for (Document d : docs) {
            if (sb.length() >= TOTAL_CHARS) break;
            String body = d.getContentText().strip();
            String excerpt = body.length() <= PER_DOC_CHARS ? body : body.substring(0, PER_DOC_CHARS) + "…";
            if (!seen.add(excerpt)) continue;
            sb.append("=== 资料：").append(d.getTitle()).append("（")
              .append(ClientProfileService.categoryLabel(d.getCategory())).append("）===\n")
              .append(excerpt).append("\n\n");
        }
        return sb.length() > TOTAL_CHARS ? sb.substring(0, TOTAL_CHARS) : sb.toString();
    }

    private static String normalizePriority(String raw) {
        String p = raw == null ? "" : raw.trim().toUpperCase();
        return switch (p) {
            case "HIGH", "高" -> "HIGH";
            case "LOW", "低" -> "LOW";
            default -> "MEDIUM";
        };
    }

    private static String normalizeType(String raw) {
        String t = raw == null ? "" : raw.trim().toUpperCase();
        return switch (t) {
            case "CHANGE", "变更" -> "CHANGE";
            case "DEFECT", "BUG", "缺陷" -> "DEFECT";
            default -> "NEW";
        };
    }

    private static String cut(String s, int max) {
        if (s == null) return null;
        String t = s.strip();
        return t.length() <= max ? t : t.substring(0, max);
    }
}
