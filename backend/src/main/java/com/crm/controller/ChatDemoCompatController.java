package com.crm.controller;

import com.crm.common.ApiResponse;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 兼容 /chat/ 子应用的辅助端点（/ai-api 被 serve-crm.mjs 重写到 /api）。
 */
@RestController
@RequestMapping("/api")
public class ChatDemoCompatController {

    @GetMapping("/todos")
    public ApiResponse<List<Object>> todos() {
        return ApiResponse.ok(List.of());
    }

    @GetMapping("/assistant/briefing/board")
    public ApiResponse<Map<String, Object>> briefingBoard() {
        return ApiResponse.ok(Map.of("headline", "", "stats", List.of(), "decisions", List.of()));
    }

    @GetMapping("/plugins/commands")
    public ApiResponse<List<Object>> pluginCommands() {
        return ApiResponse.ok(List.of());
    }

    @PostMapping("/chat-archive/sync")
    public ApiResponse<Map<String, Object>> chatArchiveSync(@RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(Map.of());
    }
}
