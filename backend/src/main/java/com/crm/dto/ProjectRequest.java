package com.crm.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;

public record ProjectRequest(
        /** GLOBAL = 全局项目框架（不属于任何客户，需管理员）；CLIENT = 客户项目 */
        String scope,
        /** 全局框架时为 null */
        Long clientId,
        Long parentProjectId,
        @NotBlank(message = "项目名称不能为空") @Size(max = 200) String name,
        @Size(max = 64) String phase,
        String status,
        Long managerUserId,
        BigDecimal budget,
        @Min(0) @Max(100) Integer progress,
        LocalDate startDate,
        LocalDate goLiveDate,
        LocalDate actualEndDate,
        String remark
) {
}
