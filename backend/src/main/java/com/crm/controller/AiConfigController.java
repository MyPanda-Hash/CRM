package com.crm.controller;

import com.crm.ai.AiModelConfigService;
import com.crm.common.ApiResponse;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/ai-config")
public class AiConfigController {

    private final AiModelConfigService service;

    public AiConfigController(AiModelConfigService service) {
        this.service = service;
    }

    @GetMapping
    public ApiResponse<Map<String, Object>> state() {
        return ApiResponse.ok(service.state());
    }

    @PostMapping
    public ApiResponse<Map<String, Object>> create(@RequestBody AiModelConfigService.SaveRequest req) {
        return ApiResponse.ok(service.create(req));
    }

    @PutMapping("/{id}")
    public ApiResponse<Map<String, Object>> update(@PathVariable Long id,
                                                   @RequestBody AiModelConfigService.SaveRequest req) {
        return ApiResponse.ok(service.update(id, req));
    }

    @PostMapping("/{id}/activate")
    public ApiResponse<Map<String, Object>> activate(@PathVariable Long id) {
        return ApiResponse.ok(service.activate(id));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Map<String, Object>> delete(@PathVariable Long id) {
        return ApiResponse.ok(service.delete(id));
    }

    @PostMapping("/test")
    public ApiResponse<Map<String, Object>> test(@RequestBody AiModelConfigService.ProbeRequest req) {
        return ApiResponse.ok(service.test(req));
    }

    @PostMapping("/models")
    public ApiResponse<Map<String, Object>> models(@RequestBody AiModelConfigService.ProbeRequest req) {
        return ApiResponse.ok(service.listModels(req));
    }
}
