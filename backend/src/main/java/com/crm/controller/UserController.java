package com.crm.controller;

import com.crm.common.ApiResponse;
import com.crm.dto.UserRequest;
import com.crm.dto.UserView;
import com.crm.service.UserService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/users")
public class UserController {

    private final UserService userService;

    public UserController(UserService userService) {
        this.userService = userService;
    }

    @GetMapping
    public ApiResponse<List<UserView>> list() {
        return ApiResponse.ok(userService.list());
    }

    @PostMapping
    public ApiResponse<UserView> create(@Valid @RequestBody UserRequest req) {
        return ApiResponse.ok(userService.create(req));
    }

    @PutMapping("/{id}/grants")
    public ApiResponse<Void> regrant(@PathVariable Long id, @RequestBody List<Long> clientIds) {
        userService.regrant(id, clientIds);
        return ApiResponse.okEmpty();
    }

    @PatchMapping("/{id}/role")
    public ApiResponse<UserView> role(@PathVariable Long id, @RequestBody Map<String, String> body) {
        return ApiResponse.ok(userService.changeRole(id, body.get("role")));
    }

    @PatchMapping("/{id}/enabled")
    public ApiResponse<UserView> enabled(@PathVariable Long id, @RequestBody Map<String, Boolean> body) {
        return ApiResponse.ok(userService.changeEnabled(id, Boolean.TRUE.equals(body.get("enabled"))));
    }

    @PostMapping("/{id}/reset-password")
    public ApiResponse<Void> resetPassword(@PathVariable Long id, @RequestBody Map<String, String> body) {
        userService.resetPassword(id, body.get("newPassword"));
        return ApiResponse.okEmpty();
    }

    @PostMapping("/{id}/unlock")
    public ApiResponse<Void> unlock(@PathVariable Long id) {
        userService.unlock(id);
        return ApiResponse.okEmpty();
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        userService.delete(id);
        return ApiResponse.okEmpty();
    }

    /** 登录审计明细（可按账号过滤） */
    @GetMapping("/audit")
    public ApiResponse<List<Map<String, Object>>> audit(
            @RequestParam(required = false) String username,
            @RequestParam(defaultValue = "100") int limit) {
        return ApiResponse.ok(userService.recentAudit(username, limit));
    }

    /** 按账号聚合的登录统计 */
    @GetMapping("/audit/summary")
    public ApiResponse<List<Map<String, Object>>> auditSummary() {
        return ApiResponse.ok(userService.auditSummary());
    }
}