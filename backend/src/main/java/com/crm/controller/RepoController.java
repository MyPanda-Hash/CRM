package com.crm.controller;

import com.crm.common.ApiResponse;
import com.crm.dto.CredentialRequest;
import com.crm.entity.CodePullLog;
import com.crm.entity.Repo;
import com.crm.service.RepoService;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/repos")
public class RepoController {

    private final RepoService service;

    public RepoController(RepoService service) {
        this.service = service;
    }

    @GetMapping
    public ApiResponse<List<Repo>> list(@RequestParam Long clientId) {
        return ApiResponse.ok(service.listByClient(clientId));
    }

    @GetMapping("/{id}")
    public ApiResponse<Repo> get(@PathVariable Long id) {
        return ApiResponse.ok(service.get(id));
    }

    @PostMapping
    public ApiResponse<Repo> create(@RequestBody Repo req) {
        return ApiResponse.ok(service.create(req));
    }

    @PutMapping("/{id}")
    public ApiResponse<Repo> update(@PathVariable Long id, @RequestBody Repo req) {
        return ApiResponse.ok(service.update(id, req));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        service.delete(id);
        return ApiResponse.okEmpty();
    }

    // ===== 定时拉取 =====

    @PostMapping("/{id}/pull-config")
    public ApiResponse<Repo> pullConfig(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        Boolean enabled = body.get("pullEnabled") == null ? null : Boolean.valueOf(body.get("pullEnabled").toString());
        Integer hours = null;
        Object h = body.get("pullIntervalHours");
        if (h != null && !h.toString().isBlank()) {
            try {
                hours = Integer.valueOf(h.toString());
            } catch (NumberFormatException e) {
                hours = null;
            }
        }
        return ApiResponse.ok(service.updatePullConfig(id, enabled, hours));
    }

    /**
     * 立即拉取：异步执行，立刻返回仓库当前状态（lastPullStatus=RUNNING）。
     * 前端轮询 GET /api/repos/{id} 直到状态变成 OK / FAIL。
     */
    @PostMapping("/{id}/pull")
    public ApiResponse<Repo> pull(@PathVariable Long id) {
        return ApiResponse.ok(service.startPull(id));
    }

    @GetMapping("/{id}/pull-logs")
    public ApiResponse<List<CodePullLog>> pullLogs(@PathVariable Long id) {
        return ApiResponse.ok(service.pullLogs(id));
    }

    // ===== 私密仓库凭据 =====

    /** 保存认证方式与凭据。secret 留空＝不改已有凭据。响应里永远不含凭据明文。 */
    @PostMapping("/{id}/credential")
    public ApiResponse<Repo> credential(@PathVariable Long id, @RequestBody CredentialRequest req) {
        return ApiResponse.ok(service.saveCredential(id, req == null ? null : req.authType(),
                req == null ? null : req.secret()));
    }

    @DeleteMapping("/{id}/credential")
    public ApiResponse<Repo> clearCredential(@PathVariable Long id) {
        return ApiResponse.ok(service.clearCredential(id));
    }

    /** 生成（或复用）SSH 密钥对，返回公钥供用户贴到仓库 Deploy keys。 */
    @PostMapping("/{id}/ssh-key")
    public ApiResponse<Repo> sshKey(@PathVariable Long id) {
        return ApiResponse.ok(service.generateSshKey(id));
    }
}
