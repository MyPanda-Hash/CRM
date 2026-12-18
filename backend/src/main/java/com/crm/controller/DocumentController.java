package com.crm.controller;

import com.crm.common.ApiResponse;
import com.crm.entity.Document;
import com.crm.service.DocumentService;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

@RestController
@RequestMapping("/api/documents")
public class DocumentController {

    private final DocumentService service;

    public DocumentController(DocumentService service) {
        this.service = service;
    }

    @GetMapping
    public ApiResponse<List<Document>> list(@RequestParam Long clientId,
                                            @RequestParam(required = false) String category) {
        return ApiResponse.ok(service.listByClient(clientId, category));
    }

    /** 项目维度：该项目的全部资料（需求书/合同/设计/代码包/验收单） */
    @GetMapping("/by-project")
    public ApiResponse<List<Document>> byProject(@RequestParam Long projectId) {
        return ApiResponse.ok(service.listByProject(projectId));
    }

    @GetMapping("/{id}")
    public ApiResponse<Document> get(@PathVariable Long id) {
        return ApiResponse.ok(service.get(id));
    }

    @PostMapping("/upload")
    public ApiResponse<Document> upload(@RequestParam Long clientId,
                                        @RequestParam(required = false) Long projectId,
                                        @RequestParam(required = false) String category,
                                        @RequestParam(required = false) String title,
                                        @RequestParam("file") MultipartFile file) throws IOException {
        return ApiResponse.ok(service.upload(clientId, projectId, category, title, file));
    }

    @GetMapping("/{id}/download")
    public ResponseEntity<Resource> download(@PathVariable Long id) {
        Document d = service.get(id);
        Path p = service.resolveFile(d);
        Resource res = new FileSystemResource(p);
        String encoded = URLEncoder.encode(d.getOriginalName(), StandardCharsets.UTF_8)
                .replace("+", "%20");
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename*=UTF-8''" + encoded)
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(res);
    }

    /**
     * 预览：浏览器内直接看，不触发下载。
     * Content-Type 用上传时记录的 MIME（PDF → application/pdf，浏览器内置阅读器接管）。
     */
    @GetMapping("/{id}/preview")
    public ResponseEntity<Resource> preview(@PathVariable Long id) {
        Document d = service.get(id);
        Path p = service.resolveFile(d);

        MediaType type = MediaType.APPLICATION_OCTET_STREAM;
        String mime = d.getMimeType();
        if (mime != null && !mime.isBlank()) {
            try {
                type = MediaType.parseMediaType(mime);
            } catch (Exception ignored) { }
        }

        String encoded = URLEncoder.encode(d.getOriginalName(), StandardCharsets.UTF_8)
                .replace("+", "%20");

        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "inline; filename*=UTF-8''" + encoded)
                .contentType(type)
                .header(HttpHeaders.CACHE_CONTROL, "private, max-age=300")
                .body(new FileSystemResource(p));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        service.delete(id);
        return ApiResponse.okEmpty();
    }
}