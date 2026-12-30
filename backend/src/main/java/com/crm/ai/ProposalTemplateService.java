package com.crm.ai;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.crm.common.BizException;
import com.crm.entity.ProposalTemplate;
import com.crm.mapper.ProposalTemplateMapper;
import com.crm.security.AuthUser;
import com.crm.security.CurrentUser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * 方案模板管理服务：支持按行业/产品线维护六大模块骨架、PMP 规范、双版本编写口径与默认报价/条款。
 */
@Service
public class ProposalTemplateService {

    public static final String DEFAULT_SECTIONS_JSON = """
            [
              {"key":"ch1_background","order":1,"title":"一、客户背景与行业背景","enabled":true,"guidance":"阐述行业趋势与客户企业发展现状，建立项目必要性共识。"},
              {"key":"ch2_business_model","order":2,"title":"二、业务经营管理模型（现状与未来规划战略）","enabled":true,"guidance":"梳理现状经营模型与未来规划战略，紧扣匹配未来目标与价值理解。"},
              {"key":"ch3_requirements","order":3,"title":"三、详细需求梳理和痛点（突出关键痛点）","enabled":true,"guidance":"按业务分类梳理开放需求，并重点标星提炼核心关键痛点。"},
              {"key":"ch4_roadmap","order":4,"title":"四、建设规划（分期建设、预算概算与持续经营产出）","enabled":true,"guidance":"规划一期/二期/三期演进路线图，说明各期预算概算与持续经营产出（ROI）。"},
              {"key":"ch5_solution","order":5,"title":"五、详细方案说明（开发规格说明书框架 · 软件/硬件）","enabled":true,"guidance":"客户交流版输出软硬件架构、业务闭环、模块清单与验收边界；内部交流版输出完整技术架构、数据模型、接口契约、核心规则与 WBS。"},
              {"key":"ch6_quote_time","order":6,"title":"六、报价与实施时间安排","enabled":true,"guidance":"区分软件定制开发/硬件设备集成/实施培训服务三类收费项，配套 PMP 里程碑排期与补充注意事项。"}
            ]
            """;

    private final ProposalTemplateMapper mapper;
    private final ObjectMapper json = new ObjectMapper();

    public ProposalTemplateService(ProposalTemplateMapper mapper) {
        this.mapper = mapper;
    }

    public List<ProposalTemplate> list() {
        CurrentUser.get();
        return mapper.selectList(new QueryWrapper<ProposalTemplate>()
                .orderByDesc("is_default")
                .orderByDesc("updated_at"));
    }

    public ProposalTemplate get(Long id) {
        CurrentUser.get();
        ProposalTemplate t = mapper.selectById(id);
        if (t == null) throw new BizException(HttpStatus.NOT_FOUND, "方案模板不存在");
        return t;
    }

    /** 选取指定模板；未指定时回退到默认模板（若库内无模板则返回一个内存默认对象）。 */
    public ProposalTemplate resolveOrDefault(Long templateId) {
        if (templateId != null) {
            ProposalTemplate t = mapper.selectById(templateId);
            if (t != null) return t;
        }
        ProposalTemplate def = mapper.selectOne(new QueryWrapper<ProposalTemplate>()
                .orderByDesc("is_default")
                .orderByAsc("id")
                .last("limit 1"));
        if (def != null) return def;

        ProposalTemplate fallback = new ProposalTemplate();
        fallback.setName("PMP 标准方案模板");
        fallback.setPmpEnabled(true);
        fallback.setSectionsJson(DEFAULT_SECTIONS_JSON);
        fallback.setDefaultDailyRate(new BigDecimal("1500.00"));
        fallback.setDefaultTaxRate(new BigDecimal("6.00"));
        fallback.setDefaultPaymentTerms("合同签订付 30%，试运行上线付 40%，终验合格付 30%");
        return fallback;
    }

    public ProposalTemplate create(ProposalTemplate req) {
        AuthUser user = CurrentUser.get();
        if (req == null || req.getName() == null || req.getName().isBlank()) {
            throw new BizException("请填写模板名称");
        }
        ProposalTemplate t = new ProposalTemplate();
        t.setName(cut(req.getName(), 160));
        t.setIndustry(cut(req.getIndustry(), 80));
        t.setDescription(cut(req.getDescription(), 500));
        boolean makeDefault = Boolean.TRUE.equals(req.getIsDefault());
        t.setIsDefault(makeDefault);
        t.setPmpEnabled(req.getPmpEnabled() == null ? Boolean.TRUE : req.getPmpEnabled());
        t.setCompanyIntro(cut(req.getCompanyIntro(), 3000));
        t.setSectionsJson(validateJsonArray(req.getSectionsJson(), DEFAULT_SECTIONS_JSON));
        t.setDefaultDailyRate(safePositive(req.getDefaultDailyRate(), new BigDecimal("1500.00")));
        t.setDefaultTaxRate(safeTax(req.getDefaultTaxRate(), new BigDecimal("6.00")));
        t.setDefaultPaymentTerms(cut(req.getDefaultPaymentTerms(), 500));
        t.setDefaultNotesJson(validateJsonArray(req.getDefaultNotesJson(), "[]"));
        t.setPromptRules(cut(req.getPromptRules(), 4000));
        t.setCreatedBy(user.id());
        t.setUpdatedBy(user.id());
        t.setCreatedAt(OffsetDateTime.now());
        t.setUpdatedAt(OffsetDateTime.now());

        if (makeDefault) clearDefaultFlag();
        mapper.insert(t);
        return t;
    }

