package com.crm.controller;

import com.crm.ai.AgentEngine;
import com.crm.ai.CrmTools;
import com.crm.ai.LlmClient;
import com.crm.common.ApiResponse;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/agent")
public class AgentController {

    private final AgentEngine engine;
    private final CrmTools tools;
    private final LlmClient llm;

    public AgentController(AgentEngine engine, CrmTools tools, LlmClient llm) {
        this.engine = engine;
        this.tools = tools;
        this.llm = llm;
    }

    @GetMapping("/status")
    public ApiResponse<Map<String, Object>> status() {
        return ApiResponse.ok(Map.of(
                "enabled", llm.enabled(),
                "model", llm.getModel(),
                "tools", tools.schemas().size()));
    }

    /** 对话：带历史 + 当前问题，返回模型最终回答 */
    public record ChatRequest(String question, List<Map<String, Object>> history) {
    }

    @PostMapping("/chat/{clientId}")
    public ApiResponse<Map<String, Object>> chat(@PathVariable Long clientId,
                                                 @RequestBody ChatRequest req) {
        if (req.question() == null || req.question().isBlank()) {
            return ApiResponse.fail("问题不能为空");
        }
        AgentEngine.TurnResult r = engine.runTurn(clientId, req.history(), req.question());
        return ApiResponse.ok(Map.of(
                "text", r.text(),
                "rounds", r.rounds(),
                "toolsUsed", r.toolsUsed()));
    }
}
