package com.crm.security;

import com.crm.entity.SysUser;
import com.crm.mapper.SysUserMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.OffsetDateTime;

/**
 * 登录安全：连续失败计数与锁定、登录审计。
 *
 * 策略：
 *  - 连续失败 5 次 → 锁定 15 分钟
 *  - 成功登录 → 计数清零
 *  - 锁定期间即使密码正确也拒绝
 *  - 所有尝试都写审计表
 */
@Service
public class LoginSecurityService {

    private static final Logger log = LoggerFactory.getLogger(LoginSecurityService.class);

    private static final int MAX_FAILED = 5;
    private static final Duration LOCK_DURATION = Duration.ofMinutes(15);

    private final SysUserMapper userMapper;
    private final JdbcTemplate jdbc;

    public LoginSecurityService(SysUserMapper userMapper, JdbcTemplate jdbc) {
        this.userMapper = userMapper;
        this.jdbc = jdbc;
    }

    public boolean isLocked(SysUser user) {
        if (user.getLockedUntil() == null) return false;
        return user.getLockedUntil().isAfter(OffsetDateTime.now());
    }

    public long remainingLockSeconds(SysUser user) {
        if (user.getLockedUntil() == null) return 0;
        long s = Duration.between(OffsetDateTime.now(), user.getLockedUntil()).getSeconds();
        return Math.max(0, s);
    }

    public void recordFailure(SysUser user, HttpServletRequest request, String reason) {
        int failed = (user.getFailedAttempts() == null ? 0 : user.getFailedAttempts()) + 1;
        user.setFailedAttempts(failed);
        if (failed >= MAX_FAILED) {
            user.setLockedUntil(OffsetDateTime.now().plus(LOCK_DURATION));
            user.setFailedAttempts(0);
            log.warn("账号 {} 连续失败 {} 次，锁定至 {}", user.getUsername(), MAX_FAILED, user.getLockedUntil());
        }
        userMapper.updateById(user);
        audit(user.getUsername(), false, reason, request);
    }

    public void recordSuccess(SysUser user, HttpServletRequest request) {
        // 不能走 updateById：MyBatis-Plus NOT_NULL 策略会跳过 null 字段，
        // locked_until = null 写不进库 → 锁解除不了。
        userMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<SysUser>()
                .eq(SysUser::getId, user.getId())
                .set(SysUser::getFailedAttempts, 0)
                .set(SysUser::getLockedUntil, null)
                .set(SysUser::getLastLoginAt, OffsetDateTime.now()));
        user.setFailedAttempts(0);
        user.setLockedUntil(null);
        audit(user.getUsername(), true, null, request);
    }

    public void audit(String username, boolean success, String reason, HttpServletRequest request) {
        try {
            String ip = clientIp(request);
            String ua = request == null ? null : truncate(request.getHeader("User-Agent"), 300);
            jdbc.update(
                    "INSERT INTO sys_login_audit (username, success, reason, ip, user_agent, created_at) "
                            + "VALUES (?, ?, ?, ?, ?, now())",
                    username, success, reason, ip, ua);
        } catch (Exception e) {
            log.warn("写登录审计失败: {}", e.getMessage());
        }
    }

    public static String clientIp(HttpServletRequest request) {
        if (request == null) return null;
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            int comma = xff.indexOf(',');
            String first = comma > 0 ? xff.substring(0, comma) : xff;
            return truncate(first.trim(), 64);
        }
        return truncate(request.getRemoteAddr(), 64);
    }

    private static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }
}