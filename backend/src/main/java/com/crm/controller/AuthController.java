package com.crm.controller;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.crm.common.ApiResponse;
import com.crm.common.BizException;
import com.crm.dto.LoginRequest;
import com.crm.dto.LoginResponse;
import com.crm.entity.SysUser;
import com.crm.mapper.ClientGrantMapper;
import com.crm.mapper.SysUserMapper;
import com.crm.security.CurrentUser;
import com.crm.security.JwtService;
import com.crm.security.LoginSecurityService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final SysUserMapper userMapper;
    private final ClientGrantMapper grantMapper;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final LoginSecurityService loginSecurity;

    public AuthController(SysUserMapper userMapper,
                          ClientGrantMapper grantMapper,
                          PasswordEncoder passwordEncoder,
                          JwtService jwtService,
                          LoginSecurityService loginSecurity) {
        this.userMapper = userMapper;
        this.grantMapper = grantMapper;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.loginSecurity = loginSecurity;
    }

    @PostMapping("/login")
    public ApiResponse<LoginResponse> login(@Valid @RequestBody LoginRequest req,
                                            HttpServletRequest request) {
        SysUser user = userMapper.selectOne(
                new QueryWrapper<SysUser>().eq("username", req.username()));

        // 用户名不存在与密码错误返回同一提示，避免账号枚举
        if (user == null) {
            loginSecurity.audit(req.username(), false, "user_not_found", request);
            throw new BizException(HttpStatus.UNAUTHORIZED, "用户名或密码错误");
        }

        if (!Boolean.TRUE.equals(user.getEnabled())) {
            loginSecurity.audit(user.getUsername(), false, "disabled", request);
            throw new BizException(HttpStatus.FORBIDDEN, "账号已停用，请联系管理员");
        }

        // 锁定检查必须在密码校验之前——否则锁定可被正确密码绕过
        if (loginSecurity.isLocked(user)) {
            long mins = (loginSecurity.remainingLockSeconds(user) + 59) / 60;
            loginSecurity.audit(user.getUsername(), false, "locked", request);
            throw new BizException(HttpStatus.TOO_MANY_REQUESTS,
                    "账号已锁定，请 " + mins + " 分钟后再试");
        }

        if (!passwordEncoder.matches(req.password(), user.getPasswordHash())) {
            loginSecurity.recordFailure(user, request, "bad_password");
            throw new BizException(HttpStatus.UNAUTHORIZED, "用户名或密码错误");
        }

        loginSecurity.recordSuccess(user, request);

        List<Long> clientIds = "ADMIN".equals(user.getRole())
                ? List.of()
                : grantMapper.findClientIdsByUser(user.getId());

        return ApiResponse.ok(new LoginResponse(
                jwtService.issue(user.getUsername()),
                user.getUsername(),
                user.getDisplayName(),
                user.getRole(),
                clientIds,
                Boolean.TRUE.equals(user.getMustChangePassword()),
                user.getAvatarPath()));
    }

    @GetMapping("/me")
    public ApiResponse<LoginResponse> me() {
        var user = CurrentUser.get();
        List<Long> clientIds = user.isAdmin()
                ? List.of()
                : List.copyOf(user.clientIds() == null ? java.util.Set.<Long>of() : user.clientIds());
        SysUser u = userMapper.selectById(user.id());
        // 这里返回真实标志：写死 false 会让「强制改密」刷新一下就失效
        return ApiResponse.ok(new LoginResponse(null, user.username(),
                user.displayName(), user.role(), clientIds,
                u != null && Boolean.TRUE.equals(u.getMustChangePassword()),
                u == null ? null : u.getAvatarPath()));
    }

    /** 自助改密码：任何登录用户都能改自己的。 */
    public record ChangePasswordRequest(String oldPassword, String newPassword) {
    }

    @PostMapping("/change-password")
    public ApiResponse<Void> changePassword(@RequestBody ChangePasswordRequest req) {
        var me = CurrentUser.get();
        if (req.newPassword() == null || req.newPassword().length() < 8) {
            throw new BizException("新密码至少 8 位");
        }
        if (req.newPassword().equals(req.oldPassword())) {
            throw new BizException("新密码不能与旧密码相同");
        }
        SysUser user = userMapper.selectById(me.id());
        if (user == null) {
            throw new BizException(HttpStatus.NOT_FOUND, "用户不存在");
        }
        if (!passwordEncoder.matches(req.oldPassword(), user.getPasswordHash())) {
            // 旧密码输错是业务校验失败，不是会话失效。
            // 用 401 会被前端拦截器判成「登录过期」并把人踢回登录页——改密码打错一个字就掉登录。
            throw new BizException(HttpStatus.BAD_REQUEST, "原密码不正确");
        }
        user.setPasswordHash(passwordEncoder.encode(req.newPassword()));
        user.setMustChangePassword(false);
        user.setPasswordChangedAt(java.time.OffsetDateTime.now());
        user.setUpdatedAt(java.time.OffsetDateTime.now());
        userMapper.updateById(user);
        return ApiResponse.okEmpty();
    }
}