package com.crm.dto;

import java.time.OffsetDateTime;
import java.util.List;

/** 公共代码库对外视图：不暴露未脱敏的客户名，clientId 也不直接给前端。 */
public record HighlightView(
        Long id,
        String title,
        String snippet,
        Integer startLine,
        String language,
        String area,
        String pattern,
        List<String> tags,
        String reason,
        String role,
        String sourcePath,
        String demoUrl,
        String maskedClient,
        String sourceClient,
        String status,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt,
        boolean canEdit,
        List<AssetView> assets
) {
    public record AssetView(Long id, String kind, String mimeType, Long sizeBytes,
                            String caption, String origin, String url) {
    }
}
