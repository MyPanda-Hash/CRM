package com.crm.dto;

import com.crm.ai.RequirementDedupe;

import java.util.List;

/** 人工确认后的需求候选批量入库。 */
public record RequirementBatchRequest(Long clientId, Long projectId,
                                      List<RequirementDedupe.Candidate> items) {
}
