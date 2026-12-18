package com.crm.dto;

import java.util.List;

/** 客户画像保存请求：字段为空表示沿用上一版或留空。 */
public record ProfileSaveRequest(
        String summary,
        String industry,
        String scale,
        List<String> businessTraits,
        List<String> techStack,
        List<String> painPoints,
        List<String> decisionChain,
        List<String> risks,
        String origin
) {
}
