package com.crm.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ClientRequest(
        @NotBlank(message = "客户名称不能为空")
        @Size(max = 200, message = "客户名称过长")
        String name,
        @Size(max = 64) String shortName,
        @Size(max = 64) String industry,
        @Size(max = 32) String scale,
        String status,
        String remark
) {
}
