package com.crm.controller;

import com.crm.ai.ProposalTemplateService;
import com.crm.common.ApiResponse;
import com.crm.entity.ProposalTemplate;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/proposal-templates")
public class ProposalTemplateController {

    private final ProposalTemplateService service;

    public ProposalTemplateController(ProposalTemplateService service) {
        this.service = service;
    }

    @GetMapping
    public ApiResponse<List<ProposalTemplate>> list() {
        return ApiResponse.ok(service.list());
    }

    @GetMapping("/{id}")
    public ApiResponse<ProposalTemplate> get(@PathVariable Long id) {
        return ApiResponse.ok(service.get(id));
    }

    @PostMapping
    public ApiResponse<ProposalTemplate> create(@RequestBody ProposalTemplate req) {
        return ApiResponse.ok(service.create(req));
    }

    @PutMapping("/{id}")
    public ApiResponse<ProposalTemplate> update(@PathVariable Long id, @RequestBody ProposalTemplate req) {
        return ApiResponse.ok(service.update(id, req));
    }

    @PostMapping("/{id}/clone")
    public ApiResponse<ProposalTemplate> cloneTemplate(@PathVariable Long id,
                                                       @RequestBody(required = false) Map<String, String> body) {
        String name = body == null ? null : body.get("name");
        return ApiResponse.ok(service.cloneTemplate(id, name));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        service.delete(id);
        return ApiResponse.okEmpty();
    }
}
