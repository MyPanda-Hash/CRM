package com.crm.ai;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.crm.common.BizException;
import com.crm.entity.Client;
import com.crm.entity.ClientProfile;
import com.crm.entity.Contract;
import com.crm.entity.Proposal;
import com.crm.entity.ProposalTemplate;
import com.crm.entity.Requirement;
import com.crm.mapper.ClientMapper;
import com.crm.mapper.ClientProfileMapper;
import com.crm.mapper.ProposalMapper;
import com.crm.mapper.RequirementMapper;
import com.crm.security.AuthUser;
import com.crm.security.CurrentUser;
import com.crm.service.CodeGenerator;
import com.crm.service.ContractService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;

/**
 * AI 方案撰写（PMP 六大模块 + 双版本输出 + 同步 PPT 演示稿）、多版本软硬件分列报价调整、导出与一键转合同草稿服务。
 */
@Service
public class ProposalService {

    private static final Logger log = LoggerFactory.getLogger(ProposalService.class);
    private static final BigDecimal DEFAULT_DAILY_RATE = new BigDecimal("1500");

    private static final String PROPOSAL_SYSTEM = """
            你是资深企业软件售前方案总监与 PMP 项目管理专家。你的任务是严格按照指定模板的六大模块框架，
            根据客户的开放需求、问题点与深化问答，撰写一份可直接用于高层汇报与商务报价的专业方案。
            必须贯穿以下原则：
            1) 遵循 PMP 项目管理体系规范（范围基线、WBS 里程碑、干系人职责、风险与变更管控）；
            2) 站到管理层视角体现「匹配未来目标」「价值理解」「持续经营进步」；
            3) 第五章客户交流版聚焦业务架构、流程闭环、模块清单、硬件集成与验收边界，不展开具体数据库建表字段、核心算法公式或接口报文细则；
            4) 第六章收费项必须区分 SOFTWARE（软件定制开发）/ HARDWARE（硬件设备与集成）/ SERVICE（实施部署与培训服务）三大类，并与客户问题点一一呼应；
            5) 严禁在生成的任何标题、正文、表格或备注中出现“留一手”“不留手”“防比价”“刻意隐藏”等内部策略性敏感字眼。
            严格输出合法 JSON 对象，不要 markdown 代码块或多余文字。
            """;

    private static final String INTERNAL_AND_PPT_SYSTEM = """
            你是资深系统架构师与售前演讲顾问。你需要根据已确定的客户方案与开放需求，一次性完成最多三项输出：
            1) 第五章「内部交流版技术实现与开发规格」：供内部研发与实施团队评估交付，完整给出技术架构选型、核心数据模型与表设计、核心算法与业务规则、接口契约、硬件通信协议、部署拓扑、PMP WBS 工作包分解及技术风险对策；
            2) 面向客户决策层的「PPT 汇报演示稿大纲（8-10 页正文）」：紧扣 PMP 六大模块、关键痛点、分期持续经营产出、软硬件方案框架与商务报价，每页包含精炼要点、核心指标与口语化演讲词（严禁出现任何内部策略性敏感字眼）；
            3) 面向决策层与业务方的「方案全景结构图（Markmap 思维导图 Markdown 大纲）」：高度浓缩、一图看懂方案定位、核心业务闭环、特色能力、核心价值与实施评估要点，每个叶节点尽量控制在 24 字以内，采用「模块：关键词1、关键词2、关键词3」短语式写法，严禁出现任何内部策略性敏感字眼。
            严格输出合法 JSON 对象，不要 markdown 代码块。
            """;

    private final ProposalMapper mapper;
    private final ClientMapper clientMapper;
    private final ClientProfileMapper profileMapper;
    private final RequirementMapper requirementMapper;
    private final RequirementRefineService refineService;
    private final ProposalTemplateService templateService;
    private final ContractService contractService;
    private final CodeGenerator codeGenerator;
    private final AiClient ai;
    private final ObjectMapper json = new ObjectMapper();

    public ProposalService(ProposalMapper mapper,
                           ClientMapper clientMapper,
                           ClientProfileMapper profileMapper,
                           RequirementMapper requirementMapper,
                           RequirementRefineService refineService,
                           ProposalTemplateService templateService,
                           ContractService contractService,
                           CodeGenerator codeGenerator,
                           AiClient ai) {
        this.mapper = mapper;
        this.clientMapper = clientMapper;
        this.profileMapper = profileMapper;
        this.requirementMapper = requirementMapper;
        this.refineService = refineService;
        this.templateService = templateService;
        this.contractService = contractService;
        this.codeGenerator = codeGenerator;
        this.ai = ai;
    }

    public record GenerateRequest(Long clientId, Long projectId, Long templateId,
                                  List<Long> requirementIds, String title,
                                  BigDecimal defaultDailyRate, BigDecimal taxRate,
                                  String extraInstructions,
                                  Boolean includeInternalSpec, Boolean includePpt,
                                  Boolean includeMindmap) {
    }

    public record SaveRequest(Long projectId, Long templateId, String title, String status,
                              String background, String sectionsJson, String pptOutlineJson,
                              String requirementIdsJson, String pricingItemsJson, String scheduleJson,
                              String notesJson, String currency, BigDecimal taxRate,
                              BigDecimal discountAmount, String paymentTerms) {
    }

    public record CloneRequest(String title) {
    }

    public record CreateContractRequest(Long projectId, String title, String paymentTerms,
                                        LocalDate startDate, LocalDate endDate, String remark) {
    }

    public record ExportFile(String filename, String contentType, byte[] bytes) {
    }

    public List<Proposal> listByClient(Long clientId) {
        CurrentUser.assertCanRead(clientId);
        return mapper.selectList(new QueryWrapper<Proposal>()
                .eq("client_id", clientId)
                .orderByDesc("version"));
    }

    public Proposal get(Long id) {
        Proposal p = mapper.selectById(id);
        if (p == null) throw new BizException(HttpStatus.NOT_FOUND, "方案不存在");
        CurrentUser.assertCanRead(p.getClientId());
        return p;
    }

    /** 手工创建空白/基于模板的自定义方案版本。 */
    public Proposal createManual(Long clientId, SaveRequest req) {
        if (clientId == null) throw new BizException("缺少 clientId");
        CurrentUser.assertCanRead(clientId);
        Client client = clientMapper.selectById(clientId);
        if (client == null) throw new BizException(HttpStatus.NOT_FOUND, "客户不存在");

        ProposalTemplate tpl = templateService.resolveOrDefault(req != null ? req.templateId() : null);
        Proposal p = new Proposal();
        p.setClientId(clientId);
        p.setProjectId(req != null ? req.projectId() : null);
        p.setTemplateId(tpl.getId());
        p.setVersion(nextVersion(clientId));
        p.setTitle(nonBlank(req != null ? req.title() : null, client.getName() + " 实施方案与报价"));
        p.setStatus("DRAFT");
        p.setBackground(req != null && req.background() != null ? req.background() : "");
        p.setSectionsJson(nonBlank(req != null ? req.sectionsJson() : null, emptySectionsJson()));
        p.setPptOutlineJson(nonBlank(req != null ? req.pptOutlineJson() : null, "[]"));
        p.setRequirementIdsJson(nonBlank(req != null ? req.requirementIdsJson() : null, "[]"));
        p.setCurrency(nonBlank(req != null ? req.currency() : null, "CNY"));
        p.setPaymentTerms(nonBlank(req != null ? req.paymentTerms() : null,
                nonBlank(tpl.getDefaultPaymentTerms(), "合同签订付 30%，试运行上线付 40%，终验合格付 30%")));

        String defaultNotes = (req != null && req.notesJson() != null)
                ? req.notesJson()
                : nonBlank(tpl.getDefaultNotesJson(), "[]");
        applyCalculatedFields(p,
                req != null ? req.pricingItemsJson() : "[]",
                req != null ? req.scheduleJson() : "[]",
                defaultNotes,
                req != null ? req.discountAmount() : BigDecimal.ZERO,
                req != null && req.taxRate() != null ? req.taxRate() : tpl.getDefaultTaxRate());

        AuthUser user = CurrentUser.get();
        p.setCreatedBy(user.id());
        p.setUpdatedBy(user.id());
        p.setCreatedAt(OffsetDateTime.now());
        p.setUpdatedAt(OffsetDateTime.now());
        mapper.insert(p);
        return p;
    }

