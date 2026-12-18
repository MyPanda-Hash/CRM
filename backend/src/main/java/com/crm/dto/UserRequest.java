package com.crm.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

public record UserRequest(
        @NotBlank(message = "用户名不能为空") @Size(max = 64) String username,
        @NotBlank(message = "密码不能为空") @Size(min = 8, max = 64, message = "密码至少 8 位") String password,
        @NotBlank(message = "显示名不能为空") @Size(max = 64) String displayName,
        String role,
        List<Long> clientIds
) {
}
