package com.crm.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonIgnore;

import java.time.OffsetDateTime;

@TableName("crm_repo")
public class Repo {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long clientId;
    private Long projectId;
    private String name;
    private String repoUrl;
    private String provider;
    private String defaultBranch;
    private String techStack;
    private String deployTarget;
    private String status;
    private OffsetDateTime lastSyncAt;
    private String remark;
    private Long createdBy;
    private Long updatedBy;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;

    // ===== V6：定时拉取与凭据 =====
    private Boolean pullEnabled;
    private Integer pullIntervalHours;
    /** NONE / PAT / SSH */
    private String authType;
    /** AES-GCM 密文；绝不序列化给前端 */
    @JsonIgnore
    private String credentialCipher;
    /** 界面提示，形如 ••••9f2c */
    private String credentialHint;
    /** 公钥不是秘密，可展示给用户贴到 GitHub Deploy keys */
    private String sshPublicKey;
    private OffsetDateTime lastPullAt;
    /** NONE / OK / FAIL / RUNNING */
    private String lastPullStatus;
    private String lastPullMessage;
    private String lastCommit;
    /** true=只拉默认分支最新快照（--depth=1），适合大仓库/慢网络 */
    private Boolean shallowClone;

    public Boolean getShallowClone() { return shallowClone; }
    public void setShallowClone(Boolean shallowClone) { this.shallowClone = shallowClone; }

    public Boolean getPullEnabled() { return pullEnabled; }
    public void setPullEnabled(Boolean pullEnabled) { this.pullEnabled = pullEnabled; }
    public Integer getPullIntervalHours() { return pullIntervalHours; }
    public void setPullIntervalHours(Integer pullIntervalHours) { this.pullIntervalHours = pullIntervalHours; }
    public String getAuthType() { return authType; }
    public void setAuthType(String authType) { this.authType = authType; }
    public String getCredentialCipher() { return credentialCipher; }
    public void setCredentialCipher(String credentialCipher) { this.credentialCipher = credentialCipher; }
    public String getCredentialHint() { return credentialHint; }
    public void setCredentialHint(String credentialHint) { this.credentialHint = credentialHint; }
    public String getSshPublicKey() { return sshPublicKey; }
    public void setSshPublicKey(String sshPublicKey) { this.sshPublicKey = sshPublicKey; }
    public OffsetDateTime getLastPullAt() { return lastPullAt; }
    public void setLastPullAt(OffsetDateTime lastPullAt) { this.lastPullAt = lastPullAt; }
    public String getLastPullStatus() { return lastPullStatus; }
    public void setLastPullStatus(String lastPullStatus) { this.lastPullStatus = lastPullStatus; }
    public String getLastPullMessage() { return lastPullMessage; }
    public void setLastPullMessage(String lastPullMessage) { this.lastPullMessage = lastPullMessage; }
    public String getLastCommit() { return lastCommit; }
    public void setLastCommit(String lastCommit) { this.lastCommit = lastCommit; }

    public Long getClientId() { return clientId; }
    public void setClientId(Long clientId) { this.clientId = clientId; }
    public Long getProjectId() { return projectId; }
    public void setProjectId(Long projectId) { this.projectId = projectId; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getRepoUrl() { return repoUrl; }
    public void setRepoUrl(String repoUrl) { this.repoUrl = repoUrl; }
    public String getProvider() { return provider; }
    public void setProvider(String provider) { this.provider = provider; }
    public String getDefaultBranch() { return defaultBranch; }
    public void setDefaultBranch(String defaultBranch) { this.defaultBranch = defaultBranch; }
    public String getTechStack() { return techStack; }
    public void setTechStack(String techStack) { this.techStack = techStack; }
    public String getDeployTarget() { return deployTarget; }
    public void setDeployTarget(String deployTarget) { this.deployTarget = deployTarget; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public OffsetDateTime getLastSyncAt() { return lastSyncAt; }
    public void setLastSyncAt(OffsetDateTime lastSyncAt) { this.lastSyncAt = lastSyncAt; }
    public String getRemark() { return remark; }
    public void setRemark(String remark) { this.remark = remark; }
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
