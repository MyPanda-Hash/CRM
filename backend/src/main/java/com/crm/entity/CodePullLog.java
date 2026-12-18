package com.crm.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.OffsetDateTime;

/** 仓库拉取历史。每次手动/定时拉取写一行，成功失败都记。 */
@TableName("crm_code_pull_log")
public class CodePullLog {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long repoId;
    private Long clientId;
    private OffsetDateTime startedAt;
    private OffsetDateTime finishedAt;
    private Boolean success;
    private String commitBefore;
    private String commitAfter;
    private Integer newCommits;
    private String message;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getRepoId() { return repoId; }
    public void setRepoId(Long repoId) { this.repoId = repoId; }
    public Long getClientId() { return clientId; }
    public void setClientId(Long clientId) { this.clientId = clientId; }
    public OffsetDateTime getStartedAt() { return startedAt; }
    public void setStartedAt(OffsetDateTime startedAt) { this.startedAt = startedAt; }
    public OffsetDateTime getFinishedAt() { return finishedAt; }
    public void setFinishedAt(OffsetDateTime finishedAt) { this.finishedAt = finishedAt; }
    public Boolean getSuccess() { return success; }
    public void setSuccess(Boolean success) { this.success = success; }
    public String getCommitBefore() { return commitBefore; }
    public void setCommitBefore(String commitBefore) { this.commitBefore = commitBefore; }
    public String getCommitAfter() { return commitAfter; }
    public void setCommitAfter(String commitAfter) { this.commitAfter = commitAfter; }
    public Integer getNewCommits() { return newCommits; }
    public void setNewCommits(Integer newCommits) { this.newCommits = newCommits; }
    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }
}
