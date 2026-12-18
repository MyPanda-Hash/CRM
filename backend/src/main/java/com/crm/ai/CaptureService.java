package com.crm.ai;

import com.crm.common.BizException;
import com.crm.entity.CodeHighlight;
import com.crm.entity.HighlightAsset;
import com.crm.mapper.CodeHighlightMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 自动截图：用本机的 ego lite（Chromium 内核）以 --headless 模式渲染页面并出 PNG。
 *
 * 已实测：ego lite 支持 Chromium 的 --headless=new / --screenshot 参数，
 * 3 秒可出 1440x900 的完整页面截图，不需要额外安装浏览器。
 * 局限：登录态页面、内网系统、桌面端界面抓不到，这些仍走手动上传。
 */
@Service
public class CaptureService {

    private static final Logger log = LoggerFactory.getLogger(CaptureService.class);

    private final AssetService assetService;
    private final CodeHighlightMapper highlightMapper;
    private final String browser;
    private final int timeoutSeconds;

    public CaptureService(AssetService assetService, CodeHighlightMapper highlightMapper,
                          @Value("${crm.capture.browser:/Applications/ego lite.app/Contents/MacOS/ego lite}")
                          String browser,
                          @Value("${crm.capture.timeout-seconds:40}") int timeoutSeconds) {
        this.assetService = assetService;
        this.highlightMapper = highlightMapper;
        this.browser = browser;
        this.timeoutSeconds = timeoutSeconds;
    }

    public HighlightAsset capture(Long highlightId, String url, String caption) {
        CodeHighlight h = highlightMapper.selectById(highlightId);
        if (h == null) throw new BizException(HttpStatus.NOT_FOUND, "条目不存在");
        String target = validateUrl(url);
        // 空串要单独拦：Path.of("") 会落到当前目录，isExecutable 可能返回 true，
        // 于是一路走到 ProcessBuilder 才炸出「Cannot run program ""」（服务器版就是这种情况）。
        if (browser == null || browser.isBlank()) {
            throw new BizException(HttpStatus.SERVICE_UNAVAILABLE,
                    "当前部署未启用自动截图（未配置浏览器），请手动上传截图或录屏");
        }
        if (!Files.isExecutable(Path.of(browser))) {
            throw new BizException(HttpStatus.SERVICE_UNAVAILABLE,
                    "截图内核不可用：" + browser + " 不存在或不可执行");
        }

        Path tmpDir = null;
        try {
            tmpDir = Files.createTempDirectory("crm-capture-");
            Path out = tmpDir.resolve("shot.png");
            Path userData = tmpDir.resolve("ud");

            List<String> cmd = new ArrayList<>();
            cmd.add(browser);
            cmd.add("--headless=new");
            cmd.add("--disable-gpu");
            cmd.add("--no-sandbox");
            cmd.add("--no-first-run");
            cmd.add("--hide-scrollbars");
            cmd.add("--window-size=1440,900");
            // 让前端有时间渲染完：SPA 首屏 + 壁纸/时钟都要等
            cmd.add("--virtual-time-budget=8000");
            cmd.add("--user-data-dir=" + userData.toAbsolutePath());
            cmd.add("--screenshot=" + out.toAbsolutePath());
            cmd.add(target);

            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectErrorStream(true);
            pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
            Process p = pb.start();
            if (!p.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                throw new BizException("截图超时（" + timeoutSeconds + " 秒），页面可能打不开");
            }
            if (!Files.exists(out) || Files.size(out) < 5000) {
                throw new BizException("截图失败：没有生成有效图片，请确认地址能匿名访问");
            }
            return assetService.storeScreenshot(highlightId, out, caption);
        } catch (IOException e) {
            log.warn("截图异常 url={}", target, e);
            throw new BizException(HttpStatus.INTERNAL_SERVER_ERROR, "截图异常：" + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BizException(HttpStatus.INTERNAL_SERVER_ERROR, "截图被中断");
        } finally {
            cleanup(tmpDir);
        }
    }

    /** 只放行 http/https；挡掉云元数据地址，避免把内部凭据截出来。 */
    static String validateUrl(String url) {
        if (url == null || url.isBlank()) throw new BizException("请填写要截图的地址");
        String t = url.trim();
        if (!t.startsWith("http://") && !t.startsWith("https://")) {
            throw new BizException("只支持 http/https 地址");
        }
        try {
            URI uri = URI.create(t);
            String host = uri.getHost();
            if (host == null || host.isBlank()) throw new BizException("地址不合法");
            if ("169.254.169.254".equals(host)) {
                throw new BizException("不允许截取云元数据地址");
            }
            return t;
        } catch (IllegalArgumentException e) {
            throw new BizException("地址不合法");
        }
    }

    private static void cleanup(Path dir) {
        if (dir == null) return;
        try (var walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                }
            });
        } catch (IOException ignored) {
        }
    }
}
