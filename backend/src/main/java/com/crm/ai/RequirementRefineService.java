package com.crm.ai;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.crm.common.BizException;
import com.crm.entity.Client;
import com.crm.entity.ClientProfile;
import com.crm.entity.Requirement;
import com.crm.mapper.ClientMapper;
import com.crm.mapper.ClientProfileMapper;
import com.crm.mapper.RequirementMapper;
import com.crm.security.AuthUser;
import com.crm.security.CurrentUser;
import com.crm.service.RequirementService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.*;

/**
 * 需求修正与 AI 提问深化服务：
 * 1) 针对单条开放需求/问题点，AI 生成精准澄清问题（含快捷选项，方便销售快速回答或追问客户）；
 * 2) 结合销售的文字/语音回答，AI 输出深化后的需求修订草稿；
 * 3) 销售确认采纳后更新需求条目，并把问答记录沉淀进 qa_history_json 供后续方案撰写使用。
 */
@Service
public class RequirementRefineService {

    private static final String QUESTION_SYSTEM = """
            你是资深企业软件售前架构师。你的任务是帮助销售/商务把一条模糊的客户需求或问题点问深、问透，
            以便后续能准确评估人日、拆分收费项并避免实施扯皮。
            只提最影响方案设计与报价的关键问题，语言简洁直白，严格输出 JSON 对象，不要 markdown 代码块。
            """;

    private static final String REFINE_SYSTEM = """
            你是资深企业软件售前与需求分析师。根据原始需求以及销售补充的问答内容，
            输出深化完善后的结构化需求条目，保留已有有效信息并融入新的业务细节与验收标准。
            严格输出 JSON 对象，不要 markdown 代码块或额外解释。
            """;

    private final RequirementService requirementService;
    private final RequirementMapper requirementMapper;
    private final ClientMapper clientMapper;
    private final ClientProfileMapper profileMapper;
    private final AiClient ai;
    private final ObjectMapper json = new ObjectMapper();

    public RequirementRefineService(RequirementService requirementService,
                                    RequirementMapper requirementMapper,
                                    ClientMapper clientMapper,
                                    ClientProfileMapper profileMapper,
                                    AiClient ai) {
        this.requirementService = requirementService;
        this.requirementMapper = requirementMapper;
        this.clientMapper = clientMapper;
        this.profileMapper = profileMapper;
        this.ai = ai;
    }

    public record QuestionRequest(String focusNote) {
    }

    public record QaPair(String dimension, String question, String answer) {
    }

    public record RefineRequest(List<QaPair> answers, String extraSupplement, Boolean apply) {
    }

    public record ApplyRefineRequest(String category, String title, String painPoint, String detail,
                                     String acceptanceCriteria, String priority, String reqType,
                                     BigDecimal workDays, String nextStep, String status,
                                     List<QaPair> answers, String extraSupplement, String changeSummary) {
    }

