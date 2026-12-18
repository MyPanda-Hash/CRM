package com.crm.dto;

/**
 * 仓库凭据设置请求。
 * secret 留空表示「不改动已有凭据」，只调整认证方式。
 */
public record CredentialRequest(String authType, String secret) {
}
