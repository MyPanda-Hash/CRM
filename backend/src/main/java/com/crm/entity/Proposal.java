package com.crm.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

@TableName("crm_proposal")
public class Proposal {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long clientId;
    private Long projectId;
    private Integer version;
    private String title;
    private String status;
    private String background;
    private String requirementIdsJson;
    private String pricingItemsJson;
    private String scheduleJson;
    private String notesJson;
    private String currency;
    private BigDecimal taxRate;
    private BigDecimal subtotalAmount;
    private BigDecimal discountAmount;
    private BigDecimal totalAmount;
    private BigDecimal totalDays;
    private String paymentTerms;
    private Long contractId;
    private Long templateId;
    private String sectionsJson;
    private String pptOutlineJson;
    private BigDecimal softwareSubtotal;
    private BigDecimal hardwareSubtotal;
    private BigDecimal serviceSubtotal;
    private String model;
    private Long createdBy;
    private Long updatedBy;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getClientId() { return clientId; }
    public void setClientId(Long clientId) { this.clientId = clientId; }
    public Long getProjectId() { return projectId; }
    public void setProjectId(Long projectId) { this.projectId = projectId; }
    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getBackground() { return background; }
    public void setBackground(String background) { this.background = background; }
    public String getRequirementIdsJson() { return requirementIdsJson; }
    public void setRequirementIdsJson(String requirementIdsJson) { this.requirementIdsJson = requirementIdsJson; }
    public String getPricingItemsJson() { return pricingItemsJson; }
    public void setPricingItemsJson(String pricingItemsJson) { this.pricingItemsJson = pricingItemsJson; }
    public String getScheduleJson() { return scheduleJson; }
    public void setScheduleJson(String scheduleJson) { this.scheduleJson = scheduleJson; }
    public String getNotesJson() { return notesJson; }
    public void setNotesJson(String notesJson) { this.notesJson = notesJson; }
    public String getCurrency() { return currency; }
    public void setCurrency(String currency) { this.currency = currency; }
    public BigDecimal getTaxRate() { return taxRate; }
    public void setTaxRate(BigDecimal taxRate) { this.taxRate = taxRate; }
    public BigDecimal getSubtotalAmount() { return subtotalAmount; }
    public void setSubtotalAmount(BigDecimal subtotalAmount) { this.subtotalAmount = subtotalAmount; }
    public BigDecimal getDiscountAmount() { return discountAmount; }
    public void setDiscountAmount(BigDecimal discountAmount) { this.discountAmount = discountAmount; }
    public BigDecimal getTotalAmount() { return totalAmount; }
    public void setTotalAmount(BigDecimal totalAmount) { this.totalAmount = totalAmount; }
    public BigDecimal getTotalDays() { return totalDays; }
    public void setTotalDays(BigDecimal totalDays) { this.totalDays = totalDays; }
    public String getPaymentTerms() { return paymentTerms; }
    public void setPaymentTerms(String paymentTerms) { this.paymentTerms = paymentTerms; }
    public Long getContractId() { return contractId; }
    public void setContractId(Long contractId) { this.contractId = contractId; }
    public Long getTemplateId() { return templateId; }
    public void setTemplateId(Long templateId) { this.templateId = templateId; }
    public String getSectionsJson() { return sectionsJson; }
    public void setSectionsJson(String sectionsJson) { this.sectionsJson = sectionsJson; }
    public String getPptOutlineJson() { return pptOutlineJson; }
    public void setPptOutlineJson(String pptOutlineJson) { this.pptOutlineJson = pptOutlineJson; }
    public BigDecimal getSoftwareSubtotal() { return softwareSubtotal; }
    public void setSoftwareSubtotal(BigDecimal softwareSubtotal) { this.softwareSubtotal = softwareSubtotal; }
    public BigDecimal getHardwareSubtotal() { return hardwareSubtotal; }
    public void setHardwareSubtotal(BigDecimal hardwareSubtotal) { this.hardwareSubtotal = hardwareSubtotal; }
    public BigDecimal getServiceSubtotal() { return serviceSubtotal; }
    public void setServiceSubtotal(BigDecimal serviceSubtotal) { this.serviceSubtotal = serviceSubtotal; }
    public String getModel() { return model; }
    public void setModel(String model) { this.model = model; }
    public Long getCreatedBy() { return createdBy; }
    public void setCreatedBy(Long createdBy) { this.createdBy = createdBy; }
    public Long getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(Long updatedBy) { this.updatedBy = updatedBy; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(OffsetDateTime createdAt) { this.createdAt = createdAt; }
    public OffsetDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(OffsetDateTime updatedAt) { this.updatedAt = updatedAt; }
}