    /**
     * AI 按选定模板撰写 PMP 六大模块方案：
     * 第 1 段生成客户交流版 + 软硬件分列报价 + PMP 实施排期 + 注意事项；
     * 第 2 段同步生成内部交流版技术细则 + 10-12 页 PPT 汇报大纲。
     */
    public Proposal generate(GenerateRequest req) {
        if (req == null || req.clientId() == null) throw new BizException("请先选择客户");
        CurrentUser.assertCanRead(req.clientId());
        if (!ai.enabled()) {
            throw new BizException(HttpStatus.SERVICE_UNAVAILABLE, "AI 未配置：缺少 crm.ai.base-url 或 crm.ai.api-key");
        }
        Client client = clientMapper.selectById(req.clientId());
        if (client == null) throw new BizException(HttpStatus.NOT_FOUND, "客户不存在");

        List<Requirement> reqs = resolveRequirements(req.clientId(), req.requirementIds());
        if (reqs.isEmpty()) {
            throw new BizException("该客户当前没有可用于编写方案的开放需求，请先收集并归类需求");
        }

        ProposalTemplate tpl = templateService.resolveOrDefault(req.templateId());
        BigDecimal dailyRate = (req.defaultDailyRate() != null && req.defaultDailyRate().compareTo(BigDecimal.ZERO) > 0)
                ? req.defaultDailyRate()
                : (tpl.getDefaultDailyRate() != null ? tpl.getDefaultDailyRate() : DEFAULT_DAILY_RATE);
        BigDecimal taxRate = req.taxRate() != null
                ? req.taxRate()
                : (tpl.getDefaultTaxRate() != null ? tpl.getDefaultTaxRate() : BigDecimal.ZERO);

        String clientContext = buildClientBlock(client);
        String reqContext = buildRequirementsBlock(reqs);

        // ===== Call 1: 六大模块（客户交流版）+ 软硬件服务分列报价 + PMP 排期 + 注意事项 =====
        String prompt1 = buildPrimaryPrompt(tpl, clientContext, reqContext, dailyRate, req.title(), req.extraInstructions());
        String raw1 = ai.complete(PROPOSAL_SYSTEM, prompt1, 5200, 0.2);
        JsonNode root1 = AiJson.parse(raw1);
        if (root1 == null || !root1.isObject()) {
            throw new BizException(HttpStatus.BAD_GATEWAY, "AI 返回格式异常，无法解析方案内容，请重试");
        }

        ObjectNode sections = normalizeSections(root1.path("sections"), root1.path("background").asText(""));
        ArrayNode pricingItems = normalizeAiPricingItems(root1.path("pricingItems"), dailyRate);
        ArrayNode schedule = normalizeSchedule(root1.path("schedule"));
        ArrayNode notes = mergeNotes(normalizeNotes(root1.path("notes")), tpl.getDefaultNotesJson());

        String title = cut(nonBlank(req.title(), nonBlank(root1.path("title").asText(""), client.getName() + " 信息化解决方案与报价")), 300);
        String background = cut(nonBlank(root1.path("background").asText(""),
                sections.path("ch1_background").path("clientBackground").asText("")), 4000);
        String paymentTerms = cut(nonBlank(root1.path("paymentTerms").asText(""),
                nonBlank(tpl.getDefaultPaymentTerms(), "合同签订付 30%，试运行上线付 40%，项目验收付 30%")), 500);

        // ===== Call 2: 同步生成内部交流版技术细则 + PPT 汇报大纲 + 方案全景结构图（失败不阻断主方案保存）=====
        boolean wantInternal = !Boolean.FALSE.equals(req.includeInternalSpec());
        boolean wantPpt = !Boolean.FALSE.equals(req.includePpt());
        boolean wantMindmap = !Boolean.FALSE.equals(req.includeMindmap());
        ArrayNode pptOutline = json.createArrayNode();
        String mindmapMarkdown = "";
        if (wantInternal || wantPpt || wantMindmap) {
            try {
                String prompt2 = buildInternalAndPptPrompt(title, clientContext, reqContext, sections, pricingItems, schedule,
                        wantInternal, wantPpt, wantMindmap);
                String raw2 = ai.complete(INTERNAL_AND_PPT_SYSTEM, prompt2, 5400, 0.2);
                JsonNode root2 = AiJson.parse(raw2);
                if (root2 != null && root2.isObject()) {
                    if (wantInternal && root2.path("ch5_solution_internal").isObject()) {
                        sections.set("ch5_solution_internal", normalizeInternalSpec(root2.path("ch5_solution_internal")));
                    }
                    if (wantPpt && root2.path("pptOutline").isArray()) {
                        pptOutline = normalizePptOutline(root2.path("pptOutline"));
                    }
                    if (wantMindmap && !root2.path("mindmapMarkdown").asText("").isBlank()) {
                        mindmapMarkdown = normalizeMindmapMarkdown(root2.path("mindmapMarkdown").asText(""), title);
                    }
                }
            } catch (Exception e) {
                log.warn("同步生成内部交流版技术细则/PPT/结构图未完全成功，已保留主方案: {}", e.getMessage());
            }
        }
        if (wantMindmap) {
            if (mindmapMarkdown.isBlank()) {
                mindmapMarkdown = buildFallbackMindmap(title, sections, pricingItems, schedule);
            }
            sections.put("mindmapMarkdown", mindmapMarkdown);
        }

        Proposal p = new Proposal();
        p.setClientId(req.clientId());
        p.setProjectId(req.projectId());
        p.setTemplateId(tpl.getId());
        p.setVersion(nextVersion(req.clientId()));
        p.setTitle(title);
        p.setStatus("DRAFT");
        p.setBackground(background);
        p.setPaymentTerms(paymentTerms);
        p.setCurrency("CNY");
        p.setModel(ai.getModel());

        try {
            List<Long> ids = reqs.stream().map(Requirement::getId).toList();
            p.setRequirementIdsJson(json.writeValueAsString(ids));
            p.setSectionsJson(json.writeValueAsString(sections));
            p.setPptOutlineJson(json.writeValueAsString(pptOutline));
            applyCalculatedFields(p,
                    json.writeValueAsString(pricingItems),
                    json.writeValueAsString(schedule),
                    json.writeValueAsString(notes),
                    BigDecimal.ZERO,
                    taxRate);
        } catch (Exception e) {
            throw new BizException("方案数据序列化失败：" + e.getMessage());
        }

        AuthUser user = CurrentUser.get();
        p.setCreatedBy(user.id());
        p.setUpdatedBy(user.id());
        p.setCreatedAt(OffsetDateTime.now());
        p.setUpdatedAt(OffsetDateTime.now());
        mapper.insert(p);
        return p;
    }

    /** 单独补生成或刷新「内部交流版」技术规格细则。 */
    public Proposal regenerateInternalSpec(Long id) {
        Proposal p = get(id);
        if (!ai.enabled()) throw new BizException(HttpStatus.SERVICE_UNAVAILABLE, "AI 未配置");
        Client client = clientMapper.selectById(p.getClientId());
        List<Requirement> reqs = resolveRequirements(p.getClientId(), parseLongList(p.getRequirementIdsJson()));
        ObjectNode sections = parseJsonObject(p.getSectionsJson());
        JsonNode pricing = parseJsonArray(p.getPricingItemsJson());
        JsonNode schedule = parseJsonArray(p.getScheduleJson());

        String prompt = buildInternalAndPptPrompt(p.getTitle(), buildClientBlock(client), buildRequirementsBlock(reqs),
                sections, pricing, schedule, true, false, false);
        String raw = ai.complete(INTERNAL_AND_PPT_SYSTEM, prompt, 3600, 0.2);
        JsonNode root = AiJson.parse(raw);
        if (root == null || !root.path("ch5_solution_internal").isObject()) {
            throw new BizException(HttpStatus.BAD_GATEWAY, "AI 未能生成内部交流版技术规格，请重试");
        }
        sections.set("ch5_solution_internal", normalizeInternalSpec(root.path("ch5_solution_internal")));
        try {
            p.setSectionsJson(json.writeValueAsString(sections));
        } catch (Exception e) {
            throw new BizException("内部规格序列化失败");
        }
        p.setUpdatedBy(CurrentUser.get().id());
        p.setUpdatedAt(OffsetDateTime.now());
        mapper.updateById(p);
        return p;
    }

    /** 根据当前最新方案与调价后的报价，重新同步生成 PPT 汇报大纲。 */
    public Proposal regeneratePpt(Long id) {
        Proposal p = get(id);
        if (!ai.enabled()) throw new BizException(HttpStatus.SERVICE_UNAVAILABLE, "AI 未配置");
        Client client = clientMapper.selectById(p.getClientId());
        List<Requirement> reqs = resolveRequirements(p.getClientId(), parseLongList(p.getRequirementIdsJson()));
        ObjectNode sections = parseJsonObject(p.getSectionsJson());
        JsonNode pricing = parseJsonArray(p.getPricingItemsJson());
        JsonNode schedule = parseJsonArray(p.getScheduleJson());

        String prompt = buildInternalAndPptPrompt(p.getTitle(), buildClientBlock(client), buildRequirementsBlock(reqs),
                sections, pricing, schedule, false, true, false);
        String raw = ai.complete(INTERNAL_AND_PPT_SYSTEM, prompt, 3600, 0.2);
        JsonNode root = AiJson.parse(raw);
        if (root == null || !root.path("pptOutline").isArray()) {
            throw new BizException(HttpStatus.BAD_GATEWAY, "AI 未能生成 PPT 汇报大纲，请重试");
        }
        try {
            p.setPptOutlineJson(json.writeValueAsString(normalizePptOutline(root.path("pptOutline"))));
        } catch (Exception e) {
            throw new BizException("PPT 大纲序列化失败");
        }
        p.setUpdatedBy(CurrentUser.get().id());
        p.setUpdatedAt(OffsetDateTime.now());
        mapper.updateById(p);
        return p;
    }

