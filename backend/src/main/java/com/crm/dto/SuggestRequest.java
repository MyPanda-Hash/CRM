package com.crm.dto;

import java.util.List;

/**
 * AI 需求抽取请求。
 * text 非空时只吃这段粘贴文本（调研记录），不再读资料库；
 * text 为空时用 documentIds，为空则自动挑该客户的需求书/其他资料。
 */
public record SuggestRequest(Long clientId, Long projectId, List<Long> documentIds, String text) {
}
