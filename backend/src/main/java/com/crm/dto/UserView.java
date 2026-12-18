package com.crm.dto;

import java.util.List;

public record UserView(
        Long id,
        String username,
        String displayName,
        String role,
        Boolean enabled,
        List<Long> clientIds,
        List<String> clientNames,
        String lastLoginAt,
        Boolean mustChangePassword,
        String avatarPath
) {
}