    /** 根据当前最新方案正文与报价排期，由 AI 重新提炼方案全景结构图（Markmap Markdown 大纲）。 */
    public Proposal regenerateMindmap(Long id) {
        Proposal p = get(id);
        if (!ai.enabled()) throw new BizException(HttpStatus.SERVICE_UNAVAILABLE, "AI 未配置");
        Client client = clientMapper.selectById(p.getClientId());
        List<Requirement> reqs = resolveRequirements(p.getClientId(), parseLongList(p.getRequirementIdsJson()));
        ObjectNode sections = parseJsonObject(p.getSectionsJson());
        JsonNode pricing = parseJsonArray(p.getPricingItemsJson());
        JsonNode schedule = parseJsonArray(p.getScheduleJson());

        String prompt = buildInternalAndPptPrompt(p.getTitle(), buildClientBlock(client), buildRequirementsBlock(reqs),
                sections, pricing, schedule, false, false, true);
        String raw = ai.complete(INTERNAL_AND_PPT_SYSTEM, prompt, 2400, 0.2);
        JsonNode root = AiJson.parse(raw);
        String md = root == null ? "" : normalizeMindmapMarkdown(root.path("mindmapMarkdown").asText(""), p.getTitle());
        if (md.isBlank()) {
            md = buildFallbackMindmap(p.getTitle(), sections, pricing, schedule);
        }
        sections.put("mindmapMarkdown", md);
        try {
            p.setSectionsJson(json.writeValueAsString(sections));
        } catch (Exception e) {
            throw new BizException("结构图大纲序列化失败");
        }
        p.setUpdatedBy(CurrentUser.get().id());
        p.setUpdatedAt(OffsetDateTime.now());
        mapper.updateById(p);
        return p;
    }

    /** 保存销售对六大模块正文、内部规格、PPT 大纲、收费项报价、排期表与注意事项的调整。 */
    public Proposal save(Long id, SaveRequest req) {
        Proposal cur = get(id);
        if (req == null) throw new BizException("请求体为空");
        if (req.projectId() != null) cur.setProjectId(req.projectId());
        if (req.templateId() != null) cur.setTemplateId(req.templateId());
        if (req.title() != null && !req.title().isBlank()) cur.setTitle(cut(req.title(), 300));
        if (req.status() != null && !req.status().isBlank()) cur.setStatus(normalizeStatus(req.status()));
        if (req.background() != null) cur.setBackground(cut(req.background(), 4000));
        if (req.sectionsJson() != null) cur.setSectionsJson(req.sectionsJson());
        if (req.pptOutlineJson() != null) cur.setPptOutlineJson(req.pptOutlineJson());
        if (req.requirementIdsJson() != null) cur.setRequirementIdsJson(req.requirementIdsJson());
        if (req.currency() != null && !req.currency().isBlank()) cur.setCurrency(req.currency().trim().toUpperCase(Locale.ROOT));
        if (req.paymentTerms() != null) cur.setPaymentTerms(cut(req.paymentTerms(), 500));

        applyCalculatedFields(cur,
                req.pricingItemsJson() != null ? req.pricingItemsJson() : cur.getPricingItemsJson(),
                req.scheduleJson() != null ? req.scheduleJson() : cur.getScheduleJson(),
                req.notesJson() != null ? req.notesJson() : cur.getNotesJson(),
                req.discountAmount() != null ? req.discountAmount() : cur.getDiscountAmount(),
                req.taxRate() != null ? req.taxRate() : cur.getTaxRate());

        cur.setUpdatedBy(CurrentUser.get().id());
        cur.setUpdatedAt(OffsetDateTime.now());
        mapper.updateById(cur);
        return cur;
    }

    /** 复制当前方案为新版本（保留历史报价记录）。 */
    public Proposal cloneVersion(Long id, String newTitle) {
        Proposal src = get(id);
        Proposal copy = new Proposal();
        copy.setClientId(src.getClientId());
        copy.setProjectId(src.getProjectId());
        copy.setTemplateId(src.getTemplateId());
        int v = nextVersion(src.getClientId());
        copy.setVersion(v);
        copy.setTitle(cut(nonBlank(newTitle, src.getTitle() + "（V" + v + "）"), 300));
        copy.setStatus("DRAFT");
        copy.setBackground(src.getBackground());
        copy.setSectionsJson(src.getSectionsJson());
        copy.setPptOutlineJson(src.getPptOutlineJson());
        copy.setRequirementIdsJson(src.getRequirementIdsJson());
        copy.setPricingItemsJson(src.getPricingItemsJson());
        copy.setScheduleJson(src.getScheduleJson());
        copy.setNotesJson(src.getNotesJson());
        copy.setCurrency(src.getCurrency());
        copy.setTaxRate(src.getTaxRate());
        copy.setSoftwareSubtotal(src.getSoftwareSubtotal());
        copy.setHardwareSubtotal(src.getHardwareSubtotal());
        copy.setServiceSubtotal(src.getServiceSubtotal());
        copy.setSubtotalAmount(src.getSubtotalAmount());
        copy.setDiscountAmount(src.getDiscountAmount());
        copy.setTotalAmount(src.getTotalAmount());
        copy.setTotalDays(src.getTotalDays());
        copy.setPaymentTerms(src.getPaymentTerms());
        copy.setContractId(null);
        copy.setModel(src.getModel());
        AuthUser user = CurrentUser.get();
        copy.setCreatedBy(user.id());
        copy.setUpdatedBy(user.id());
        copy.setCreatedAt(OffsetDateTime.now());
        copy.setUpdatedAt(OffsetDateTime.now());
        mapper.insert(copy);
        return copy;
    }

    public void delete(Long id) {
        get(id);
        mapper.deleteById(id);
    }

    /** 方案确认后一键生成合同草稿写入现有 crm_contract 表，并关联回方案。 */
    public Map<String, Object> createContractDraft(Long id, CreateContractRequest req) {
        Proposal p = get(id);
        Contract c = new Contract();
        c.setClientId(p.getClientId());
        c.setProjectId(req != null && req.projectId() != null ? req.projectId() : p.getProjectId());
        c.setCode(codeGenerator.nextContractCode());
        c.setTitle(cut(nonBlank(req != null ? req.title() : null, p.getTitle()), 300));
        c.setAmount(p.getTotalAmount());
        c.setStatus("DRAFT");
        c.setPaymentTerms(cut(nonBlank(req != null ? req.paymentTerms() : null, p.getPaymentTerms()), 500));
        if (req != null) {
            c.setStartDate(req.startDate());
            c.setEndDate(req.endDate());
        }
        String autoRemark = buildContractRemark(p);
        String finalRemark = (req != null && req.remark() != null && !req.remark().isBlank())
                ? req.remark().strip()
                : autoRemark;
        c.setRemark(cut(finalRemark, 2000));

        Contract saved = contractService.create(c);

        p.setContractId(saved.getId());
        p.setStatus("CONFIRMED");
        p.setUpdatedBy(CurrentUser.get().id());
        p.setUpdatedAt(OffsetDateTime.now());
        mapper.updateById(p);

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("proposal", p);
        res.put("contract", saved);
        return res;
    }

    public ExportFile export(Long id, String format, String audience) {
        Proposal p = get(id);
        Client client = clientMapper.selectById(p.getClientId());
        boolean internal = "internal".equalsIgnoreCase(audience);
        String suffix = internal ? "-内部交流版" : "-客户交流版";
        String baseName = sanitizeFilename((client != null ? client.getName() + "-" : "")
                + p.getTitle() + "-V" + (p.getVersion() == null ? 1 : p.getVersion()));

        if ("pptx".equalsIgnoreCase(format) || "ppt".equalsIgnoreCase(format)) {
            byte[] bytes = ProposalPptxExporter.toPptx(p, client);
            return new ExportFile(baseName + "-汇报演示.pptx",
                    "application/vnd.openxmlformats-officedocument.presentationml.presentation", bytes);
        }
        if ("doc".equalsIgnoreCase(format) || "word".equalsIgnoreCase(format)) {
            String html = ProposalExporter.toWordHtml(p, client, audience);
            return new ExportFile(baseName + suffix + ".doc", "application/msword; charset=UTF-8",
                    ("\uFEFF" + html).getBytes(StandardCharsets.UTF_8));
        }
        String md = ProposalExporter.toMarkdown(p, client, audience);
        return new ExportFile(baseName + suffix + ".md", "text/markdown; charset=UTF-8",
                md.getBytes(StandardCharsets.UTF_8));
    }

