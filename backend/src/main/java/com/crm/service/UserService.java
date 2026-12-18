package com.crm.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.crm.common.BizException;
import com.crm.dto.UserRequest;
import com.crm.dto.UserView;
import com.crm.entity.ClientGrant;
import com.crm.entity.SysUser;
import com.crm.mapper.ClientGrantMapper;
import com.crm.mapper.SysUserMapper;
import com.crm.security.CurrentUser;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class UserService {

    private final SysUserMapper userMapper;
    private final ClientGrantMapper grantMapper;
    private final PasswordEncoder passwordEncoder;
    private final JdbcTemplate jdbc;

    public UserService(SysUserMapper userMapper, ClientGrantMapper grantMapper,
                       PasswordEncoder passwordEncoder, JdbcTemplate jdbc) {
        this.userMapper = userMapper;
        this.grantMapper = grantMapper;
        this.passwordEncoder = passwordEncoder;
        this.jdbc = jdbc;
    }

    public List<UserView> list() {
        requireAdmin();
        List<SysUser> users = userMapper.selectList(new QueryWrapper<SysUser>().orderByAsc("id"));
        Map<Long, List<Long>> grants = grantMapper.selectList(null).stream()
                .collect(Collectors.groupingBy(ClientGrant::getUserId,
                        Collectors.mapping(ClientGrant::getClientId, Collectors.toList())));
        // 客户 id → 名称映射，前端直接显示名字，不再二次请求
        java.util.Map<Long, String> clientNames = new java.util.HashMap<>();
        jdbc.queryForList("SELECT id, name FROM crm_client WHERE deleted_at IS NULL")
                .forEach(row -> clientNames.put(
                        ((Number) row.get("id")).longValue(),
                        String.valueOf(row.get("name"))));

        return users.stream()
                .map(u -> {
                    List<Long> ids = grants.getOrDefault(u.getId(), List.of());
                    List<String> names = ids.stream()
                            .map(clientNames::get)
                            .filter(java.util.Objects::nonNull)
                            .toList();
                    return new UserView(u.getId(), u.getUsername(), u.getDisplayName(),
                            u.getRole(), u.getEnabled(), ids, names,
                            u.getLastLoginAt() == null ? null : u.getLastLoginAt().toString(),
                            Boolean.TRUE.equals(u.getMustChangePassword()),
                            u.getAvatarPath());
                })
                .toList();
    }

    @Transactional
    public UserView create(UserRequest req) {
        requireAdmin();
        Long exists = userMapper.selectCount(new QueryWrapper<SysUser>().eq("username", req.username()));
        if (exists != null && exists > 0) {
            throw new BizException("用户名已存在");
        }
        SysUser user = new SysUser();
        user.setUsername(req.username());
        user.setPasswordHash(passwordEncoder.encode(req.password()));
        user.setDisplayName(req.displayName());
        user.setRole(req.role() == null ? "MEMBER" : req.role());
        user.setEnabled(true);
        // 建号时设的密码就是可用密码，不强制首次登录改密
        user.setMustChangePassword(false);
        user.setFailedAttempts(0);
        user.setCreatedAt(OffsetDateTime.now());
        user.setUpdatedAt(OffsetDateTime.now());
        userMapper.insert(user);

        List<Long> clientIds = req.clientIds() == null ? List.of() : req.clientIds();
        for (Long cid : clientIds) {
            ClientGrant g = new ClientGrant();
            g.setUserId(user.getId());
            g.setClientId(cid);
            g.setAccessLevel("WRITE");
            g.setGrantedAt(OffsetDateTime.now());
            grantMapper.insert(g);
        }
        return new UserView(user.getId(), user.getUsername(), user.getDisplayName(),
                user.getRole(), user.getEnabled(), clientIds, List.of(), null,
                Boolean.TRUE.equals(user.getMustChangePassword()), null);
    }

    @Transactional
    public void regrant(Long userId, List<Long> clientIds) {
        requireAdmin();
        grantMapper.delete(new QueryWrapper<ClientGrant>().eq("user_id", userId));
        if (clientIds == null) return;
        for (Long cid : clientIds) {
            ClientGrant g = new ClientGrant();
            g.setUserId(userId);
            g.setClientId(cid);
            g.setAccessLevel("WRITE");
            g.setGrantedAt(OffsetDateTime.now());
            grantMapper.insert(g);
        }
    }

    /** 改角色。不允许把最后一个启用的 ADMIN 降级。 */
    @Transactional
    public UserView changeRole(Long userId, String role) {
        requireAdmin();
        if (!"ADMIN".equals(role) && !"MEMBER".equals(role)) {
            throw new BizException("角色只能是 ADMIN 或 MEMBER");
        }
        SysUser user = mustGet(userId);
        if ("ADMIN".equals(user.getRole()) && !"ADMIN".equals(role)) {
            assertNotLastAdmin(userId, "不能把最后一个管理员降级");
        }
        user.setRole(role);
        user.setUpdatedAt(OffsetDateTime.now());
        userMapper.updateById(user);
        return toView(user);
    }

    /** 启用/停用。不允许停用自己，也不允许停用最后一个管理员。 */
    @Transactional
    public UserView changeEnabled(Long userId, boolean enabled) {
        requireAdmin();
        if (userId.equals(CurrentUser.get().id()) && !enabled) {
            throw new BizException("不能停用自己的账号");
        }
        SysUser user = mustGet(userId);
        if (!enabled) {
            assertNotLastAdmin(userId, "不能停用最后一个管理员");
        }
        user.setEnabled(enabled);
        user.setUpdatedAt(OffsetDateTime.now());
        userMapper.updateById(user);
        return toView(user);
    }

    /** 管理员重置密码：重置后的密码可直接使用，不再强制改密。 */
    @Transactional
    public void resetPassword(Long userId, String newPassword) {
        requireAdmin();
        if (newPassword == null || newPassword.length() < 8) {
            throw new BizException("新密码至少 8 位");
        }
        SysUser user = mustGet(userId);
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        user.setMustChangePassword(false);
        user.setFailedAttempts(0);
        user.setLockedUntil(null);
        user.setPasswordChangedAt(OffsetDateTime.now());
        user.setUpdatedAt(OffsetDateTime.now());
        userMapper.updateById(user);
    }

    /** 解锁（管理员手动解除锁定）。 */
    @Transactional
    public void unlock(Long userId) {
        requireAdmin();
        mustGet(userId);
        // 不能用 updateById：MyBatis-Plus 默认 NOT_NULL 策略会跳过 null 字段，
        // locked_until = null 永远写不进库，导致解锁无效。
        jdbc.update("UPDATE sys_user SET locked_until = NULL, failed_attempts = 0, updated_at = now() WHERE id = ?", userId);
    }

    @Transactional
    public void delete(Long userId) {
        requireAdmin();
        if (userId.equals(CurrentUser.get().id())) {
            throw new BizException("不能删除自己的账号");
        }
        SysUser user = mustGet(userId);
        assertNotLastAdmin(userId, "不能删除最后一个管理员");
        grantMapper.delete(new QueryWrapper<ClientGrant>().eq("user_id", userId));
        userMapper.deleteById(userId);
    }

    /**
     * 按账号聚合的登录统计。
     * 每个账号一行：总次数 / 成功 / 失败 / 最近登录时间 / 最近 IP / 最近失败原因。
     */
    public List<Map<String, Object>> auditSummary() {
        requireAdmin();
        return jdbc.queryForList("""
                SELECT
                    a.username,
                    count(*)                                              AS total,
                    count(*) FILTER (WHERE a.success)                     AS success_count,
                    count(*) FILTER (WHERE NOT a.success)                 AS fail_count,
                    max(a.created_at)                                     AS last_at,
                    (array_agg(a.ip ORDER BY a.created_at DESC))[1]       AS last_ip,
                    count(*) FILTER (WHERE NOT a.success
                        AND a.created_at > now() - interval '24 hours')   AS fail_24h,
                    (array_agg(a.reason ORDER BY a.created_at DESC)
                        FILTER (WHERE NOT a.success))[1]                  AS last_fail_reason
                FROM sys_login_audit a
                GROUP BY a.username
                ORDER BY total DESC, last_at DESC
                """);
    }

    /** 登录审计明细（可按账号过滤，仅管理员）。 */
    public List<Map<String, Object>> recentAudit(String username, int limit) {
        requireAdmin();
        int n = Math.min(Math.max(limit, 1), 1000);
        if (username == null || username.isBlank()) {
            return jdbc.queryForList(
                    "SELECT username, success, reason, ip, user_agent, created_at "
                            + "FROM sys_login_audit ORDER BY id DESC LIMIT ?", n);
        }
        return jdbc.queryForList(
                "SELECT username, success, reason, ip, user_agent, created_at "
                        + "FROM sys_login_audit WHERE username = ? ORDER BY id DESC LIMIT ?", username, n);
    }

    /** 兼容旧签名 */
    public List<Map<String, Object>> recentAudit(int limit) {
        return recentAudit(null, limit);
    }

    private void assertNotLastAdmin(Long excludeUserId, String msg) {
        Integer n = jdbc.queryForObject(
                "SELECT count(*) FROM sys_user WHERE role = 'ADMIN' AND enabled = TRUE AND id <> ?",
                Integer.class, excludeUserId);
        if (n == null || n == 0) {
            throw new BizException(msg);
        }
    }

    private SysUser mustGet(Long id) {
        SysUser u = userMapper.selectById(id);
        if (u == null) throw new BizException(HttpStatus.NOT_FOUND, "用户不存在");
        return u;
    }

    private UserView toView(SysUser u) {
        List<Long> ids = grantMapper.findClientIdsByUser(u.getId());
        List<String> names = ids.isEmpty() ? List.of() : jdbc.queryForList(
                "SELECT name FROM crm_client WHERE id = ANY(?) AND deleted_at IS NULL ORDER BY name",
                jdbc.queryForObject("SELECT array_agg(?)", Object.class, ids))
                .stream().map(r -> String.valueOf(r.get("name"))).toList();
        return new UserView(u.getId(), u.getUsername(), u.getDisplayName(), u.getRole(),
                u.getEnabled(), ids, names,
                u.getLastLoginAt() == null ? null : u.getLastLoginAt().toString(),
                Boolean.TRUE.equals(u.getMustChangePassword()), u.getAvatarPath());
    }

    private void requireAdmin() {
        if (!CurrentUser.get().isAdmin()) {
            throw new BizException(HttpStatus.FORBIDDEN, "仅管理员可管理用户");
        }
    }
}