    /** 针对单条需求生成 AI 提问清单，帮助销售深化问题点。 */
    public Map<String, Object> generateQuestions(Long requirementId, String focusNote) {
        Requirement req = requirementService.get(requirementId);
        if (!ai.enabled()) {
            throw new BizException(HttpStatus.SERVICE_UNAVAILABLE, "AI 未配置：缺少 crm.ai.base-url 或 crm.ai.api-key");
        }
        String clientCtx = buildClientContext(req.getClientId(), req.getId());
        String qaCtx = formatQaHistory(req.getQaHistoryJson());

        String prompt = """
                请针对下面这条客户开放需求/问题点，分析还有哪些会影响「方案设计、工期评估或收费项拆分」的模糊点，
                并生成 3 到 5 个高质量的澄清问题供销售人员回答（或发给客户确认）。

                严格返回以下 JSON 对象：
                {
                  "diagnosis": "一句话指出当前问题点最需要补齐的2-3个关键盲区（不超过120字）",
                  "questions": [
                    {
                      "id": "q1",
                      "dimension": "问题维度（如：业务痛点深度 / 流程边界 / 数据量与口径 / 外部系统对接 / 角色权限 / 验收标准）",
                      "question": "直接可问销售或客户的具体问题（不超过60字）",
                      "why": "为什么需要明确这一点（对方案或报价的影响，不超过50字）",
                      "options": ["常见选项1", "常见选项2", "常见选项3"]
                    }
                  ]
                }

                规则：
                1. 不要重复问【已有历史问答】里已经回答过的问题。
                2. 每个问题的 options 给出 2-4 个简短务实的常见选项，方便销售一键点选，同时支持自由补充。
                3. 如果销售指定了【重点深挖方向】，优先围绕该方向提问。

                【客户背景】
                %s

                【当前需求条目】
                分类：%s
                标题：%s
                客户问题点：%s
                当前详情：%s
                验收口径：%s
                优先级：%s | 类型：%s | 预估人日：%s
                下一步：%s

                【已有历史问答】
                %s

                【重点深挖方向】
                %s
                """.formatted(
                clientCtx,
                orDash(req.getCategory()),
                orDash(req.getTitle()),
                orDash(req.getPainPoint()),
                orDash(req.getDetail()),
                orDash(req.getAcceptanceCriteria()),
                orDash(req.getPriority()),
                orDash(req.getReqType()),
                req.getWorkDays() == null ? "未估" : req.getWorkDays().toPlainString(),
                orDash(req.getNextStep()),
                qaCtx.isBlank() ? "（暂无）" : qaCtx,
                focusNote == null || focusNote.isBlank() ? "（全面诊断，优先聚焦影响范围与报价的盲区）" : focusNote.strip()
        );

        String raw = ai.complete(QUESTION_SYSTEM, prompt, 2200, 0.2);
        JsonNode root = AiJson.parse(raw);
        if (root == null || !root.isObject()) {
            throw new BizException(HttpStatus.BAD_GATEWAY, "AI 返回格式异常，无法解析提问清单，请重试");
        }

        List<Map<String, Object>> questions = new ArrayList<>();
        JsonNode arr = root.path("questions");
        int idx = 1;
        if (arr.isArray()) {
            for (JsonNode q : arr) {
                String text = q.path("question").asText("").trim();
                if (text.isEmpty()) continue;
                List<String> opts = new ArrayList<>();
                if (q.path("options").isArray()) {
                    for (JsonNode o : q.path("options")) {
                        String ov = o.asText("").trim();
                        if (!ov.isEmpty()) opts.add(cut(ov, 60));
                    }
                }
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", "q" + (idx++));
                item.put("dimension", cut(q.path("dimension").asText("业务澄清").trim(), 40));
                item.put("question", cut(text, 200));
                item.put("why", cut(q.path("why").asText("").trim(), 160));
                item.put("options", opts);
                questions.add(item);
            }
        }
        if (questions.isEmpty()) {
            throw new BizException(HttpStatus.BAD_GATEWAY, "AI 未能生成有效提问，请重试");
        }

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("requirementId", req.getId());
        res.put("diagnosis", cut(root.path("diagnosis").asText("").trim(), 400));
        res.put("questions", questions);
        res.put("model", ai.getModel());
        return res;
    }