    private void applyCalculatedFields(Proposal p, String pricingJson, String scheduleJson, String notesJson,
                                       BigDecimal discountAmount, BigDecimal taxRate) {
        JsonNode pricingNode = parseJsonArray(pricingJson);
        ProposalPricing.Totals totals = ProposalPricing.recalculate(pricingNode, discountAmount, taxRate);
        JsonNode scheduleNode = parseJsonArray(scheduleJson);
        JsonNode notesNode = parseJsonArray(notesJson);
        try {
            p.setPricingItemsJson(json.writeValueAsString(totals.normalizedItems()));
            p.setScheduleJson(json.writeValueAsString(scheduleNode));
            p.setNotesJson(json.writeValueAsString(notesNode));
        } catch (Exception e) {
            throw new BizException("方案数据格式无效");
        }
        p.setSoftwareSubtotal(totals.softwareSubtotal());
        p.setHardwareSubtotal(totals.hardwareSubtotal());
        p.setServiceSubtotal(totals.serviceSubtotal());
        p.setSubtotalAmount(totals.subtotalAmount());
        p.setDiscountAmount(totals.discountAmount());
        p.setTaxRate(totals.taxRate());
        p.setTotalAmount(totals.totalAmount());
        p.setTotalDays(totals.totalDays());
    }

    private List<Requirement> resolveRequirements(Long clientId, List<Long> requirementIds) {
        if (requirementIds != null && !requirementIds.isEmpty()) {
            List<Requirement> picked = requirementMapper.selectBatchIds(new LinkedHashSet<>(requirementIds));
            List<Requirement> valid = new ArrayList<>();
            for (Requirement r : picked) {
                if (r != null && clientId.equals(r.getClientId())) valid.add(r);
            }
            if (!valid.isEmpty()) return valid;
        }
        return requirementMapper.selectList(new QueryWrapper<Requirement>()
                .eq("client_id", clientId)
                .notIn("status", List.of("DONE", "DROPPED", "CLOSED", "DELIVERED"))
                .orderByAsc("category")
                .orderByDesc("updated_at")
                .last("limit 60"));
    }

    private String buildClientBlock(Client client) {
        if (client == null) return "未指定客户";
        ClientProfile profile = profileMapper.selectOne(new QueryWrapper<ClientProfile>()
                .eq("client_id", client.getId())
                .orderByDesc("version")
                .last("limit 1"));
        StringBuilder sb = new StringBuilder();
        sb.append("客户名称：").append(client.getName()).append("\n");
        if (client.getIndustry() != null) sb.append("所属行业：").append(client.getIndustry()).append("\n");
        if (client.getScale() != null) sb.append("企业规模：").append(client.getScale()).append("\n");
        if (client.getRemark() != null) sb.append("客户备注：").append(cut(client.getRemark(), 240)).append("\n");
        if (profile != null) {
            if (profile.getSummary() != null) sb.append("客户画像：").append(cut(profile.getSummary(), 320)).append("\n");
            if (profile.getBusinessTraits() != null) sb.append("业务特征：").append(cut(profile.getBusinessTraits(), 240)).append("\n");
            if (profile.getTechStack() != null) sb.append("现有系统/技术栈：").append(cut(profile.getTechStack(), 220)).append("\n");
            if (profile.getPainPoints() != null) sb.append("画像痛点：").append(cut(profile.getPainPoints(), 240)).append("\n");
            if (profile.getRisks() != null) sb.append("已知风险：").append(cut(profile.getRisks(), 200)).append("\n");
        }
        return sb.toString().trim();
    }

    private String buildRequirementsBlock(List<Requirement> reqs) {
        StringBuilder sb = new StringBuilder();
        int idx = 1;
        for (Requirement r : reqs) {
            sb.append(idx++).append(". [ID=").append(r.getId()).append("]")
                    .append("【").append(nonBlank(r.getCategory(), "通用业务")).append("】")
                    .append(r.getTitle())
                    .append("（优先级:").append(nonBlank(r.getPriority(), "MEDIUM"))
                    .append(", 预估人日:").append(r.getWorkDays() == null ? "待估" : r.getWorkDays().toPlainString())
                    .append("）\n");
            if (r.getPainPoint() != null && !r.getPainPoint().isBlank()) {
                sb.append("   问题点：").append(r.getPainPoint().strip()).append("\n");
            }
            if (r.getDetail() != null && !r.getDetail().isBlank()) {
                sb.append("   需求详情：").append(r.getDetail().strip()).append("\n");
            }
            if (r.getAcceptanceCriteria() != null && !r.getAcceptanceCriteria().isBlank()) {
                sb.append("   验收口径：").append(r.getAcceptanceCriteria().strip()).append("\n");
            }
            String qa = refineService.formatQaHistory(r.getQaHistoryJson());
            if (!qa.isBlank()) {
                sb.append("   深化问答：").append(cut(qa.replace("\n", " | "), 420)).append("\n");
            }
        }
        return sb.toString().trim();
    }

    private String buildPrimaryPrompt(ProposalTemplate tpl, String clientBlock, String reqBlock,
                                      BigDecimal dailyRate, String preferredTitle, String extraInstructions) {
        String tplGuidance = formatTemplateGuidance(tpl);
        return """
                请严格按照【方案模板规范】与 PMP 项目管理体系规范，基于【客户背景】和【开放需求与问题点清单】，
                编写「客户交流版（六大模块）」以及第六章「软硬件与实施服务分列报价、PMP 排期与补充注意事项」。

                参考基准人日单价：%s 元/人日。
                %s
                %s

                严格输出以下 JSON 对象（不要 markdown 代码块）：
                {
                  "title": "方案标题",
                  "background": "200字以内方案摘要",
                  "paymentTerms": "建议付款节点（例如：合同签订付30%%、上线试运行付40%%、终验合格付30%%）",
                  "sections": {
                    "ch1_background": {
                      "industryBackground": "行业背景、竞争格局与数字化升级趋势（120-220字）",
                      "clientBackground": "客户自身发展阶段、业务现状与本次项目契机（120-220字）"
                    },
                    "ch2_business_model": {
                      "currentModel": "客户当前业务经营管理运行模型与瓶颈（120-220字）",
                      "futureStrategy": "客户未来1-3年规划战略与管理升级方向（120-200字）",
                      "targetAlignment": "本方案如何精准「匹配未来目标」支撑业务扩张（100-180字）",
                      "valueUnderstanding": "「价值理解」：将系统建设翻译为降本、增效、风控与持续经营价值（100-180字）"
                    },
                    "ch3_requirements": {
                      "summary": "本次调研梳理出的需求全景概述（80-140字）",
                      "keyPainPoints": [
                        {
                          "title": "关键痛点标题（8-18字）",
                          "problem": "现状具体卡点",
                          "businessImpact": "对效率/成本/交付/风控的直接影响",
                          "severity": "HIGH|MEDIUM"
                        }
                      ],
                      "requirementGroups": [
                        {
                          "category": "业务模块分类",
                          "items": [
                            {"title": "需求标题", "summary": "核心诉求与验收要点（60字内）"}
                          ]
                        }
                      ]
                    },
                    "ch4_roadmap": {
                      "overallStrategy": "遵循 PMP 渐进明细与分期落地策略说明（80-150字）",
                      "phases": [
                        {
                          "phase": "一期（本次签约）",
                          "name": "核心主链路打通与关键痛点解决",
                          "scope": "一期核心交付范围",
                          "budgetEstimate": "预算概算区间（与第六章明细呼应）",
                          "durationHint": "如：6-8周",
                          "businessOutcome": "一期带来的持续经营产出",
                          "kpiMetrics": "可量化经营指标（如核价耗时降60%%、漏单率归零）"
                        }
                      ]
                    },
                    "ch5_solution_client": {
                      "overview": "软硬件总体解决思路与架构概览（面向客户业务与管理视角）",
                      "softwareArchitecture": "软件分层逻辑与扩展性说明（业务视角）",
                      "businessFlow": "端到端核心业务闭环流程说明",
                      "softwareModules": [
                        {
                          "moduleName": "软件模块名",
                          "solvedPainPoint": "对应的关键痛点",
                          "capabilities": "核心功能亮点与操作闭环",
                          "boundary": "交付边界说明（含/不含什么）"
                        }
                      ],
                      "hardwarePlan": [
                        {
                          "deviceType": "硬件/外设类型（如工业PDA/扫码枪/车间看板/工控采集网关；如纯软件可留空数组）",
                          "purpose": "使用场景与解决的问题",
                          "specHint": "建议规格参数范围",
                          "integrationMode": "与软件系统的协同方式"
                        }
                      ],
                      "deliveryBoundary": "明确本次交付边界与接口责任划分",
                      "pmpGovernance": "遵循 PMP 范围/进度/质量/风险/变更/沟通治理机制"
                    }
                  },
                  "pricingItems": [
                    {
                      "costType": "SOFTWARE|HARDWARE|SERVICE",
                      "category": "模块分类",
                      "problemPoint": "直接解决的客户问题点",
                      "requirementIds": [1, 2],
                      "itemName": "收费项名称",
                      "deliverables": "具体改造方案与可验收交付物（60-140字）",
                      "quantity": 5,
                      "unit": "人日|台|套|项",
                      "unitPrice": %s,
                      "remark": "计价说明"
                    }
                  ],
                  "schedule": [
                    {
                      "phase": "阶段一",
                      "name": "启动与需求蓝图（PMP 范围基线）",
                      "period": "第1周 - 第2周",
                      "durationDays": 10,
                      "deliverables": "项目章程、需求蓝图签字单",
                      "owner": "双方联合",
                      "dependency": "客户接口人到位并提供主数据"
                    }
                  ],
                  "notes": [
                    {
                      "category": "前置假设|客户配合|范围边界|硬件说明|验收付款|风险提示",
                      "title": "事项标题",
                      "content": "具体条款说明"
                    }
                  ]
                }

                强约束：
                1. ch3_requirements.keyPainPoints 提炼 3-6 个最核心的「关键痛点 ☆」；ch4_roadmap.phases 规划 2-3 期（一期为本期落地，二/三期体现持续经营产出）。
                2. pricingItems 覆盖全部本期开放需求，且必须清晰区分 costType：SOFTWARE（软件定制）、HARDWARE（若涉及扫码/PDA/看板/设备采集等硬件项则单列，不涉及可不强造）、SERVICE（部署联调、现场培训与上线保障）。
                3. ch5_solution_client 属于客户交流版：聚焦模块能力、业务闭环与交付边界，不展开具体数据库建表字段、核心算法源码公式或底层通信报文细则；正文严禁出现任何内部策略性敏感字眼。

                【方案模板规范】
                %s

                【客户背景】
                %s

                【开放需求与问题点清单】
                %s
                """.formatted(
                dailyRate.toPlainString(),
                preferredTitle != null && !preferredTitle.isBlank() ? "期望方案标题：" + preferredTitle.strip() : "",
                extraInstructions != null && !extraInstructions.isBlank() ? "销售补充要求：" + extraInstructions.strip() : "",
                dailyRate.toPlainString(),
                tplGuidance,
                clientBlock,
                reqBlock
        );
    }

