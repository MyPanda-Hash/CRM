package com.crm.controller;

import com.crm.ai.AiClient;
import com.crm.ai.ClientProfileService;
import com.crm.ai.CrmAiService;
import com.crm.ai.RequirementAiService;
import com.crm.common.ApiResponse;
import com.crm.common.BizException;
import com.crm.dto.SuggestRequest;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/ai")
public class AiController {

    private final CrmAiService service;
    private final AiClient aiClient;
    private final ClientProfileService profileService;
    private final RequirementAiService requirementAiService;

    public AiController(CrmAiService service, AiClient aiClient,
                        ClientProfileService profileService,
                        RequirementAiService requirementAiService) {
        this.service = service;
        this.aiClient = aiClient;
        this.profileService = profileService;
        this.requirementAiService = requirementAiService;
    }

    @GetMapping("/status")
    public ApiResponse<Map<String, Object>> status() {
        return ApiResponse.ok(Map.of(
                "enabled", aiClient.enabled(),
                "model", aiClient.getModel()));
    }

    @PostMapping("/analyze-client/{clientId}")
    public ApiResponse<Map<String, String>> analyzeClient(@PathVariable Long clientId) {
        return ApiResponse.ok(Map.of("result", service.analyzeClient(clientId)));
    }

    @PostMapping("/summarize-document/{documentId}")
    public ApiResponse<Map<String, String>> summarize(@PathVariable Long documentId) {
        return ApiResponse.ok(Map.of("result", service.summarizeDocument(documentId)));
    }

    @PostMapping("/extract-requirements/{documentId}")
    public ApiResponse<Map<String, String>> extract(@PathVariable Long documentId) {
        return ApiResponse.ok(Map.of("result", service.extractRequirements(documentId)));
    }

    @PostMapping("/chat/{clientId}")
    public ApiResponse<Map<String, String>> chat(@PathVariable Long clientId,
                                                 @RequestBody Map<String, String> body) {
        String q = body.get("question");
        return ApiResponse.ok(Map.of("result", service.chat(clientId, q)));
    }

    /** 客户画像草稿：AI 生成结构化字段，不落库；前端确认后走 PUT /api/clients/{id}/profile。 */
    @PostMapping("/profile-draft/{clientId}")
    public ApiResponse<Map<String, Object>> profileDraft(@PathVariable Long clientId) {
        return ApiResponse.ok(profileService.draft(clientId));
    }

    /**
     * 需求候选：从资料正文或粘贴的调研记录抽取，不落库；人工勾选后走 POST /api/requirements/batch。
     * 传 text 即为「AI 需求导入」：把零散记录拆成结构化候选。
     */
    @PostMapping("/suggest-requirements")
    public ApiResponse<RequirementAiService.SuggestResult> suggestRequirements(@RequestBody SuggestRequest req) {
        if (req == null || req.clientId() == null) {
            throw new BizException("缺少 clientId");
        }
        if (req.text() != null && req.text().length() > 40000) {
            throw new BizException("粘贴内容过长，请分两次导入（单次 4 万字以内）");
        }
        return ApiResponse.ok(requirementAiService.suggest(
                req.clientId(), req.projectId(), req.documentIds(), req.text()));
    }
}
