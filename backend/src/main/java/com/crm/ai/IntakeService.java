package com.crm.ai;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.crm.common.BizException;
import com.crm.entity.Client;
import com.crm.entity.IntakeRecord;
import com.crm.entity.Requirement;
import com.crm.mapper.ClientMapper;
import com.crm.mapper.IntakeRecordMapper;
import com.crm.mapper.RequirementMapper;
import com.crm.security.AuthUser;
import com.crm.security.CurrentUser;
import com.crm.service.RequirementService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * 客户问题与需求收集服务：
 * 1) 承接销售/商务上传的文本、文档、录音/语音补充；
 * 2) 调用大模型分析客户问题点，并按业务归类拆解成开放需求候选；
 * 3) 人工确认后批量归类写入 crm_requirement。
 */
@Service
public class IntakeService {

    private static final Logger log = LoggerFactory.getLogger(IntakeService.class);
    private static final int MAX_CORPUS_CHARS = 24_000;
    private static final long MAX_UPLOAD_BYTES = 50L * 1024 * 1024;
    private static final Set<String> AUDIO_EXTS = Set.of(
            "mp3", "wav", "m4a", "webm", "ogg", "aac", "flac", "mp4", "amr"
    );

    private static final String ANALYZE_SYSTEM = """
            你是资深企业软件售前顾问与需求分析师，擅长从销售/业务人员的零散客户沟通记录（含口语转写、文档摘录与补充说明）中，
            精准提炼「客户核心问题点」并转化为可落地、可报价、可验收的「开放需求条目」。
            要求：只基于给定沟通资料分析，不编造客户没提过的需求；保留原始业务术语；严格按指定 JSON 结构输出，不要附带任何解释或 Markdown 代码块。
            """;

    private final IntakeRecordMapper mapper;
    private final ClientMapper clientMapper;
    private final RequirementMapper requirementMapper;
    private final RequirementService requirementService;
    private final AiClient ai;
    private final AudioTranscriptionService asr;
    private final ObjectMapper json = new ObjectMapper();
    private final Path storageRoot;

    public IntakeService(IntakeRecordMapper mapper,
                         ClientMapper clientMapper,
                         RequirementMapper requirementMapper,
                         RequirementService requirementService,
                         AiClient ai,
                         AudioTranscriptionService asr,
                         @Value("${crm.storage.root:/opt/crm/storage}") String storageRoot) {
        this.mapper = mapper;
        this.clientMapper = clientMapper;
        this.requirementMapper = requirementMapper;
        this.requirementService = requirementService;
        this.ai = ai;
        this.asr = asr;
        this.storageRoot = Paths.get(storageRoot).toAbsolutePath().normalize();
    }

    public record CommitItem(String category, String title, String painPoint, String detail,
                             String acceptanceCriteria, String priority, String reqType,
                             BigDecimal workDays, String nextStep) {
    }

    public record CommitRequest(Long projectId, List<CommitItem> items) {
    }

