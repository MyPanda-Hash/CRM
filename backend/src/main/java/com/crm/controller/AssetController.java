package com.crm.controller;

import com.crm.ai.AssetService;
import com.crm.ai.AssetToken;
import com.crm.ai.CaptureService;
import com.crm.common.ApiResponse;
import com.crm.common.BizException;
import com.crm.dto.HighlightView;
import com.crm.entity.HighlightAsset;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 演示附件：上传/删除需要登录，回放走短时效签名直链（无需 JWT，支持 Range 分片，
 * 视频才能拖动进度条）。
 */
@RestController
public class AssetController {

    private final AssetService assetService;
    private final CaptureService captureService;

    public AssetController(AssetService assetService, CaptureService captureService) {
        this.assetService = assetService;
        this.captureService = captureService;
    }

    /** 自动截图：把演示地址渲染成 PNG 存为附件（需可匿名访问，登录态页面抓不到）。 */
    @PostMapping("/api/highlights/{id}/capture")
    public ApiResponse<HighlightView.AssetView> capture(@PathVariable Long id,
                                                        @RequestBody(required = false) java.util.Map<String, String> body) {
        String url = body == null ? null : body.get("url");
        String caption = body == null ? null : body.get("caption");
        return ApiResponse.ok(toView(captureService.capture(id, url, caption)));
    }

    @PostMapping("/api/highlights/{id}/assets")
    public ApiResponse<HighlightView.AssetView> upload(@PathVariable Long id,
                                                       @RequestParam("file") MultipartFile file,
                                                       @RequestParam(required = false) String caption) {
        return ApiResponse.ok(toView(assetService.upload(id, file, caption)));
    }

    @GetMapping("/api/highlights/{id}/assets")
    public ApiResponse<List<HighlightView.AssetView>> list(@PathVariable Long id) {
        List<HighlightView.AssetView> out = new ArrayList<>();
        for (HighlightAsset a : assetService.list(id)) {
            out.add(toView(a));
        }
        return ApiResponse.ok(out);
    }

    @DeleteMapping("/api/highlights/{id}/assets/{assetId}")
    public ApiResponse<Void> delete(@PathVariable Long id, @PathVariable Long assetId) {
        HighlightAsset a = assetService.requireById(assetId);
        if (!id.equals(a.getHighlightId())) {
            throw new BizException(HttpStatus.NOT_FOUND, "附件不属于该条目");
        }
        assetService.delete(assetId);
        return ApiResponse.okEmpty();
    }

    /** 直链回放：?e=过期时间戳&t=签名。支持 Range。 */
    @GetMapping("/api/assets/{assetId}")
    public ResponseEntity<Object> serve(@PathVariable Long assetId,
                                        @RequestParam long e,
                                        @RequestParam String t,
                                        @RequestHeader(value = "Range", required = false) String rangeHeader) {
        HighlightAsset a = assetService.requireByToken(assetId, e, t);
        Path p = assetService.resolve(a);
        if (!Files.exists(p)) {
            throw new BizException(HttpStatus.NOT_FOUND, "附件文件缺失");
        }
        long size;
        try {
            size = Files.size(p);
        } catch (IOException ex) {
            throw new BizException(HttpStatus.INTERNAL_SERVER_ERROR, "读取附件失败");
        }
        MediaType type = MediaType.APPLICATION_OCTET_STREAM;
        if (a.getMimeType() != null && !a.getMimeType().isBlank()) {
            try {
                type = MediaType.parseMediaType(a.getMimeType());
            } catch (Exception ignored) {
            }
        }

        long[] r = AssetToken.parseRange(rangeHeader, size);
        if (rangeHeader != null && rangeHeader.startsWith("bytes=") && r == null) {
            return ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE)
                    .header(HttpHeaders.CONTENT_RANGE, "bytes */" + size)
                    .build();
        }
        if (r != null) {
            // 不用 ResourceRegion：它的转换器在 ResponseEntity<Object> 下匹配不上（实测 500）。
            // 手动开流 + 跳过起点 + 限长，播放器拖进度条就能拿到 206。
            long count = r[1] - r[0] + 1;
            InputStream in;
            try {
                in = boundedStream(p, r[0], count);
            } catch (IOException ex) {
                throw new BizException(HttpStatus.INTERNAL_SERVER_ERROR, "读取附件分片失败");
            }
            return ResponseEntity.status(HttpStatus.PARTIAL_CONTENT)
                    .header(HttpHeaders.CONTENT_RANGE, "bytes " + r[0] + "-" + r[1] + "/" + size)
                    .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                    .header(HttpHeaders.CACHE_CONTROL, "private, max-age=600")
                    .contentType(type)
                    .contentLength(count)
                    .body(new InputStreamResource(in));
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                .header(HttpHeaders.CACHE_CONTROL, "private, max-age=600")
                .contentType(type)
                .contentLength(size)
                .body(new FileSystemResource(p));
    }

    private static InputStream boundedStream(Path file, long start, long count) throws IOException {
        InputStream raw = Files.newInputStream(file);
        long skipped = 0L;
        while (skipped < start) {
            long n = raw.skip(start - skipped);
            if (n <= 0) {
                raw.close();
                throw new IOException("无法定位分片起点");
            }
            skipped += n;
        }
        return new BoundedInputStream(raw, count);
    }

    /** 只允许读 count 字节的输入流包装，配合 206 响应。 */
    private static final class BoundedInputStream extends FilterInputStream {
        private long remaining;

        private BoundedInputStream(InputStream in, long limit) {
            super(in);
            this.remaining = limit;
        }

        @Override
        public int read() throws IOException {
            if (remaining <= 0) return -1;
            int b = super.read();
            if (b >= 0) remaining--;
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (remaining <= 0) return -1;
            int n = super.read(b, off, (int) Math.min(len, remaining));
            if (n > 0) remaining -= n;
            return n;
        }

        @Override
        public long skip(long n) throws IOException {
            long s = super.skip(Math.min(n, remaining));
            if (s > 0) remaining -= s;
            return s;
        }

        @Override
        public int available() throws IOException {
            return (int) Math.min(super.available(), remaining);
        }
    }

    private HighlightView.AssetView toView(HighlightAsset a) {
        return new HighlightView.AssetView(a.getId(), a.getKind(), a.getMimeType(), a.getSizeBytes(),
                a.getCaption(), a.getOrigin(), assetService.playbackUrl(a));
    }
}
