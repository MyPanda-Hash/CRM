package com.crm.security;

import java.util.Set;

/**
 * 当前登录用户。clientIds 为 NULL 表示管理员（全部客户可见），
 * 非 NULL 时只允许访问集合内的客户数据。
 */
public record AuthUser(
        Long id,
        String username,
        String displayName,
        String role,
        Set<Long> clientIds
) {

    public boolean isAdmin() {
        return "ADMIN".equals(role);
    }

    /** 管理员返回 null（= 不过滤）；普通用户返回授权客户集合。 */
    public Set<Long> scopeFilter() {
        return isAdmin() ? null : clientIds;
    }

    public boolean canRead(Long clientId) {
        return isAdmin() || (clientIds != null && clientIds.contains(clientId));
    }
}
