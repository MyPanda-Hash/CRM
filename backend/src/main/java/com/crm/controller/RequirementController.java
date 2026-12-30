package com.crm.controller;

import com.crm.ai.RequirementAiService;
import com.crm.ai.RequirementRefineService;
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
    private final RequirementRefineService refineService;

    public RequirementController(RequirementService service,
                                 RequirementAiService aiService,
                                 RequirementRefineService refineService) {
        this.service = service;
        this.aiService = aiService;
        this.refineService = refineService;
    }

    @GetMapping
    public ApiResponse<List<Requirement>> list(@RequestParam(required = false) Long clientId,
                                               @RequestParam(required = false) String status,
                                               @RequestParam(required = false) String keyword,
                                               @RequestParam(required = false) String category,
                                               @RequestParam(required = false) Boolean openOnly,
                                               @RequestParam(required = false) Long projectId) {
        return ApiResponse.ok(clientId == null
                ? service.listAll()
                : service.listByClient(clientId, status, keyword, category, openOnly, projectId));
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

    /** AI 针对当前需求/问题点生成澄清提问清单。 */
    @PostMapping("/{id}/ai-questions")
    public ApiResponse<Map<String, Object>> aiQuestions(
            @PathVariable Long id,
            @RequestBody(required = false) RequirementRefineService.QuestionRequest req) {
        return ApiResponse.ok(refineService.generateQuestions(id, req == null ? null : req.focusNote()));
    }

    /** 根据销售的问答与补充，生成深化修订草稿（传 apply=true 可直接入库）。 */
    @PostMapping("/{id}/ai-refine")
    public ApiResponse<Map<String, Object>> aiRefine(
            @PathVariable Long id,
            @RequestBody RequirementRefineService.RefineRequest req) {
        return ApiResponse.ok(refineService.refine(id, req));
    }

    /** 确认采纳深化结果并追加一轮问答深化记录。 */
    @PostMapping("/{id}/apply-refine")
    public ApiResponse<Requirement> applyRefine(
            @PathVariable Long id,
            @RequestBody RequirementRefineService.ApplyRefineRequest req) {
        return ApiResponse.ok(refineService.applyRefine(id, req));
    }
}