    /** 根据销售对 AI 提问的回答与语音/文字补充，生成深化修订稿（可选直接落库）。 */
    public Map<String, Object> refine(Long requirementId, RefineRequest req) {
        Requirement cur = requirementService.get(requirementId);
        if (!ai.enabled()) {
            throw new BizException(HttpStatus.SERVICE_UNAVAILABLE, "AI 未配置：缺少 crm.ai.base-url 或 crm.ai.api-key");
        }
        List<QaPair> validAnswers = filterAnswers(req == null ? null : req.answers());
        String extra = req == null || req.extraSupplement() == null ? "" : req.extraSupplement().strip();
        if (validAnswers.isEmpty() && extra.isEmpty()) {
            throw new BizException("请至少回答一个问题或输入一段补充说明");
        }

        StringBuilder qaBlock = new StringBuilder();
        for (int i = 0; i < validAnswers.size(); i++) {
            QaPair p = validAnswers.get(i);
            qaBlock.append(i + 1).append(". 问：").append(p.question()).append("\n")
                    .append("   答：").append(p.answer()).append("\n");
        }
        if (!extra.isEmpty()) {
            qaBlock.append("销售额外补充：").append(extra).append("\n");
        }

        String prompt = """
                请根据【原始需求】和【本轮问答补充】，深化问题点并输出修订后的需求条目。
                严格返回以下 JSON 对象（不要 markdown 代码块）：
                {
                  "category": "业务分类（2-8字）",
                  "title": "更精准的需求标题（不超过30字）",
                  "painPoint": "深化后的客户核心问题点与业务痛点（清晰、具体，不超过300字）",
                  "detail": "完善后的具体需求范围、业务规则、边界与对接要求（不超过600字）",
                  "acceptanceCriteria": "清晰可落地的验收口径与交付标准（不超过300字）",
                  "priority": "HIGH|MEDIUM|LOW",
                  "reqType": "NEW|CHANGE|DEFECT",
                  "workDays": 4.0,
                  "nextStep": "更新后的下一步行动（不超过120字）",
                  "changeSummary": "简要概括本轮深化明确了哪些核心内容（不超过120字）",
                  "remainingQuestions": ["如还有待客户确认的遗留点可写1-2条，否则空数组"]
                }

                【原始需求】
                分类：%s
                标题：%s
                问题点：%s
                详情：%s
                验收口径：%s
                优先级：%s | 类型：%s | 预估人日：%s
                下一步：%s

                【历史问答记录】
                %s

                【本轮问答与补充】
                %s
                """.formatted(
                orDash(cur.getCategory()),
                orDash(cur.getTitle()),
                orDash(cur.getPainPoint()),
                orDash(cur.getDetail()),
                orDash(cur.getAcceptanceCriteria()),
                orDash(cur.getPriority()),
                orDash(cur.getReqType()),
                cur.getWorkDays() == null ? "未估" : cur.getWorkDays().toPlainString(),
                orDash(cur.getNextStep()),
                formatQaHistory(cur.getQaHistoryJson()),
                qaBlock
        );

        String raw = ai.complete(REFINE_SYSTEM, prompt, 2600, 0.2);
        JsonNode root = AiJson.parse(raw);
        if (root == null || !root.isObject()) {
            throw new BizException(HttpStatus.BAD_GATEWAY, "AI 返回格式异常，无法解析修订结果，请重试");
        }

        Map<String, Object> draft = new LinkedHashMap<>();
        draft.put("category", cut(nonBlank(root.path("category").asText(""), cur.getCategory(), "通用业务"), 64));
        draft.put("title", cut(nonBlank(root.path("title").asText(""), cur.getTitle(), "未命名需求"), 300));
        draft.put("painPoint", cut(root.path("painPoint").asText("").trim(), 2000));
        draft.put("detail", cut(root.path("detail").asText("").trim(), 4000));
        draft.put("acceptanceCriteria", cut(root.path("acceptanceCriteria").asText("").trim(), 2000));
        draft.put("priority", normalizePriority(root.path("priority").asText(cur.getPriority())));
        draft.put("reqType", normalizeType(root.path("reqType").asText(cur.getReqType())));
        draft.put("workDays", parseWorkDays(root.path("workDays"), cur.getWorkDays()));
        draft.put("nextStep", cut(root.path("nextStep").asText("").trim(), 300));
        draft.put("changeSummary", cut(root.path("changeSummary").asText("").trim(), 300));

        List<String> remaining = new ArrayList<>();
        if (root.path("remainingQuestions").isArray()) {
            for (JsonNode n : root.path("remainingQuestions")) {
                String s = n.asText("").trim();
                if (!s.isEmpty()) remaining.add(cut(s, 160));
            }
        }
        draft.put("remainingQuestions", remaining);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("draft", draft);
        out.put("model", ai.getModel());

        if (Boolean.TRUE.equals(req != null ? req.apply() : null)) {
            ApplyRefineRequest applyReq = new ApplyRefineRequest(
                    (String) draft.get("category"),
                    (String) draft.get("title"),
                    (String) draft.get("painPoint"),
                    (String) draft.get("detail"),
                    (String) draft.get("acceptanceCriteria"),
                    (String) draft.get("priority"),
                    (String) draft.get("reqType"),
                    (BigDecimal) draft.get("workDays"),
                    (String) draft.get("nextStep"),
                    cur.getStatus(),
                    validAnswers,
                    extra,
                    (String) draft.get("changeSummary")
            );
            out.put("requirement", applyRefine(requirementId, applyReq));
        }
        return out;
    }

