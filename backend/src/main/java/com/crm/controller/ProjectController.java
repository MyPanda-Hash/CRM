package com.crm.controller;

import com.crm.common.ApiResponse;
import com.crm.dto.ProjectRequest;
import com.crm.entity.Project;
import com.crm.service.ProjectService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/projects")
public class ProjectController {

    private final ProjectService projectService;

    public ProjectController(ProjectService projectService) {
        this.projectService = projectService;
    }

    @GetMapping
    public ApiResponse<List<Project>> list(@RequestParam(required = false) Long clientId) {
        return ApiResponse.ok(clientId == null
                ? projectService.listAll()
                : projectService.listByClient(clientId));
    }

    /** 全局项目框架（不属于任何客户） */
    @GetMapping("/global")
    public ApiResponse<List<Project>> global() {
        return ApiResponse.ok(projectService.listGlobal());
    }

    @GetMapping("/{id}")
    public ApiResponse<Project> get(@PathVariable Long id) {
        return ApiResponse.ok(projectService.get(id));
    }

    /** 项目级统计：需求/文档/代码库数量与存储占用 */
    @GetMapping("/{id}/stats")
    public ApiResponse<Map<String, Object>> stats(@PathVariable Long id) {
        return ApiResponse.ok(projectService.stats(id));
    }

    @GetMapping("/stats")
    public ApiResponse<List<Map<String, Object>>> statsByClient(@RequestParam Long clientId) {
        return ApiResponse.ok(projectService.statsByClient(clientId));
    }

    @PostMapping
    public ApiResponse<Project> create(@Valid @RequestBody ProjectRequest req) {
        return ApiResponse.ok(projectService.create(req));
    }

    @PutMapping("/{id}")
    public ApiResponse<Project> update(@PathVariable Long id, @Valid @RequestBody ProjectRequest req) {
        return ApiResponse.ok(projectService.update(id, req));
    }

    @PatchMapping("/{id}/progress")
    public ApiResponse<Project> progress(@PathVariable Long id, @RequestBody Map<String, Integer> body) {
        return ApiResponse.ok(projectService.updateProgress(id, body.get("progress")));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        projectService.delete(id);
        return ApiResponse.okEmpty();
    }
}