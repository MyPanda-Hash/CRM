package com.crm.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

@TableName("crm_proposal_template")
public class ProposalTemplate {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String name;
    private String industry;
    private String description;
    private Boolean isDefault;
    private Boolean pmpEnabled;
    private String companyIntro;
    private String sectionsJson;
    private BigDecimal defaultDailyRate;
    private BigDecimal defaultTaxRate;
    private String defaultPaymentTerms;
    private String defaultNotesJson;
    private String promptRules;
    private Long createdBy;
    private Long updatedBy;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getIndustry() { return industry; }
    public void setIndustry(String industry) { this.industry = industry; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public Boolean getIsDefault() { return isDefault; }
    public void setIsDefault(Boolean isDefault) { this.isDefault = isDefault; }
    public Boolean getPmpEnabled() { return pmpEnabled; }
    public void setPmpEnabled(Boolean pmpEnabled) { this.pmpEnabled = pmpEnabled; }
    public String getCompanyIntro() { return companyIntro; }
    public void setCompanyIntro(String companyIntro) { this.companyIntro = companyIntro; }
    public String getSectionsJson() { return sectionsJson; }
    public void setSectionsJson(String sectionsJson) { this.sectionsJson = sectionsJson; }
    public BigDecimal getDefaultDailyRate() { return defaultDailyRate; }
    public void setDefaultDailyRate(BigDecimal defaultDailyRate) { this.defaultDailyRate = defaultDailyRate; }
    public BigDecimal getDefaultTaxRate() { return defaultTaxRate; }
    public void setDefaultTaxRate(BigDecimal defaultTaxRate) { this.defaultTaxRate = defaultTaxRate; }
    public String getDefaultPaymentTerms() { return defaultPaymentTerms; }
    public void setDefaultPaymentTerms(String defaultPaymentTerms) { this.defaultPaymentTerms = defaultPaymentTerms; }
    public String getDefaultNotesJson() { return defaultNotesJson; }
    public void setDefaultNotesJson(String defaultNotesJson) { this.defaultNotesJson = defaultNotesJson; }
    public String getPromptRules() { return promptRules; }
    public void setPromptRules(String promptRules) { this.promptRules = promptRules; }
    public Long getCreatedBy() { return createdBy; }
    public void setCreatedBy(Long createdBy) { this.createdBy = createdBy; }
    public Long getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(Long updatedBy) { this.updatedBy = updatedBy; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(OffsetDateTime createdAt) { this.createdAt = createdAt; }
    public OffsetDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(OffsetDateTime updatedAt) { this.updatedAt = updatedAt; }
}