    private String buildInternalAndPptPrompt(String title, String clientBlock, String reqBlock,
                                             ObjectNode sections, JsonNode pricingItems, JsonNode schedule,
                                             boolean wantInternal, boolean wantPpt, boolean wantMindmap) {
        List<String> schemaParts = new ArrayList<>();
        if (wantInternal) {
            schemaParts.add("""
                      "ch5_solution_internal": {
                        "technicalArchitecture": "详细技术架构选型、服务拆分、并发与安全方案（供研发开工）",
                        "dataModelDesign": "核心实体与关键数据库表结构设计思路、索引与数据隔离策略",
                        "coreAlgorithmsAndRules": "核心业务规则引擎、状态机流转、排程/计价/防错算法实现要点",
                        "apiAndIntegrationSpec": "关键 REST/Webhook/ERP/MES 接口契约、鉴权、幂等与重试补偿设计",
                        "hardwareProtocols": "硬件外设接入协议（TCP/MQTT/串口/SDK）、断网缓存与现场异常处理",
                        "deploymentTopology": "推荐服务器配置、容器/网络拓扑、备份与监控方案",
                        "wbsWorkPackages": "按 PMP WBS 分解的具体研发/测试/实施工作包与人日拆分",
                        "devRisksAndMitigations": "关键技术难点、隐性坑点与规避预案"
                      }""");
        }
        if (wantPpt) {
            schemaParts.add("""
                      "pptOutline": [
                        {
                          "pageNo": 1,
                          "section": "章节归属（如：一、背景洞察 / 二、经营模型 / 三、关键痛点 / 四、分期规划 / 五、方案框架 / 六、报价与排期）",
                          "layout": "CONTENT",
                          "title": "单页核心结论式标题（不超过22字）",
                          "subtitle": "一句话副标题（不超过40字）",
                          "bullets": ["要点1（35字内，老板视角）", "要点2", "要点3", "要点4"],
                          "highlightMetric": "右侧大字高亮指标（如：核价效率提升60%% / 3期演进 / 软硬协同，可为空）",
                          "speakerNotes": "给销售/售前的口语化讲演提示词（80-150字）"
                        }
                      ]""");
        }
        if (wantMindmap) {
            schemaParts.add("""
                      "mindmapMarkdown": "# 方案核心简称（8-16字）\\n## 定位\\n- 行业垂直定位（16字内）\\n- 服务核心业务场景\\n- 轻量化边界与差异化定位\\n## 核心业务闭环\\n- 模块A：关键能力1、关键能力2、关键能力3\\n- 模块B：关键能力1、关键能力2、关键能力3\\n## 特色能力\\n- 特色亮点1：具体能力关键词\\n- 软硬协同/AI能力：具体能力关键词\\n## 核心价值\\n- 提效率、降错误、减损耗\\n- 业财打通、实时看经营指标\\n## 落地与评估要点\\n- 分期演进与上线周期节奏\\n- 交付边界、主数据与对接配合"
                    """.stripTrailing());
        }
        String schema = "{\n" + String.join(",\n", schemaParts) + "\n}";

        String summaryCtx;
        try {
            ObjectNode brief = json.createObjectNode();
            brief.set("ch1_background", sections.path("ch1_background"));
            brief.set("ch2_business_model", sections.path("ch2_business_model"));
            brief.set("ch3_keyPainPoints", sections.path("ch3_requirements").path("keyPainPoints"));
            brief.set("ch4_roadmap", sections.path("ch4_roadmap"));
            brief.set("ch5_client", sections.path("ch5_solution_client"));
            brief.set("pricingItems", pricingItems);
            brief.set("schedule", schedule);
            summaryCtx = cut(json.writeValueAsString(brief), 12000);
        } catch (Exception e) {
            summaryCtx = "";
        }

        List<String> reqRules = new ArrayList<>();
        if (wantInternal) {
            reqRules.add("- ch5_solution_internal 面向内部交流版研发与实施团队，详细具体、可直接指导库表、接口契约与 WBS 开发。");
        }
        if (wantPpt) {
            reqRules.add("- pptOutline 生成 8-10 页客户交流版高管汇报内容页（封面页与详细报价/排期表格页由系统自动渲染，不要重复写封面页），覆盖一到六章核心亮点，严禁出现内部策略性敏感字眼。");
        }
        if (wantMindmap) {
            reqRules.add("- mindmapMarkdown 必须输出可直接渲染为横向分支思维导图的纯 Markdown 大纲（用 \\n 换行，不要包 ``` 代码块）：1 个 # 根节点 + 5 个 ## 一级主干（定位 / 核心业务闭环 / 特色能力 / 核心价值 / 落地与评估要点），每个主干下 2-6 条 `- ` 叶节点；叶节点精炼短语化（如「订单：小程序下单、一客一价、自动审单」），每条 8-26 字，严禁长段落或内部策略性敏感字眼。");
        }

        return """
                请围绕方案「%s」，严格按以下 JSON 结构输出（不要 markdown 代码块）：
                %s

                要求：
                %s

                【客户背景】
                %s

                【开放需求与深化问答】
                %s

                【主方案结构与报价排期摘要】
                %s
                """.formatted(
                title,
                schema,
                String.join("\n", reqRules),
                clientBlock,
                reqBlock,
                summaryCtx
        );
    }

