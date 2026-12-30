package com.crm.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDate;

import java.time.OffsetDateTime;

@TableName("crm_requirement")
public class Requirement {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long clientId;
    private Long projectId;
    private String code;
    private String title;
    private String detail;
    private String status;
    private String priority;
    private String source;
    private String reqType;
    private String nextStep;
    private String dropReason;
    private LocalDate expectedDate;
    private BigDecimal workDays;
    private String category;
    private String painPoint;
    private String acceptanceCriteria;
    private Long intakeId;
    private String qaHistoryJson;
    private Long createdBy;
    private Long updatedBy;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;

    public Long getClientId() { return clientId; }
    public void setClientId(Long clientId) { this.clientId = clientId; }
    public Long getProjectId() { return projectId; }
    public void setProjectId(Long projectId) { this.projectId = projectId; }
    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getDetail() { return detail; }
    public void setDetail(String detail) { this.detail = detail; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getPriority() { return priority; }
    public void setPriority(String priority) { this.priority = priority; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
    public String getReqType() { return reqType; }
    public void setReqType(String reqType) { this.reqType = reqType; }
    public String getNextStep() { return nextStep; }
    public void setNextStep(String nextStep) { this.nextStep = nextStep; }
    public String getDropReason() { return dropReason; }
    public void setDropReason(String dropReason) { this.dropReason = dropReason; }
    public LocalDate getExpectedDate() { return expectedDate; }
    public void setExpectedDate(LocalDate expectedDate) { this.expectedDate = expectedDate; }
    public BigDecimal getWorkDays() { return workDays; }
    public void setWorkDays(BigDecimal workDays) { this.workDays = workDays; }
    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }
    public String getPainPoint() { return painPoint; }
    public void setPainPoint(String painPoint) { this.painPoint = painPoint; }
    public String getAcceptanceCriteria() { return acceptanceCriteria; }
    public void setAcceptanceCriteria(String acceptanceCriteria) { this.acceptanceCriteria = acceptanceCriteria; }
    public Long getIntakeId() { return intakeId; }
    public void setIntakeId(Long intakeId) { this.intakeId = intakeId; }
    public String getQaHistoryJson() { return qaHistoryJson; }
    public void setQaHistoryJson(String qaHistoryJson) { this.qaHistoryJson = qaHistoryJson; }
    public Long getCreatedBy() { return createdBy; }
    public void setCreatedBy(Long createdBy) { this.createdBy = createdBy; }
    public Long getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(Long updatedBy) { this.updatedBy = updatedBy; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(OffsetDateTime createdAt) { this.createdAt = createdAt; }
    public OffsetDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(OffsetDateTime updatedAt) { this.updatedAt = updatedAt; }
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
}