    /** 将人工复核后的深化结果正式写入需求，并追加一轮 qa_history_json。 */
    public Requirement applyRefine(Long requirementId, ApplyRefineRequest req) {
        Requirement cur = requirementService.get(requirementId);
        if (req == null) throw new BizException("修订内容不能为空");

        if (req.category() != null && !req.category().isBlank()) cur.setCategory(cut(req.category(), 64));
        if (req.title() != null && !req.title().isBlank()) cur.setTitle(cut(req.title(), 300));
        if (req.painPoint() != null) cur.setPainPoint(cut(req.painPoint(), 2000));
        if (req.detail() != null) cur.setDetail(cut(req.detail(), 4000));
        if (req.acceptanceCriteria() != null) cur.setAcceptanceCriteria(cut(req.acceptanceCriteria(), 2000));
        if (req.priority() != null && !req.priority().isBlank()) cur.setPriority(normalizePriority(req.priority()));
        if (req.reqType() != null && !req.reqType().isBlank()) cur.setReqType(normalizeType(req.reqType()));
        if (req.workDays() != null) cur.setWorkDays(req.workDays());
        if (req.nextStep() != null) cur.setNextStep(cut(req.nextStep(), 300));
        if (req.status() != null && !req.status().isBlank()) cur.setStatus(req.status().trim().toUpperCase(Locale.ROOT));

        List<QaPair> validAnswers = filterAnswers(req.answers());
        String extra = req.extraSupplement() == null ? "" : req.extraSupplement().strip();
        if (!validAnswers.isEmpty() || !extra.isEmpty() || (req.changeSummary() != null && !req.changeSummary().isBlank())) {
            cur.setQaHistoryJson(appendQaHistory(cur.getQaHistoryJson(), validAnswers, extra, req.changeSummary()));
        }
        return requirementService.update(requirementId, cur);
    }

    /** 纯函数：向现有 qa_history_json 追加一轮问答深化记录。 */
    public String appendQaHistory(String existingJson, List<QaPair> answers, String extraSupplement, String changeSummary) {
        ArrayNode arr;
        try {
            JsonNode parsed = (existingJson == null || existingJson.isBlank()) ? null : json.readTree(existingJson);
            arr = (parsed != null && parsed.isArray()) ? (ArrayNode) parsed : json.createArrayNode();
        } catch (Exception e) {
            arr = json.createArrayNode();
        }
        ObjectNode round = json.createObjectNode();
        round.put("round", arr.size() + 1);
        round.put("createdAt", OffsetDateTime.now().toString());
        try {
            AuthUser u = CurrentUser.get();
            round.put("operator", u.displayName() != null ? u.displayName() : u.username());
        } catch (Exception ignored) {
            round.put("operator", "system");
        }
        if (changeSummary != null && !changeSummary.isBlank()) {
            round.put("changeSummary", cut(changeSummary, 300));
        }
        if (extraSupplement != null && !extraSupplement.isBlank()) {
            round.put("extraSupplement", cut(extraSupplement, 1500));
        }
        ArrayNode qaArr = round.putArray("qa");
        if (answers != null) {
            for (QaPair p : answers) {
                ObjectNode qn = json.createObjectNode();
                if (p.dimension() != null) qn.put("dimension", cut(p.dimension(), 40));
                qn.put("question", cut(p.question(), 300));
                qn.put("answer", cut(p.answer(), 1000));
                qaArr.add(qn);
            }
        }
        arr.add(round);
        try {
            return json.writeValueAsString(arr);
        } catch (Exception e) {
            return existingJson;
        }
    }