    private String formatTemplateGuidance(ProposalTemplate tpl) {
        StringBuilder sb = new StringBuilder();
        sb.append("模板名称：").append(nonBlank(tpl.getName(), "PMP 标准方案模板")).append("\n");
        if (tpl.getIndustry() != null && !tpl.getIndustry().isBlank()) {
            sb.append("适用行业：").append(tpl.getIndustry()).append("\n");
        }
        sb.append("PMP 规范要求：").append(Boolean.FALSE.equals(tpl.getPmpEnabled()) ? "常规项目管理" : "严格遵循 PMP 项目管理体系规范").append("\n");
        if (tpl.getCompanyIntro() != null && !tpl.getCompanyIntro().isBlank()) {
            sb.append("公司/交付口径：").append(tpl.getCompanyIntro()).append("\n");
        }
        JsonNode secs = parseJsonArray(tpl.getSectionsJson());
        if (secs.isArray() && !secs.isEmpty()) {
            sb.append("章节要求：\n");
            for (JsonNode s : secs) {
                if (!s.path("enabled").asBoolean(true)) continue;
                sb.append("- ").append(s.path("title").asText(""))
                        .append("：").append(s.path("guidance").asText("")).append("\n");
            }
        }
        if (tpl.getPromptRules() != null && !tpl.getPromptRules().isBlank()) {
            sb.append("编写心法与附加规则：\n").append(tpl.getPromptRules()).append("\n");
        }
        return sb.toString().trim();
    }

    private ObjectNode normalizeSections(JsonNode raw, String fallbackBg) {
        ObjectNode out = parseJsonObject(emptySectionsJson());
        if (raw == null || !raw.isObject()) {
            ((ObjectNode) out.path("ch1_background")).put("clientBackground", cut(fallbackBg, 2000));
            return out;
        }
        copyTextFields((ObjectNode) out.path("ch1_background"), raw.path("ch1_background"), "industryBackground", "clientBackground");
        if (out.path("ch1_background").path("clientBackground").asText("").isBlank() && fallbackBg != null) {
            ((ObjectNode) out.path("ch1_background")).put("clientBackground", cut(fallbackBg, 2000));
        }
        copyTextFields((ObjectNode) out.path("ch2_business_model"), raw.path("ch2_business_model"),
                "currentModel", "futureStrategy", "targetAlignment", "valueUnderstanding");

        // ch3
        ObjectNode ch3 = (ObjectNode) out.path("ch3_requirements");
        JsonNode r3 = raw.path("ch3_requirements");
        ch3.put("summary", cut(r3.path("summary").asText("").trim(), 1000));
        ArrayNode kps = ch3.putArray("keyPainPoints");
        if (r3.path("keyPainPoints").isArray()) {
            int i = 1;
            for (JsonNode kp : r3.path("keyPainPoints")) {
                if (!kp.isObject() || kp.path("title").asText("").isBlank()) continue;
                ObjectNode n = json.createObjectNode();
                n.put("id", "kp-" + i++);
                n.put("title", cut(kp.path("title").asText(""), 160));
                n.put("problem", cut(kp.path("problem").asText(""), 500));
                n.put("businessImpact", cut(kp.path("businessImpact").asText(""), 400));
                n.put("severity", nonBlank(kp.path("severity").asText(""), "HIGH"));
                kps.add(n);
            }
        }
        ArrayNode grps = ch3.putArray("requirementGroups");
        if (r3.path("requirementGroups").isArray()) {
            for (JsonNode g : r3.path("requirementGroups")) {
                if (!g.isObject()) continue;
                ObjectNode gn = json.createObjectNode();
                gn.put("category", cut(nonBlank(g.path("category").asText(""), "业务模块"), 64));
                ArrayNode its = gn.putArray("items");
                if (g.path("items").isArray()) {
                    for (JsonNode it : g.path("items")) {
                        if (!it.isObject() || it.path("title").asText("").isBlank()) continue;
                        ObjectNode in = json.createObjectNode();
                        in.put("title", cut(it.path("title").asText(""), 200));
                        in.put("summary", cut(it.path("summary").asText(it.path("detail").asText("")), 400));
                        its.add(in);
                    }
                }
                if (!its.isEmpty()) grps.add(gn);
            }
        }

        // ch4
        ObjectNode ch4 = (ObjectNode) out.path("ch4_roadmap");
        JsonNode r4 = raw.path("ch4_roadmap");
        ch4.put("overallStrategy", cut(r4.path("overallStrategy").asText("").trim(), 1200));
        ArrayNode phases = ch4.putArray("phases");
        if (r4.path("phases").isArray()) {
            int i = 1;
            for (JsonNode ph : r4.path("phases")) {
                if (!ph.isObject()) continue;
                ObjectNode pn = json.createObjectNode();
                pn.put("id", "rm-" + i);
                pn.put("phase", cut(nonBlank(ph.path("phase").asText(""), "第" + i + "期"), 40));
                pn.put("name", cut(ph.path("name").asText(""), 140));
                pn.put("scope", cut(ph.path("scope").asText(""), 600));
                pn.put("budgetEstimate", cut(ph.path("budgetEstimate").asText(""), 100));
                pn.put("durationHint", cut(ph.path("durationHint").asText(""), 60));
                pn.put("businessOutcome", cut(ph.path("businessOutcome").asText(""), 500));
                pn.put("kpiMetrics", cut(ph.path("kpiMetrics").asText(""), 300));
                phases.add(pn);
                i++;
            }
        }

        // ch5 client
        ObjectNode ch5c = (ObjectNode) out.path("ch5_solution_client");
        JsonNode r5 = raw.path("ch5_solution_client");
        copyTextFields(ch5c, r5, "overview", "softwareArchitecture", "businessFlow", "deliveryBoundary", "pmpGovernance");
        ArrayNode swMods = ch5c.putArray("softwareModules");
        if (r5.path("softwareModules").isArray()) {
            int i = 1;
            for (JsonNode m : r5.path("softwareModules")) {
                if (!m.isObject() || m.path("moduleName").asText("").isBlank()) continue;
                ObjectNode mn = json.createObjectNode();
                mn.put("id", "sw-" + i++);
                mn.put("moduleName", cut(m.path("moduleName").asText(""), 140));
                mn.put("solvedPainPoint", cut(m.path("solvedPainPoint").asText(""), 300));
                mn.put("capabilities", cut(m.path("capabilities").asText(""), 600));
                mn.put("boundary", cut(m.path("boundary").asText(""), 400));
                swMods.add(mn);
            }
        }
        ArrayNode hwPlan = ch5c.putArray("hardwarePlan");
        if (r5.path("hardwarePlan").isArray()) {
            int i = 1;
            for (JsonNode h : r5.path("hardwarePlan")) {
                if (!h.isObject() || h.path("deviceType").asText("").isBlank()) continue;
                ObjectNode hn = json.createObjectNode();
                hn.put("id", "hw-" + i++);
                hn.put("deviceType", cut(h.path("deviceType").asText(""), 140));
                hn.put("purpose", cut(h.path("purpose").asText(""), 400));
                hn.put("specHint", cut(h.path("specHint").asText(""), 300));
                hn.put("integrationMode", cut(h.path("integrationMode").asText(""), 300));
                hwPlan.add(hn);
            }
        }

        if (raw.path("ch5_solution_internal").isObject()) {
            out.set("ch5_solution_internal", normalizeInternalSpec(raw.path("ch5_solution_internal")));
        }
        if (!raw.path("mindmapMarkdown").asText("").isBlank()) {
            out.put("mindmapMarkdown", normalizeMindmapMarkdown(raw.path("mindmapMarkdown").asText(""), ""));
        }
        return out;
    }

    static String normalizeMindmapMarkdown(String raw, String fallbackTitle) {
        if (raw == null || raw.isBlank()) return "";
        String cleaned = raw.replace("\r\n", "\n").replace("\r", "\n").trim();
        // 去掉模型可能包裹的 ```markdown ... ``` 代码围栏
        if (cleaned.startsWith("```")) {
            int firstNl = cleaned.indexOf('\n');
            if (firstNl > 0) cleaned = cleaned.substring(firstNl + 1);
            if (cleaned.endsWith("```")) cleaned = cleaned.substring(0, cleaned.length() - 3);
            cleaned = cleaned.trim();
        }
        if (cleaned.isEmpty()) return "";
        // 确保首行是 # 根节点标题
        String[] lines = cleaned.split("\n");
        boolean hasH1 = false;
        for (String line : lines) {
            if (line.trim().startsWith("# ")) {
                hasH1 = true;
                break;
            }
        }
        if (!hasH1 && fallbackTitle != null && !fallbackTitle.isBlank()) {
            cleaned = "# " + shortenForNode(fallbackTitle, 20) + "\n" + cleaned;
        }
        return cut(cleaned, 12000);
    }