    public Map<String, Object> capabilities() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("aiEnabled", ai.enabled());
        map.put("aiModel", ai.getModel());
        map.put("asrEnabled", asr.enabled());
        map.put("asrModel", asr.getModel());
        return map;
    }

    public List<IntakeRecord> listByClient(Long clientId) {
        CurrentUser.assertCanRead(clientId);
        return mapper.selectList(new QueryWrapper<IntakeRecord>()
                .eq("client_id", clientId)
                .orderByDesc("updated_at"));
    }

    public IntakeRecord get(Long id) {
        IntakeRecord r = mapper.selectById(id);
        if (r == null) throw new BizException(HttpStatus.NOT_FOUND, "收集记录不存在");
        CurrentUser.assertCanRead(r.getClientId());
        return r;
    }

    public IntakeRecord create(IntakeRecord req) {
        if (req == null || req.getClientId() == null) {
            throw new BizException("请先选择客户");
        }
        CurrentUser.assertCanRead(req.getClientId());
        AuthUser user = CurrentUser.get();
        req.setId(null);
        req.setTitle(defaultTitle(req.getTitle()));
        req.setChannel(normalizeChannel(req.getChannel()));
        req.setStatus("DRAFT");
        req.setCreatedBy(user.id());
        req.setUpdatedBy(user.id());
        req.setCreatedAt(OffsetDateTime.now());
        req.setUpdatedAt(OffsetDateTime.now());
        mapper.insert(req);
        return req;
    }

    public IntakeRecord update(Long id, IntakeRecord req) {
        IntakeRecord cur = get(id);
        AuthUser user = CurrentUser.get();
        cur.setProjectId(req.getProjectId());
        cur.setTitle(defaultTitle(req.getTitle() != null ? req.getTitle() : cur.getTitle()));
        cur.setChannel(normalizeChannel(req.getChannel() != null ? req.getChannel() : cur.getChannel()));
        if (req.getRawText() != null) cur.setRawText(req.getRawText());
        if (req.getVoiceText() != null) cur.setVoiceText(req.getVoiceText());
        if (req.getExtraNotes() != null) cur.setExtraNotes(req.getExtraNotes());
        if (req.getAttachmentsJson() != null) cur.setAttachmentsJson(req.getAttachmentsJson());
        cur.setUpdatedBy(user.id());
        cur.setUpdatedAt(OffsetDateTime.now());
        mapper.updateById(cur);
        return cur;
    }

    public void delete(Long id) {
        get(id);
        mapper.deleteById(id);
    }

    /** 上传沟通资料（支持 txt/md/csv/docx 自动提取正文，其余格式保存为附件元数据）。 */
    public Map<String, Object> uploadFile(Long clientId, MultipartFile file) throws IOException {
        CurrentUser.assertCanRead(clientId);
        if (file == null || file.isEmpty()) throw new BizException("请选择要上传的文件");
        if (file.getSize() > MAX_UPLOAD_BYTES) throw new BizException("单个文件不能超过 50MB");

        String original = file.getOriginalFilename() == null ? "unnamed" : file.getOriginalFilename();
        String ext = TextFileExtractor.extensionOf(original);
        byte[] bytes = file.getBytes();
        String relPath = storeBytes(clientId, bytes, ext);
        String extracted = TextFileExtractor.extract(bytes, original);

        Map<String, Object> attachment = new LinkedHashMap<>();
        attachment.put("name", original);
        attachment.put("storagePath", relPath);
        attachment.put("mimeType", file.getContentType());
        attachment.put("sizeBytes", file.getSize());
        attachment.put("kind", AUDIO_EXTS.contains(ext) ? "AUDIO" : "DOCUMENT");
        attachment.put("uploadedAt", OffsetDateTime.now().toString());
        if (extracted != null && !extracted.isBlank()) {
            attachment.put("excerpt", cut(extracted, 300));
        }

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("attachment", attachment);
        res.put("extractedText", extracted == null ? "" : extracted);
        res.put("extractable", extracted != null && !extracted.isBlank());
        res.put("note", extracted != null
                ? "已提取文档正文并可加入收集框"
                : "文件已保存为附件（当前格式暂不支持自动提取正文，可在收集框手工补充要点）");
        return res;
    }

    /** 上传录音文件或麦克风录音片段，保存音频并调用后端 ASR 转文字。 */
    public Map<String, Object> transcribeAudio(Long clientId, MultipartFile file) throws IOException {
        CurrentUser.assertCanRead(clientId);
        if (file == null || file.isEmpty()) throw new BizException("音频文件为空");
        if (file.getSize() > MAX_UPLOAD_BYTES) throw new BizException("单个录音文件不能超过 50MB");

        String original = file.getOriginalFilename() == null ? "voice.webm" : file.getOriginalFilename();
        String ext = TextFileExtractor.extensionOf(original);
        if (!ext.isEmpty() && !AUDIO_EXTS.contains(ext)) {
            throw new BizException("暂不支持该音频格式，请上传 mp3 / wav / m4a / webm / ogg / aac / flac");
        }
        byte[] bytes = file.getBytes();
        String relPath = storeBytes(clientId, bytes, ext.isEmpty() ? "webm" : ext);

        Map<String, Object> attachment = new LinkedHashMap<>();
        attachment.put("name", original);
        attachment.put("storagePath", relPath);
        attachment.put("mimeType", file.getContentType());
        attachment.put("sizeBytes", file.getSize());
        attachment.put("kind", "AUDIO");
        attachment.put("uploadedAt", OffsetDateTime.now().toString());

        String text = "";
        boolean transcribed = false;
        String warning = null;
        if (!asr.enabled()) {
            warning = "录音已保存，但服务端尚未配置语音转文字模型，可手动整理或配置 CRM_AI_ASR_BASE_URL。";
        } else {
            try {
                text = asr.transcribe(bytes, original, file.getContentType());
                transcribed = !text.isBlank();
                if (!transcribed) {
                    warning = "录音已保存，但未识别到有效语音内容。";
                }
            } catch (BizException e) {
                warning = "录音已保存，自动转写未成功：" + e.getMessage();
            }
        }

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("attachment", attachment);
        res.put("text", text);
        res.put("transcribed", transcribed);
        res.put("warning", warning);
        return res;
    }

    /** 调用大模型分析收集记录：提炼客户问题点，并按开放需求归类排列。 */
    public Map<String, Object> analyze(Long id) {
        IntakeRecord record = get(id);
        if (!ai.enabled()) {
            throw new BizException(HttpStatus.SERVICE_UNAVAILABLE, "AI 未配置：缺少 crm.ai.base-url 或 crm.ai.api-key");
        }
        String corpus = packInput(record);
        if (corpus.isBlank()) {
            throw new BizException("收集框内容为空，请先上传沟通信息、补充语音或输入文字说明");
        }

        Client client = clientMapper.selectById(record.getClientId());
        List<Requirement> existing = requirementMapper.selectList(new QueryWrapper<Requirement>()
                .eq("client_id", record.getClientId())
                .orderByDesc("updated_at")
                .last("limit 200"));

        List<String> existingTitles = new ArrayList<>();
        Set<String> existingCategories = new LinkedHashSet<>();
        for (Requirement r : existing) {
            if (r.getTitle() != null && !r.getTitle().isBlank()) existingTitles.add(r.getTitle());
            if (r.getCategory() != null && !r.getCategory().isBlank()) existingCategories.add(r.getCategory());
        }

        String prompt = buildAnalyzePrompt(client, existingCategories, existingTitles, corpus);
        String raw = ai.complete(ANALYZE_SYSTEM, prompt, 3500, 0.1);
        JsonNode root = AiJson.parse(raw);
        if (root == null || !root.isObject()) {
            throw new BizException(HttpStatus.BAD_GATEWAY, "AI 返回格式异常，无法解析分析结果，请重试");
        }

        ObjectNode normalized = normalizeAnalysis(root, existingTitles);
        String normalizedJson;
        try {
            normalizedJson = json.writeValueAsString(normalized);
        } catch (Exception e) {
            throw new BizException("分析结果序列化失败");
        }

        record.setAiSummary(cut(normalized.path("summary").asText(""), 1000));
        record.setAnalysisJson(normalizedJson);
        record.setModel(ai.getModel());
        if (!"IMPORTED".equals(record.getStatus())) {
            record.setStatus("ANALYZED");
        }
        record.setUpdatedBy(CurrentUser.get().id());
        record.setUpdatedAt(OffsetDateTime.now());
        mapper.updateById(record);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("record", record);
        out.put("analysis", normalized);
        return out;
    }

    /** 将人工勾选与修正后的条目正式归类写入客户开放需求（crm_requirement）。 */
    public List<Requirement> commitToRequirements(Long id, CommitRequest req) {
        IntakeRecord record = get(id);
        if (req == null || req.items() == null || req.items().isEmpty()) {
            throw new BizException("请至少勾选一条要归类入库的需求");
        }
        if (req.items().size() > 80) {
            throw new BizException("单次最多归类入库 80 条需求");
        }

        Long projectId = req.projectId() != null ? req.projectId() : record.getProjectId();
        List<Requirement> created = new ArrayList<>();
        for (CommitItem item : req.items()) {
            if (item == null || item.title() == null || item.title().isBlank()) continue;
            Requirement r = new Requirement();
            r.setClientId(record.getClientId());
            r.setProjectId(projectId);
            r.setIntakeId(record.getId());
            r.setCategory(cut(defaultCategory(item.category()), 64));
            r.setTitle(cut(item.title().trim(), 300));
            r.setPainPoint(cut(item.painPoint(), 2000));
            r.setDetail(cut(item.detail(), 4000));
            r.setAcceptanceCriteria(cut(item.acceptanceCriteria(), 2000));
            r.setPriority(normalizePriority(item.priority()));
            r.setReqType(normalizeType(item.reqType()));
            r.setWorkDays(sanitizeDays(item.workDays()));
            r.setNextStep(cut(item.nextStep(), 300));
            r.setSource("INTAKE");
            r.setStatus("PENDING");
            created.add(requirementService.create(r));
        }
        if (created.isEmpty()) {
            throw new BizException("没有有效的需求条目可入库");
        }

        record.setStatus("IMPORTED");
        record.setUpdatedBy(CurrentUser.get().id());
        record.setUpdatedAt(OffsetDateTime.now());
        mapper.updateById(record);
        return created;
    }

    /**
     * 纯函数：拼接沟通记录、语音补充与文字补充，确保总字数在模型上下文预算内。
     */
    public static String packInput(IntakeRecord record) {
        if (record == null) return "";
        StringBuilder sb = new StringBuilder();
        appendSection(sb, "原始交流信息", record.getRawText());
        appendSection(sb, "语音补充内容", record.getVoiceText());
        appendSection(sb, "销售文字补充", record.getExtraNotes());
        String s = sb.toString().trim();
        return s.length() <= MAX_CORPUS_CHARS ? s : s.substring(0, MAX_CORPUS_CHARS);
    }

    private static void appendSection(StringBuilder sb, String label, String content) {
        if (content == null || content.isBlank()) return;
        sb.append("=== ").append(label).append(" ===\n").append(content.strip()).append("\n\n");
    }

    private String buildAnalyzePrompt(Client client, Set<String> existingCategories,
                                      List<String> existingTitles, String corpus) {
        String clientLine = client == null ? "未指定"
                : client.getName() + (client.getIndustry() != null ? "（行业：" + client.getIndustry() + "）" : "");
        String catHint = existingCategories.isEmpty()
                ? "（暂无，请按业务领域自然归类，例如：报价下单、生产排程、库存管理、质量追溯、财务结算、数据分析、权限与基础、外部集成）"
                : String.join("、", existingCategories);
        String existHint = existingTitles.isEmpty()
                ? "（暂无）"
                : String.join("\n", existingTitles.stream().limit(60).toList());

        return """
                请分析以下客户沟通材料，完成两件事：
                1) 按点梳理客户当前暴露的【问题点/痛点】；
                2) 将对应诉求整理为可归类进入客户「开放需求池」的【结构化需求条目】，每条都要写明对应的业务分类、解决的问题点、具体需求内容、初步验收口径和预估人日。

                请严格输出以下 JSON 对象（不要 markdown 代码块，不要多余解释）：
                {
                  "summary": "不超过120字的沟通核心结论",
                  "problemPoints": [
                    {
                      "category": "业务分类（2-8字）",
                      "problem": "客户现状痛点或问题点（具体清晰）",
                      "impact": "带来的业务影响或成本损失",
                      "severity": "HIGH|MEDIUM|LOW"
                    }
                  ],
                  "requirements": [
                    {
                      "category": "开放需求业务归类（优先沿用已有分类）",
                      "title": "需求标题（不超过30字，动宾短语）",
                      "painPoint": "对应的客户问题点（不超过100字）",
                      "detail": "具体实现要求、业务规则与约束（不超过220字）",
                      "acceptanceCriteria": "可验证的验收标准（不超过120字）",
                      "priority": "HIGH|MEDIUM|LOW",
                      "reqType": "NEW|CHANGE|DEFECT",
                      "workDays": 3.0,
                      "nextStep": "建议销售或售前下一步确认动作（不超过80字）"
                    }
                  ]
                }

                分析规则：
                1. 只基于沟通资料提炼，不脑补资料中未提及的模块。
                2. 多个诉求混在一段口语里时，按「独立可交付/可报价的能力」拆成多条，按优先级从高到低排列。
                3. 保留客户的真实行业词汇（如 ERP、MES、WMS、APS、BOM、报价、审批、对账、扫码报工等）。
                4. 已有需求中已经涵盖的事项尽量沿用原措辞；如果本次沟通补充了显著新细节仍可输出。
                5. workDays 给出合理的人日初估（数字，如 1.5、3、5），供后续报价参考。

                【客户信息】
                %s

                【客户已有开放需求分类】
                %s

                【客户已有需求标题（用于对照）】
                %s

                【本次沟通收集资料】
                %s
                """.formatted(clientLine, catHint, existHint, corpus);
    }

    ObjectNode normalizeAnalysis(JsonNode root, List<String> existingTitles) {
        ObjectNode result = json.createObjectNode();
        result.put("summary", cut(root.path("summary").asText("").trim(), 500));

        ArrayNode problemsOut = result.putArray("problemPoints");
        JsonNode rawProblems = root.path("problemPoints");
        int pIdx = 1;
        if (rawProblems.isArray()) {
            for (JsonNode p : rawProblems) {
                String problem = p.path("problem").asText("").trim();
                if (problem.isEmpty()) continue;
                ObjectNode pn = json.createObjectNode();
                pn.put("index", pIdx++);
                pn.put("category", cut(defaultCategory(p.path("category").asText("")), 64));
                pn.put("problem", cut(problem, 500));
                pn.put("impact", cut(p.path("impact").asText("").trim(), 300));
                pn.put("severity", normalizePriority(p.path("severity").asText("")));
                problemsOut.add(pn);
            }
        }

        List<String> existingNorm = new ArrayList<>();
        if (existingTitles != null) {
            for (String t : existingTitles) {
                String n = RequirementDedupe.normalize(t);
                if (!n.isEmpty()) existingNorm.add(n);
            }
        }

        ArrayNode reqsOut = result.putArray("requirements");
        JsonNode rawReqs = root.path("requirements");
        int dupCount = 0;
        if (rawReqs.isArray()) {
            for (JsonNode item : rawReqs) {
                String title = item.path("title").asText("").trim();
                if (title.isEmpty()) continue;
                String normTitle = RequirementDedupe.normalize(title);
                boolean dup = false;
                for (String ex : existingNorm) {
                    if (RequirementDedupe.isDup(ex, normTitle)) {
                        dup = true;
                        break;
                    }
                }
                if (dup) dupCount++;

                ObjectNode rn = json.createObjectNode();
                rn.put("category", cut(defaultCategory(item.path("category").asText("")), 64));
                rn.put("title", cut(title, 300));
                rn.put("painPoint", cut(item.path("painPoint").asText("").trim(), 1000));
                rn.put("detail", cut(item.path("detail").asText("").trim(), 2000));
                rn.put("acceptanceCriteria", cut(item.path("acceptanceCriteria").asText("").trim(), 1000));
                rn.put("priority", normalizePriority(item.path("priority").asText("")));
                rn.put("reqType", normalizeType(item.path("reqType").asText("")));
                BigDecimal days = parseWorkDays(item.path("workDays"));
                if (days != null) rn.put("workDays", days);
                else rn.put("workDays", 2.0);
                rn.put("nextStep", cut(item.path("nextStep").asText("").trim(), 300));
                rn.put("duplicate", dup);
                reqsOut.add(rn);
            }
        }
        result.put("duplicateCount", dupCount);
        return result;
    }

    private String storeBytes(Long clientId, byte[] bytes, String ext) throws IOException {
        String month = OffsetDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM"));
        String rel = "intake/" + clientId + "/" + month + "/" + UUID.randomUUID()
                + (ext == null || ext.isBlank() ? "" : "." + ext);
        Path target = storageRoot.resolve(rel).normalize();
        if (!target.startsWith(storageRoot)) {
            throw new BizException(HttpStatus.FORBIDDEN, "非法存储路径");
        }
        Files.createDirectories(target.getParent());
        Files.write(target, bytes);
        return rel;
    }

    private static BigDecimal parseWorkDays(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) return null;
        try {
            BigDecimal v = node.isNumber() ? node.decimalValue() : new BigDecimal(node.asText().trim());
            return sanitizeDays(v);
        } catch (Exception e) {
            return null;
        }
    }

    private static BigDecimal sanitizeDays(BigDecimal v) {
        if (v == null) return null;
        if (v.compareTo(BigDecimal.ZERO) < 0) return BigDecimal.ZERO;
        if (v.compareTo(new BigDecimal("999")) > 0) return new BigDecimal("999");
        return v;
    }

    private static String defaultTitle(String t) {
        if (t != null && !t.isBlank()) return cut(t.trim(), 200);
        return "客户沟通记录 " + OffsetDateTime.now().format(DateTimeFormatter.ofPattern("MM-dd HH:mm"));
    }

    private static String defaultCategory(String c) {
        return (c == null || c.isBlank()) ? "通用业务" : c.trim();
    }

    private static String normalizeChannel(String raw) {
        String c = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        return switch (c) {
            case "MEETING", "CALL", "WECHAT", "DOCUMENT", "OTHER" -> c;
            default -> "MEETING";
        };
    }

    private static String normalizePriority(String raw) {
        String p = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        return switch (p) {
            case "HIGH", "高" -> "HIGH";
            case "LOW", "低" -> "LOW";
            default -> "MEDIUM";
        };
    }

    private static String normalizeType(String raw) {
        String t = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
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