    public ProposalTemplate update(Long id, ProposalTemplate req) {
        ProposalTemplate cur = get(id);
        AuthUser user = CurrentUser.get();
        if (!user.isAdmin() && cur.getCreatedBy() != null && !cur.getCreatedBy().equals(user.id())) {
            throw new BizException(HttpStatus.FORBIDDEN, "仅管理员或模板创建人可修改此模板，您可以复制一份后再自定义");
        }
        if (req.getName() != null && !req.getName().isBlank()) cur.setName(cut(req.getName(), 160));
        if (req.getIndustry() != null) cur.setIndustry(cut(req.getIndustry(), 80));
        if (req.getDescription() != null) cur.setDescription(cut(req.getDescription(), 500));
        if (req.getPmpEnabled() != null) cur.setPmpEnabled(req.getPmpEnabled());
        if (req.getCompanyIntro() != null) cur.setCompanyIntro(cut(req.getCompanyIntro(), 3000));
        if (req.getSectionsJson() != null) cur.setSectionsJson(validateJsonArray(req.getSectionsJson(), cur.getSectionsJson()));
        if (req.getDefaultDailyRate() != null) cur.setDefaultDailyRate(safePositive(req.getDefaultDailyRate(), cur.getDefaultDailyRate()));
        if (req.getDefaultTaxRate() != null) cur.setDefaultTaxRate(safeTax(req.getDefaultTaxRate(), cur.getDefaultTaxRate()));
        if (req.getDefaultPaymentTerms() != null) cur.setDefaultPaymentTerms(cut(req.getDefaultPaymentTerms(), 500));
        if (req.getDefaultNotesJson() != null) cur.setDefaultNotesJson(validateJsonArray(req.getDefaultNotesJson(), "[]"));
        if (req.getPromptRules() != null) cur.setPromptRules(cut(req.getPromptRules(), 4000));
        if (Boolean.TRUE.equals(req.getIsDefault())) {
            clearDefaultFlag();
            cur.setIsDefault(true);
        } else if (Boolean.FALSE.equals(req.getIsDefault())) {
            cur.setIsDefault(false);
        }
        cur.setUpdatedBy(user.id());
        cur.setUpdatedAt(OffsetDateTime.now());
        mapper.updateById(cur);
        return cur;
    }

    public ProposalTemplate cloneTemplate(Long id, String newName) {
        ProposalTemplate src = get(id);
        ProposalTemplate copy = new ProposalTemplate();
        copy.setName(newName != null && !newName.isBlank() ? newName.trim() : src.getName() + "（副本）");
        copy.setIndustry(src.getIndustry());
        copy.setDescription(src.getDescription());
        copy.setIsDefault(false);
        copy.setPmpEnabled(src.getPmpEnabled());
        copy.setCompanyIntro(src.getCompanyIntro());
        copy.setSectionsJson(src.getSectionsJson());
        copy.setDefaultDailyRate(src.getDefaultDailyRate());
        copy.setDefaultTaxRate(src.getDefaultTaxRate());
        copy.setDefaultPaymentTerms(src.getDefaultPaymentTerms());
        copy.setDefaultNotesJson(src.getDefaultNotesJson());
        copy.setPromptRules(src.getPromptRules());
        return create(copy);
    }

    public void delete(Long id) {
        ProposalTemplate cur = get(id);
        AuthUser user = CurrentUser.get();
        if (!user.isAdmin() && (cur.getCreatedBy() == null || !cur.getCreatedBy().equals(user.id()))) {
            throw new BizException(HttpStatus.FORBIDDEN, "仅管理员或模板创建人可删除模板");
        }
        Long count = mapper.selectCount(null);
        if (count != null && count <= 1) {
            throw new BizException("至少需要保留一套方案模板");
        }
        mapper.deleteById(id);
    }

    private void clearDefaultFlag() {
        mapper.update(null, new UpdateWrapper<ProposalTemplate>().set("is_default", false));
    }

    private String validateJsonArray(String raw, String fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        try {
            JsonNode n = json.readTree(raw);
            if (!n.isArray()) throw new BizException("模板章节或注意事项必须是 JSON 数组");
            return json.writeValueAsString(n);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException("模板 JSON 格式无效：" + e.getMessage());
        }
    }

    private static BigDecimal safePositive(BigDecimal v, BigDecimal fallback) {
        if (v == null || v.compareTo(BigDecimal.ZERO) <= 0) return fallback == null ? new BigDecimal("1500.00") : fallback;
        return v;
    }

    private static BigDecimal safeTax(BigDecimal v, BigDecimal fallback) {
        if (v == null) return fallback == null ? BigDecimal.ZERO : fallback;
        if (v.compareTo(BigDecimal.ZERO) < 0) return BigDecimal.ZERO;
        if (v.compareTo(new BigDecimal("50")) > 0) return new BigDecimal("50");
        return v;
    }

    private static String cut(String s, int max) {
        if (s == null) return null;
        String t = s.strip();
        return t.length() <= max ? t : t.substring(0, max);
    }
}
