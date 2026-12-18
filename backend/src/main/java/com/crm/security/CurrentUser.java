package com.crm.security;

import com.crm.common.BizException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

public final class CurrentUser {

    private CurrentUser() {
    }

    public static AuthUser get() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof AuthUser user)) {
            throw new BizException(HttpStatus.UNAUTHORIZED, "未登录");
        }
        return user;
    }

    /** 越权访问与不存在返回同一错误，避免探测客户是否存在。 */
    public static void assertCanRead(Long clientId) {
        if (!get().canRead(clientId)) {
            throw new BizException(HttpStatus.FORBIDDEN, "无权访问该客户");
        }
    }
}
