package com.crm.controller;

import com.crm.ai.IntakeService;
import com.crm.common.ApiResponse;
import com.crm.entity.IntakeRecord;
import com.crm.entity.Requirement;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/intake")
public class IntakeController {

    private final IntakeService service;

    public IntakeController(IntakeService service) {
        this.service = service;
    }

    @GetMapping("/capabilities")
    public ApiResponse<Map<String, Object>> capabilities() {
        return ApiResponse.ok(service.capabilities());
    }

    @GetMapping
    public ApiResponse<List<IntakeRecord>> list(@RequestParam Long clientId) {
        return ApiResponse.ok(service.listByClient(clientId));
    }

    @GetMapping("/{id}")
    public ApiResponse<IntakeRecord> get(@PathVariable Long id) {
        return ApiResponse.ok(service.get(id));
    }

    @PostMapping
    public ApiResponse<IntakeRecord> create(@RequestBody IntakeRecord req) {
        return ApiResponse.ok(service.create(req));
    }

    @PutMapping("/{id}")
    public ApiResponse<IntakeRecord> update(@PathVariable Long id, @RequestBody IntakeRecord req) {
        return ApiResponse.ok(service.update(id, req));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        service.delete(id);
        return ApiResponse.okEmpty();
    }

    @PostMapping(value = "/upload-file", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<Map<String, Object>> uploadFile(@RequestParam Long clientId,
                                                       @RequestPart("file") MultipartFile file) throws IOException {
        return ApiResponse.ok(service.uploadFile(clientId, file));
    }

    @PostMapping(value = "/transcribe", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<Map<String, Object>> transcribe(@RequestParam Long clientId,
                                                       @RequestPart("file") MultipartFile file) throws IOException {
        return ApiResponse.ok(service.transcribeAudio(clientId, file));
    }

    @PostMapping("/{id}/analyze")
    public ApiResponse<Map<String, Object>> analyze(@PathVariable Long id) {
        return ApiResponse.ok(service.analyze(id));
    }

    @PostMapping("/{id}/commit")
    public ApiResponse<List<Requirement>> commit(@PathVariable Long id,
                                                 @RequestBody IntakeService.CommitRequest req) {
        return ApiResponse.ok(service.commitToRequirements(id, req));
    }
}
