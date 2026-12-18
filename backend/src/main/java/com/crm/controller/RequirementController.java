package com.crm.controller;

import com.crm.ai.RequirementAiService;
import com.crm.common.ApiResponse;
import com.crm.dto.RequirementBatchRequest;
import com.crm.entity.Requirement;
import com.crm.service.RequirementService;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/requirements")
public class RequirementController {

    private final RequirementService service;
    private final RequirementAiService aiService;

    public RequirementController(RequirementService service, RequirementAiService aiService) {
        this.service = service;
        this.aiService = aiService;
    }

    @GetMapping
    public ApiResponse<List<Requirement>> list(@RequestParam(required = false) Long clientId,
                                               @RequestParam(required = false) String status,
                                               @RequestParam(required = false) String keyword) {
        return ApiResponse.ok(clientId == null ? service.listAll() : service.listByClient(clientId, status, keyword));
    }

    @GetMapping("/{id}")
    public ApiResponse<Requirement> get(@PathVariable Long id) {
        return ApiResponse.ok(service.get(id));
    }

    @GetMapping("/board")
    public ApiResponse<List<Map<String, Object>>> board(@RequestParam Long clientId) {
        return ApiResponse.ok(service.board(clientId));
    }

    @PostMapping
    public ApiResponse<Requirement> create(@RequestBody Requirement req) {
        return ApiResponse.ok(service.create(req));
    }

    /** 人工确认后的 AI 候选批量入库。 */
    @PostMapping("/batch")
    public ApiResponse<List<Requirement>> batch(@RequestBody RequirementBatchRequest req) {
        return ApiResponse.ok(aiService.batchCreate(req));
    }

    @PutMapping("/{id}")
    public ApiResponse<Requirement> update(@PathVariable Long id, @RequestBody Requirement req) {
        return ApiResponse.ok(service.update(id, req));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        service.delete(id);
        return ApiResponse.okEmpty();
    }
}
