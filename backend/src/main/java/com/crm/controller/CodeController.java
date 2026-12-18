package com.crm.controller;

import com.crm.code.CodeBrowseService;
import com.crm.code.CodeSourceService;
import com.crm.code.CodeUploadService;
import com.crm.common.ApiResponse;
import com.crm.entity.CodeSource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * 代码分区：拉取下来的（PULLED）与本地上传的（UPLOADED）都在这里，
 * 上传只写 uploaded 分区，pulled 分区由仓库拉取任务独占。
 */
@RestController
@RequestMapping("/api/code")
public class CodeController {

    private final CodeSourceService sourceService;
    private final CodeUploadService uploadService;
    private final CodeBrowseService browseService;

    public CodeController(CodeSourceService sourceService, CodeUploadService uploadService,
                          CodeBrowseService browseService) {
        this.sourceService = sourceService;
        this.uploadService = uploadService;
        this.browseService = browseService;
    }

    @GetMapping("/sources")
    public ApiResponse<List<CodeSource>> list(@RequestParam Long clientId,
                                              @RequestParam(required = false) String kind) {
        return ApiResponse.ok(sourceService.listByClient(clientId, kind));
    }

    @GetMapping("/sources/{id}")
    public ApiResponse<CodeSource> get(@PathVariable Long id) {
        return ApiResponse.ok(sourceService.get(id));
    }

    /** zip 上传 */
    @PostMapping("/upload")
    public ApiResponse<CodeSource> upload(@RequestParam Long clientId,
                                          @RequestParam(required = false) Long repoId,
                                          @RequestParam(required = false) String name,
                                          @RequestParam("file") MultipartFile file) {
        return ApiResponse.ok(uploadService.uploadZip(clientId, repoId, name, file));
    }

    /** 文件夹上传：files 与 paths 一一对应，paths 为相对路径 */
    @PostMapping("/upload-files")
    public ApiResponse<CodeSource> uploadFiles(@RequestParam Long clientId,
                                               @RequestParam(required = false) Long repoId,
                                               @RequestParam(required = false) String name,
                                               @RequestParam("files") List<MultipartFile> files,
                                               @RequestParam(value = "paths", required = false) List<String> paths) {
        return ApiResponse.ok(uploadService.uploadFiles(clientId, repoId, name, files, paths));
    }

    @GetMapping("/sources/{id}/tree")
    public ApiResponse<List<CodeBrowseService.Node>> tree(@PathVariable Long id,
                                                          @RequestParam(required = false) String path) {
        CodeSource src = sourceService.get(id);
        return ApiResponse.ok(browseService.list(src, path));
    }

    @GetMapping("/sources/{id}/file")
    public ApiResponse<CodeBrowseService.FileView> file(@PathVariable Long id,
                                                        @RequestParam String path) {
        CodeSource src = sourceService.get(id);
        return ApiResponse.ok(browseService.read(src, path));
    }

    @GetMapping("/sources/{id}/download")
    public ResponseEntity<byte[]> download(@PathVariable Long id,
                                           @RequestParam String path) {
        CodeSource src = sourceService.get(id);
        byte[] data = browseService.download(src, path);
        String name = path.contains("/") ? path.substring(path.lastIndexOf('/') + 1) : path;
        ContentDisposition cd = ContentDisposition.attachment()
                .filename(name, java.nio.charset.StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, cd.toString())
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .contentLength(data.length)
                .body(data);
    }

    @DeleteMapping("/sources/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        sourceService.delete(id);
        return ApiResponse.okEmpty();
    }
}
