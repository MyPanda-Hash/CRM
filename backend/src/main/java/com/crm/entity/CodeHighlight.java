package com.crm.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.OffsetDateTime;

@TableName("crm_code_highlight")
public class CodeHighlight {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long clientId;
    private Long codeSourceId;
    private String sourcePath;
    private String language;
    private String area;
    private String title;
    private String snippet;
    private Integer startLine;
    private String reason;
    private String role;
    private String pattern;
    private String tags;
    private String demoUrl;
    private String maskedClient;
    private String status;
    private Long createdBy;
    private Long updatedBy;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getClientId() { return clientId; }
    public void setClientId(Long clientId) { this.clientId = clientId; }
    public Long getCodeSourceId() { return codeSourceId; }
    public void setCodeSourceId(Long codeSourceId) { this.codeSourceId = codeSourceId; }
    public String getSourcePath() { return sourcePath; }
    public void setSourcePath(String sourcePath) { this.sourcePath = sourcePath; }
    public String getLanguage() { return language; }
    public void setLanguage(String language) { this.language = language; }
    public String getArea() { return area; }
    public void setArea(String area) { this.area = area; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getSnippet() { return snippet; }
    public void setSnippet(String snippet) { this.snippet = snippet; }
    public Integer getStartLine() { return startLine; }
    public void setStartLine(Integer startLine) { this.startLine = startLine; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
    public String getRole() { return role; }
    public void setRole(String role) { this.role = role; }
    public String getPattern() { return pattern; }
    public void setPattern(String pattern) { this.pattern = pattern; }
    public String getTags() { return tags; }
    public void setTags(String tags) { this.tags = tags; }
    public String getDemoUrl() { return demoUrl; }
    public void setDemoUrl(String demoUrl) { this.demoUrl = demoUrl; }
    public String getMaskedClient() { return maskedClient; }
    public void setMaskedClient(String maskedClient) { this.maskedClient = maskedClient; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Long getCreatedBy() { return createdBy; }
    public void setCreatedBy(Long createdBy) { this.createdBy = createdBy; }
    public Long getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(Long updatedBy) { this.updatedBy = updatedBy; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(OffsetDateTime createdAt) { this.createdAt = createdAt; }
    public OffsetDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(OffsetDateTime updatedAt) { this.updatedAt = updatedAt; }
}