    /** 根据方案六大模块、报价项与实施排期生成确定性五主干结构图大纲（AI 兜底 & 历史方案兼容）。 */
    static String buildFallbackMindmap(String title, JsonNode sections, JsonNode pricingItems, JsonNode schedule) {
        StringBuilder md = new StringBuilder();
        md.append("# ").append(shortenForNode(nonBlank(title, "项目解决方案全景"), 18)).append("\n");

        JsonNode ch1 = sections == null ? null : sections.path("ch1_background");
        JsonNode ch2 = sections == null ? null : sections.path("ch2_business_model");
        JsonNode ch3 = sections == null ? null : sections.path("ch3_requirements");
        JsonNode ch4 = sections == null ? null : sections.path("ch4_roadmap");
        JsonNode ch5 = sections == null ? null : sections.path("ch5_solution_client");

        // 1. 定位
        md.append("## 定位\n");
        int posCount = 0;
        if (ch5 != null && !ch5.path("overview").asText("").isBlank()) {
            md.append("- ").append(shortenForNode(ch5.path("overview").asText(""), 26)).append("\n");
            posCount++;
        }
        if (ch1 != null && !ch1.path("clientBackground").asText("").isBlank()) {
            md.append("- 现状契机：").append(shortenForNode(ch1.path("clientBackground").asText(""), 22)).append("\n");
            posCount++;
        }
        if (ch2 != null && !ch2.path("targetAlignment").asText("").isBlank()) {
            md.append("- 战略匹配：").append(shortenForNode(ch2.path("targetAlignment").asText(""), 22)).append("\n");
            posCount++;
        }
        if (posCount == 0) {
            md.append("- 面向客户核心业务场景的定制数字化方案\n");
            md.append("- 遵循 PMP 项目管理体系规范落地\n");
        }

        // 2. 核心业务闭环
        md.append("## 核心业务闭环\n");
        int flowCount = 0;
        if (ch5 != null && ch5.path("softwareModules").isArray()) {
            for (JsonNode m : ch5.path("softwareModules")) {
                if (flowCount >= 6) break;
                String name = m.path("moduleName").asText("").trim();
                String cap = m.path("capabilities").asText("").trim();
                if (name.isEmpty()) continue;
                md.append("- ").append(shortenForNode(name, 10));
                if (!cap.isEmpty()) md.append("：").append(shortenForNode(cap, 22));
                md.append("\n");
                flowCount++;
            }
        }
        if (flowCount == 0 && pricingItems != null && pricingItems.isArray()) {
            for (JsonNode it : pricingItems) {
                if (flowCount >= 6) break;
                if (!"SOFTWARE".equalsIgnoreCase(it.path("costType").asText("SOFTWARE"))) continue;
                String name = it.path("itemName").asText("").trim();
                String deliv = it.path("deliverables").asText("").trim();
                if (name.isEmpty()) continue;
                md.append("- ").append(shortenForNode(name, 10));
                if (!deliv.isEmpty()) md.append("：").append(shortenForNode(deliv, 20));
                md.append("\n");
                flowCount++;
            }
        }
        if (flowCount == 0) {
            md.append("- 业务主链路在线化与流程闭环协同\n");
        }

        // 3. 特色能力
        md.append("## 特色能力\n");
        int featCount = 0;
        if (ch5 != null && ch5.path("hardwarePlan").isArray()) {
            for (JsonNode h : ch5.path("hardwarePlan")) {
                if (featCount >= 3) break;
                String dev = h.path("deviceType").asText("").trim();
                String purpose = h.path("purpose").asText("").trim();
                if (dev.isEmpty()) continue;
                md.append("- 软硬协同（").append(shortenForNode(dev, 8)).append("）：")
                        .append(shortenForNode(nonBlank(purpose, "现场采集与实时协同"), 18)).append("\n");
                featCount++;
            }
        }
        if (ch3 != null && ch3.path("keyPainPoints").isArray()) {
            for (JsonNode kp : ch3.path("keyPainPoints")) {
                if (featCount >= 5) break;
                String kTitle = kp.path("title").asText("").trim();
                if (kTitle.isEmpty()) continue;
                md.append("- 痛点攻坚：").append(shortenForNode(kTitle, 20)).append("\n");
                featCount++;
            }
        }
        if (featCount == 0) {
            md.append("- 模块化可扩展架构与精细化权限管控\n");
            md.append("- PMP 范围/进度/质量全周期治理\n");
        }

        // 4. 核心价值
        md.append("## 核心价值\n");
        int valCount = 0;
        if (ch2 != null && !ch2.path("valueUnderstanding").asText("").isBlank()) {
            md.append("- ").append(shortenForNode(ch2.path("valueUnderstanding").asText(""), 26)).append("\n");
            valCount++;
        }
        if (ch4 != null && ch4.path("phases").isArray()) {
            for (JsonNode ph : ch4.path("phases")) {
                if (valCount >= 4) break;
                String pName = ph.path("phase").asText("").trim();
                String kpi = nonBlank(ph.path("kpiMetrics").asText(""), ph.path("businessOutcome").asText(""));
                if (kpi == null || kpi.isBlank()) continue;
                md.append("- ").append(shortenForNode(nonBlank(pName, "阶段产出"), 8))
                        .append("：").append(shortenForNode(kpi, 22)).append("\n");
                valCount++;
            }
        }
        if (valCount == 0) {
            md.append("- 提效率、降错误、减损耗\n");
            md.append("- 业财数据贯通，支撑持续经营决策\n");
        }

        // 5. 落地与评估要点
        md.append("## 落地与评估要点\n");
        int evalCount = 0;
        if (schedule != null && schedule.isArray() && !schedule.isEmpty()) {
            BigDecimal totalDays = BigDecimal.ZERO;
            for (JsonNode s : schedule) {
                totalDays = totalDays.add(parsePositive(s.path("durationDays"), BigDecimal.ZERO));
            }
            md.append("- 实施节奏：").append(schedule.size()).append(" 个里程碑阶段");
            if (totalDays.compareTo(BigDecimal.ZERO) > 0) {
                md.append("（约 ").append(totalDays.stripTrailingZeros().toPlainString()).append(" 天）");
            }
            md.append("\n");
            evalCount++;
        }
        if (ch5 != null && !ch5.path("deliveryBoundary").asText("").isBlank()) {
            md.append("- 交付边界：").append(shortenForNode(ch5.path("deliveryBoundary").asText(""), 22)).append("\n");
            evalCount++;
        }
        if (ch5 != null && !ch5.path("pmpGovernance").asText("").isBlank()) {
            md.append("- 项目治理：").append(shortenForNode(ch5.path("pmpGovernance").asText(""), 22)).append("\n");
            evalCount++;
        }
        if (evalCount == 0) {
            md.append("- 重点关注主数据整理、接口对接与分期验收\n");
        }

        return md.toString().trim();
    }

    private static String shortenForNode(String text, int maxChars) {
        if (text == null) return "";
        String single = text.replaceAll("[\\r\\n]+", " ").replaceAll("\\s+", " ").trim();
        // 优先在句号/分号处截断，保持语义自然
        if (single.length() > maxChars) {
            int punc = -1;
            for (int i = Math.min(maxChars, single.length()) - 1; i >= Math.max(6, maxChars / 2); i--) {
                char c = single.charAt(i);
                if (c == '。' || c == '；' || c == ';' || c == '，' || c == ',') {
                    punc = i;
                    break;
                }
            }
            if (punc > 0) return single.substring(0, punc).trim();
            return single.substring(0, maxChars).trim() + "…";
        }
        return single;
    }

    private ObjectNode normalizeInternalSpec(JsonNode r) {
        ObjectNode out = json.createObjectNode();
        copyTextFields(out, r, "technicalArchitecture", "dataModelDesign", "coreAlgorithmsAndRules",
                "apiAndIntegrationSpec", "hardwareProtocols", "deploymentTopology",
                "wbsWorkPackages", "devRisksAndMitigations");
        return out;
    }

    private ArrayNode normalizePptOutline(JsonNode arr) {
        ArrayNode out = json.createArrayNode();
        if (arr == null || !arr.isArray()) return out;
        int page = 1;
        for (JsonNode n : arr) {
            if (!n.isObject()) continue;
            String title = n.path("title").asText("").trim();
            if (title.isEmpty()) continue;
            ObjectNode s = json.createObjectNode();
            s.put("id", "slide-" + page);
            s.put("pageNo", page++);
            s.put("section", cut(nonBlank(n.path("section").asText(""), "方案汇报"), 40));
            s.put("layout", nonBlank(n.path("layout").asText(""), "CONTENT"));
            s.put("title", cut(title, 120));
            s.put("subtitle", cut(n.path("subtitle").asText(""), 160));
            ArrayNode bullets = s.putArray("bullets");
            if (n.path("bullets").isArray()) {
                for (JsonNode b : n.path("bullets")) {
                    String bt = b.asText("").trim();
                    if (!bt.isEmpty()) bullets.add(cut(bt, 240));
                }
            }
            s.put("highlightMetric", cut(n.path("highlightMetric").asText(""), 80));
            s.put("speakerNotes", cut(n.path("speakerNotes").asText(""), 800));
            out.add(s);
        }
        return out;
    }

    private void copyTextFields(ObjectNode target, JsonNode src, String... keys) {
        if (src == null || !src.isObject()) return;
        for (String k : keys) {
            String val = src.path(k).asText("").trim();
            target.put(k, cut(val, 3000));
        }
    }

