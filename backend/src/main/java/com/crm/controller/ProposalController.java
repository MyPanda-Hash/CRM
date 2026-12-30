package com.crm.controller;

import com.crm.ai.ProposalService;
import com.crm.common.ApiResponse;
import com.crm.entity.Proposal;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/proposals")
public class ProposalController {

    private final ProposalService service;

    public ProposalController(ProposalService service) {
        this.service = service;
    }

    @GetMapping
    public ApiResponse<List<Proposal>> list(@RequestParam Long clientId) {
        return ApiResponse.ok(service.listByClient(clientId));
    }

    @GetMapping("/{id}")
    public ApiResponse<Proposal> get(@PathVariable Long id) {
        return ApiResponse.ok(service.get(id));
    }

    @PostMapping
    public ApiResponse<Proposal> createManual(@RequestParam Long clientId,
                                              @RequestBody(required = false) ProposalService.SaveRequest req) {
        return ApiResponse.ok(service.createManual(clientId, req));
    }

    @PostMapping("/generate")
    public ApiResponse<Proposal> generate(@RequestBody ProposalService.GenerateRequest req) {
        return ApiResponse.ok(service.generate(req));
    }

    @PostMapping("/{id}/generate-internal-spec")
    public ApiResponse<Proposal> generateInternalSpec(@PathVariable Long id) {
        return ApiResponse.ok(service.regenerateInternalSpec(id));
    }

    @PostMapping("/{id}/generate-ppt")
    public ApiResponse<Proposal> generatePpt(@PathVariable Long id) {
        return ApiResponse.ok(service.regeneratePpt(id));
    }

    @PostMapping("/{id}/generate-mindmap")
    public ApiResponse<Proposal> generateMindmap(@PathVariable Long id) {
        return ApiResponse.ok(service.regenerateMindmap(id));
    }

    @PutMapping("/{id}")
    public ApiResponse<Proposal> save(@PathVariable Long id, @RequestBody ProposalService.SaveRequest req) {
        return ApiResponse.ok(service.save(id, req));
    }

    @PostMapping("/{id}/clone")
    public ApiResponse<Proposal> cloneVersion(@PathVariable Long id,
                                              @RequestBody(required = false) ProposalService.CloneRequest req) {
        return ApiResponse.ok(service.cloneVersion(id, req == null ? null : req.title()));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        service.delete(id);
        return ApiResponse.okEmpty();
    }

    @PostMapping("/{id}/create-contract")
    public ApiResponse<Map<String, Object>> createContract(
            @PathVariable Long id,
            @RequestBody(required = false) ProposalService.CreateContractRequest req) {
        return ApiResponse.ok(service.createContractDraft(id, req));
    }

    @GetMapping("/{id}/export")
    public ResponseEntity<byte[]> export(@PathVariable Long id,
                                         @RequestParam(defaultValue = "md") String format,
                                         @RequestParam(defaultValue = "client") String audience) {
        ProposalService.ExportFile file = service.export(id, format, audience);
        ContentDisposition cd = ContentDisposition.attachment()
                .filename(file.filename(), StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, cd.toString())
                .contentType(MediaType.parseMediaType(file.contentType()))
                .body(file.bytes());
    }
}
