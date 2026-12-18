package com.crm.controller;

import com.crm.ai.AgentDocService;
import com.crm.ai.AgentDocs;
import com.crm.ai.HighlightScanService;
import com.crm.ai.HighlightService;
import com.crm.common.ApiResponse;
import com.crm.dto.HighlightRequest;
import com.crm.dto.HighlightView;
import com.crm.dto.ScanRequest;
import com.crm.entity.CodeScanJob;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 公共代码库 + 代码亮点扫描任务 + Agent 开发资料导出。 */
@RestController
public class HighlightController {

    private final HighlightService service;
    private final HighlightScanService scanService;
    private final AgentDocService agentDocService;

    public HighlightController(HighlightService service, HighlightScanService scanService,
                               AgentDocService agentDocService) {
        this.service = service;
        this.scanService = scanService;
        this.agentDocService = agentDocService;
    }

    // ===== 公共代码库 =====

    @GetMapping("/api/highlights")
    public ApiResponse<List<HighlightView>> list(@RequestParam(required = false) String q,
                                                 @RequestParam(required = false) String language,
                                                 @RequestParam(required = false) String tag,
                                                 @RequestParam(required = false) String pattern,
                                                 @RequestParam(required = false) String area,
                                                 @RequestParam(required = false) Integer limit) {
        return ApiResponse.ok(service.list(q, language, tag, pattern, area, limit));
    }

    /**
     * 批量导出 Agent 开发资料。ids 省略即整库；format=zip（默认）|md|json。
     * 必须排在 /api/highlights/{id} 之前无意义（Spring 字面路径优先），但语义上它是一个固定资源。
     */
    @GetMapping("/api/highlights/agent-kit")
    public ResponseEntity<byte[]> agentKit(@RequestParam(required = false) String ids,
                                           @RequestParam(required = false, defaultValue = "zip") String format) {
        List<AgentDocs.Doc> docs = agentDocService.many(parseIds(ids));
        String stamp = LocalDate.now().toString();
        String fmt = format == null ? "zip" : format.trim().toLowerCase();
        byte[] body;
        String filename;
        MediaType type;
        switch (fmt) {
            case "md" -> {
                body = AgentDocs.indexMarkdown(docs).getBytes(StandardCharsets.UTF_8);
                filename = "crm-agent-kit-" + stamp + ".md";
                type = MediaType.parseMediaType("text/markdown; charset=UTF-8");
            }
            case "json" -> {
                body = AgentDocs.bundleJson(docs).getBytes(StandardCharsets.UTF_8);
                filename = "crm-agent-kit-" + stamp + ".json";
                type = MediaType.APPLICATION_JSON;
            }
            default -> {
                body = AgentDocs.zip(docs);
                filename = "crm-agent-kit-" + stamp + ".zip";
                type = MediaType.parseMediaType("application/zip");
            }
        }
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(type);
        headers.set(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"");
        headers.setContentLength(body.length);
        return new ResponseEntity<>(body, headers, HttpStatus.OK);
    }

    /** 一键落盘到本机技能目录（仅管理员）。 */
    @PostMapping("/api/highlights/agent-kit/install")
    public ApiResponse<Map<String, Object>> installAgentKit(@RequestBody(required = false) Map<String, Object> body) {
        List<Long> ids = new ArrayList<>();
        if (body != null && body.get("ids") instanceof List<?> raw) {
            for (Object o : raw) {
                if (o instanceof Number n) ids.add(n.longValue());
            }
        }
        AgentDocService.Install r = agentDocService.install(ids);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("dir", r.dir());
        out.put("count", r.count());
        out.put("files", r.files());
        return ApiResponse.ok(out);
    }

    /** 单条 Agent 资料：返回 markdown 全文，前端负责预览/复制/下载。 */
    @GetMapping("/api/highlights/{id}/agent-doc")
    public ApiResponse<Map<String, Object>> agentDoc(@PathVariable Long id) {
        AgentDocs.Doc d = agentDocService.one(id);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("slug", d.slug());
        out.put("name", d.name());
        out.put("title", d.title());
        out.put("description", d.description());
        out.put("language", d.language());
        out.put("ext", d.ext());
        out.put("filename", d.slug() + "/SKILL.md");
        out.put("markdown", d.markdown());
        return ApiResponse.ok(out);
    }

    @GetMapping("/api/highlights/{id}")
    public ApiResponse<HighlightView> get(@PathVariable Long id) {
        return ApiResponse.ok(service.get(id));
    }

    @PostMapping("/api/highlights")
    public ApiResponse<HighlightView> create(@RequestBody HighlightRequest req) {
        return ApiResponse.ok(service.create(req));
    }

    @PutMapping("/api/highlights/{id}")
    public ApiResponse<HighlightView> update(@PathVariable Long id, @RequestBody HighlightRequest req) {
        return ApiResponse.ok(service.update(id, req));
    }

    @DeleteMapping("/api/highlights/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        service.delete(id);
        return ApiResponse.okEmpty();
    }

    // ===== 扫描任务 =====

    @PostMapping("/api/code-scans")
    public ApiResponse<CodeScanJob> startScan(@RequestBody ScanRequest req) {
        return ApiResponse.ok(scanService.start(req));
    }

    @GetMapping("/api/code-scans/{id}")
    public ApiResponse<CodeScanJob> scan(@PathVariable Long id) {
        return ApiResponse.ok(scanService.get(id));
    }

    @GetMapping("/api/code-scans")
    public ApiResponse<List<CodeScanJob>> scans(@RequestParam Long clientId) {
        return ApiResponse.ok(scanService.listByClient(clientId));
    }

    private static List<Long> parseIds(String ids) {
        List<Long> out = new ArrayList<>();
        if (ids == null || ids.isBlank()) return out;
        for (String p : ids.split(",")) {
            String v = p.trim();
            if (v.isEmpty()) continue;
            try {
                out.add(Long.parseLong(v));
            } catch (NumberFormatException ignored) {
                // 非法 id 直接跳过，不因为一个坏参数让整个导出失败
            }
        }
        return out;
    }
}
