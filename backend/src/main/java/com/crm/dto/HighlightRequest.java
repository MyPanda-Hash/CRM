package com.crm.dto;

import java.util.List;

/**
 * 公共代码库条目的新增/修改请求。
 * clientId 是来源客户，只用于审计与脱敏标签；maskedClient 仅在没有来源客户时生效
 * （用于「本团队内部实现」这类内部代码，避免被标成「某客户」）。
 */
public record HighlightRequest(
        Long clientId,
        Long codeSourceId,
        String sourcePath,
        String language,
        String title,
        String snippet,
        Integer startLine,
        String reason,
        String role,
        String pattern,
        List<String> tags,
        String demoUrl,
        String status,
        String maskedClient,
        String area
) {
}