    private String emptySectionsJson() {
        return """
                {
                  "ch1_background": {"industryBackground": "", "clientBackground": ""},
                  "ch2_business_model": {"currentModel": "", "futureStrategy": "", "targetAlignment": "", "valueUnderstanding": ""},
                  "ch3_requirements": {"summary": "", "keyPainPoints": [], "requirementGroups": []},
                  "ch4_roadmap": {"overallStrategy": "", "phases": []},
                  "ch5_solution_client": {"overview": "", "softwareArchitecture": "", "businessFlow": "", "softwareModules": [], "hardwarePlan": [], "deliveryBoundary": "", "pmpGovernance": ""},
                  "ch5_solution_internal": {"technicalArchitecture": "", "dataModelDesign": "", "coreAlgorithmsAndRules": "", "apiAndIntegrationSpec": "", "hardwareProtocols": "", "deploymentTopology": "", "wbsWorkPackages": "", "devRisksAndMitigations": ""},
                  "mindmapMarkdown": ""
                }
                """;
    }

    private ArrayNode normalizeAiPricingItems(JsonNode rawArr, BigDecimal defaultDailyRate) {
        ArrayNode out = json.createArrayNode();
        if (rawArr == null || !rawArr.isArray()) return out;
        int idx = 1;
        for (JsonNode n : rawArr) {
            if (n == null || !n.isObject()) continue;
            ObjectNode item = json.createObjectNode();
            String costType = ProposalPricing.normalizeCostType(
                    n.path("costType").asText(""), n.path("category").asText(""), n.path("itemName").asText(""));
            item.put("id", "item-" + idx++);
            item.put("costType", costType);
            item.put("category", cut(nonBlank(n.path("category").asText(""), "核心模块"), 64));
            item.put("problemPoint", cut(n.path("problemPoint").asText("").trim(), 500));
            item.put("itemName", cut(nonBlank(n.path("itemName").asText(""), "定制开发项"), 200));
            item.put("deliverables", cut(n.path("deliverables").asText("").trim(), 1000));
            BigDecimal qty = parsePositive(n.path("quantity"), new BigDecimal("2"));
            BigDecimal price = parsePositive(n.path("unitPrice"), defaultDailyRate);
            item.put("quantity", qty);
            item.put("unit", cut(nonBlank(n.path("unit").asText(""), ProposalPricing.COST_HARDWARE.equals(costType) ? "台" : "人日"), 24));
            item.put("unitPrice", price);
            item.put("discountRate", new BigDecimal("100"));
            item.put("manualOverride", false);
            item.put("remark", cut(n.path("remark").asText("").trim(), 400));
            ArrayNode rids = item.putArray("requirementIds");
            if (n.path("requirementIds").isArray()) {
                for (JsonNode rid : n.path("requirementIds")) {
                    if (rid.canConvertToLong()) rids.add(rid.asLong());
                }
            }
            out.add(item);
        }
        return out;
    }

    private ArrayNode normalizeSchedule(JsonNode rawArr) {
        ArrayNode out = json.createArrayNode();
        if (rawArr == null || !rawArr.isArray()) return out;
        int idx = 1;
        for (JsonNode n : rawArr) {
            if (n == null || !n.isObject()) continue;
            ObjectNode row = json.createObjectNode();
            row.put("id", "phase-" + idx);
            row.put("phase", cut(nonBlank(n.path("phase").asText(""), "阶段" + idx), 40));
            row.put("name", cut(nonBlank(n.path("name").asText(""), "实施任务"), 120));
            row.put("period", cut(n.path("period").asText("").trim(), 60));
            row.put("durationDays", parsePositive(n.path("durationDays"), new BigDecimal("5")));
            row.put("deliverables", cut(n.path("deliverables").asText("").trim(), 500));
            row.put("owner", cut(nonBlank(n.path("owner").asText(""), "双方"), 60));
            row.put("dependency", cut(n.path("dependency").asText("").trim(), 300));
            out.add(row);
            idx++;
        }
        return out;
    }

    private ArrayNode normalizeNotes(JsonNode rawArr) {
        ArrayNode out = json.createArrayNode();
        if (rawArr == null || !rawArr.isArray()) return out;
        int idx = 1;
        for (JsonNode n : rawArr) {
            if (n == null || !n.isObject()) continue;
            String content = n.path("content").asText("").trim();
            if (content.isEmpty()) continue;
            ObjectNode row = json.createObjectNode();
            row.put("id", "note-" + idx++);
            row.put("category", cut(nonBlank(n.path("category").asText(""), "注意事项"), 40));
            row.put("title", cut(nonBlank(n.path("title").asText(""), "补充说明"), 120));
            row.put("content", cut(content, 1000));
            out.add(row);
        }
        return out;
    }

    private ArrayNode mergeNotes(ArrayNode aiNotes, String tplNotesJson) {
        if (!aiNotes.isEmpty()) return aiNotes;
        JsonNode tplNotes = parseJsonArray(tplNotesJson);
        return normalizeNotes(tplNotes);
    }

    private int nextVersion(Long clientId) {
        Proposal latest = mapper.selectOne(new QueryWrapper<Proposal>()
                .eq("client_id", clientId)
                .orderByDesc("version")
                .last("limit 1"));
        return (latest == null || latest.getVersion() == null) ? 1 : latest.getVersion() + 1;
    }

    private String buildContractRemark(Proposal p) {
        JsonNode items = parseJsonArray(p.getPricingItemsJson());
        StringBuilder sb = new StringBuilder();
        sb.append("由方案 V").append(p.getVersion() == null ? 1 : p.getVersion())
                .append("（#").append(p.getId()).append("）自动生成。");
        sb.append("包含 ").append(items.size()).append(" 个收费项（软件 ¥")
                .append(p.getSoftwareSubtotal() == null ? "0" : p.getSoftwareSubtotal().toPlainString())
                .append(" / 硬件 ¥").append(p.getHardwareSubtotal() == null ? "0" : p.getHardwareSubtotal().toPlainString())
                .append(" / 服务 ¥").append(p.getServiceSubtotal() == null ? "0" : p.getServiceSubtotal().toPlainString())
                .append("），预估总工期 ")
                .append(p.getTotalDays() == null ? "0" : p.getTotalDays().stripTrailingZeros().toPlainString())
                .append(" 人日");
        if (p.getTaxRate() != null && p.getTaxRate().compareTo(BigDecimal.ZERO) > 0) {
            sb.append("，含税率 ").append(p.getTaxRate().stripTrailingZeros().toPlainString()).append("%");
        }
        sb.append("。");
        return sb.toString();
    }

    private JsonNode parseJsonArray(String raw) {
        if (raw == null || raw.isBlank()) return json.createArrayNode();
        try {
            JsonNode n = json.readTree(raw);
            return n.isArray() ? n : json.createArrayNode();
        } catch (Exception e) {
            return json.createArrayNode();
        }
    }

    private ObjectNode parseJsonObject(String raw) {
        if (raw == null || raw.isBlank()) return json.createObjectNode();
        try {
            JsonNode n = json.readTree(raw);
            return n.isObject() ? (ObjectNode) n : json.createObjectNode();
        } catch (Exception e) {
            return json.createObjectNode();
        }
    }

    private List<Long> parseLongList(String raw) {
        List<Long> out = new ArrayList<>();
        JsonNode arr = parseJsonArray(raw);
        for (JsonNode n : arr) {
            if (n.canConvertToLong()) out.add(n.asLong());
        }
        return out;
    }

    private static BigDecimal parsePositive(JsonNode n, BigDecimal fallback) {
        if (n == null || n.isMissingNode() || n.isNull()) return fallback;
        try {
            BigDecimal v = n.isNumber() ? n.decimalValue() : new BigDecimal(n.asText("").trim());
            return v.compareTo(BigDecimal.ZERO) > 0 ? v : fallback;
        } catch (Exception e) {
            return fallback;
        }
    }

    private static String normalizeStatus(String raw) {
        String s = raw.trim().toUpperCase(Locale.ROOT);
        return switch (s) {
            case "DRAFT", "QUOTED", "CONFIRMED", "ARCHIVED" -> s;
            default -> "DRAFT";
        };
    }

    private static String sanitizeFilename(String s) {
        String clean = (s == null ? "proposal" : s).replaceAll("[\\\\/:*?\"<>|\\r\\n]+", "-").trim();
        return clean.isEmpty() ? "proposal" : (clean.length() > 75 ? clean.substring(0, 75) : clean);
    }

    private static String nonBlank(String primary, String fallback) {
        return (primary != null && !primary.isBlank()) ? primary.trim() : fallback;
    }

    private static String cut(String s, int max) {
        if (s == null) return null;
        String t = s.strip();
        return t.length() <= max ? t : t.substring(0, max);
    }
}