    public String formatQaHistory(String qaHistoryJson) {
        if (qaHistoryJson == null || qaHistoryJson.isBlank()) return "";
        try {
            JsonNode arr = json.readTree(qaHistoryJson);
            if (!arr.isArray() || arr.isEmpty()) return "";
            StringBuilder sb = new StringBuilder();
            for (JsonNode round : arr) {
                sb.append("- 第").append(round.path("round").asInt(1)).append("轮深化");
                String cs = round.path("changeSummary").asText("");
                if (!cs.isBlank()) sb.append("（").append(cs).append("）");
                sb.append("\n");
                if (round.path("qa").isArray()) {
                    for (JsonNode item : round.path("qa")) {
                        sb.append("  问：").append(item.path("question").asText(""))
                                .append(" → 答：").append(item.path("answer").asText("")).append("\n");
                    }
                }
                String extra = round.path("extraSupplement").asText("");
                if (!extra.isBlank()) sb.append("  补充：").append(extra).append("\n");
            }
            return sb.toString().trim();
        } catch (Exception e) {
            return "";
        }
    }

    private String buildClientContext(Long clientId, Long excludeReqId) {
        StringBuilder sb = new StringBuilder();
        Client c = clientMapper.selectById(clientId);
        if (c != null) {
            sb.append("客户：").append(c.getName());
            if (c.getIndustry() != null) sb.append(" | 行业：").append(c.getIndustry());
            if (c.getScale() != null) sb.append(" | 规模：").append(c.getScale());
            sb.append("\n");
        }
        ClientProfile profile = profileMapper.selectOne(new QueryWrapper<ClientProfile>()
                .eq("client_id", clientId)
                .orderByDesc("version")
                .last("limit 1"));
        if (profile != null) {
            if (profile.getSummary() != null) sb.append("画像摘要：").append(cut(profile.getSummary(), 240)).append("\n");
            if (profile.getTechStack() != null) sb.append("现有系统/技术栈：").append(cut(profile.getTechStack(), 200)).append("\n");
        }
        List<Requirement> siblings = requirementMapper.selectList(new QueryWrapper<Requirement>()
                .eq("client_id", clientId)
                .ne("id", excludeReqId)
                .orderByDesc("updated_at")
                .last("limit 15"));
        if (!siblings.isEmpty()) {
            sb.append("同客户其他需求：");
            List<String> titles = siblings.stream().map(Requirement::getTitle).filter(Objects::nonNull).toList();
            sb.append(String.join("；", titles));
        }
        return sb.toString().trim();
    }

    private static List<QaPair> filterAnswers(List<QaPair> raw) {
        if (raw == null) return List.of();
        List<QaPair> out = new ArrayList<>();
        for (QaPair p : raw) {
            if (p == null) continue;
            if (p.answer() == null || p.answer().isBlank()) continue;
            String q = p.question() == null ? "" : p.question().strip();
            out.add(new QaPair(p.dimension(), q, p.answer().strip()));
        }
        return out;
    }

    private static BigDecimal parseWorkDays(JsonNode node, BigDecimal fallback) {
        if (node == null || node.isMissingNode() || node.isNull()) return fallback;
        try {
            BigDecimal v = node.isNumber() ? node.decimalValue() : new BigDecimal(node.asText().trim());
            if (v.compareTo(BigDecimal.ZERO) < 0) return BigDecimal.ZERO;
            if (v.compareTo(new BigDecimal("999")) > 0) return new BigDecimal("999");
            return v;
        } catch (Exception e) {
            return fallback;
        }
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

    private static String nonBlank(String primary, String fallback, String def) {
        if (primary != null && !primary.isBlank()) return primary.strip();
        if (fallback != null && !fallback.isBlank()) return fallback.strip();
        return def;
    }

    private static String orDash(String s) {
        return (s == null || s.isBlank()) ? "（未填写）" : s.strip();
    }

    private static String cut(String s, int max) {
        if (s == null) return null;
        String t = s.strip();
        return t.length() <= max ? t : t.substring(0, max);
    }
}
