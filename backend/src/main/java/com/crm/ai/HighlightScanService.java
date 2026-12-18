package com.crm.ai;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.crm.code.CodeBrowseService;
import com.crm.code.CodeSourceService;
import com.crm.code.CodeStorage;
import com.crm.common.BizException;
import com.crm.dto.ScanRequest;
import com.crm.entity.CodeScanJob;
import com.crm.entity.CodeSource;
import com.crm.mapper.CodeScanJobMapper;
import com.crm.security.CurrentUser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 圈定范围的代码亮点扫描。
 *
 * 成本边界写死在这里，不靠调用方自觉：
 *   单次最多 {@link #MAX_FILES} 个文件、每文件最多 {@link #MAX_CHARS_PER_FILE} 字、
 *   总量 {@link #MAX_TOTAL_CHARS} 字 —— 大约 3~4 万 token，qwen-plus 一次能从容处理。
 *
 * 任务在后台线程跑，接口立刻返回 job，前端轮询 GET /api/code-scans/{id}。
 */
@Service
public class HighlightScanService {

    private static final Logger log = LoggerFactory.getLogger(HighlightScanService.class);

    public static final int MAX_FILES = 12;
    static final int MAX_CHARS_PER_FILE = 24_000;
    static final int MAX_TOTAL_CHARS = 120_000;
    private static final int MAX_DEPTH = 8;

    private static final Set<String> CODE_EXT = Set.of(
            "java", "kt", "js", "mjs", "ts", "tsx", "jsx", "vue", "py", "go", "rs",
            "sql", "xml", "yml", "yaml", "properties", "css", "scss", "less",
            "html", "c", "cpp", "h", "cs", "php", "rb", "sh", "md");

    private static final String SYSTEM = """
            你是资深架构师，正在评审交付给客户的业务系统源码。
            你的第一职责是说清这段代码在系统里是干什么的，第二职责才是判断它值不值得进团队的公共代码库。
            只输出 JSON 对象，不要解释、不要 markdown 代码块。
            """;

    private final CodeScanJobMapper jobMapper;
    private final CodeSourceService sourceService;
    private final CodeBrowseService browseService;
    private final AiClient ai;
    private final ObjectMapper json = new ObjectMapper();

    private final ExecutorService pool = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "crm-code-scan");
        t.setDaemon(true);
        return t;
    });

    public HighlightScanService(CodeScanJobMapper jobMapper, CodeSourceService sourceService,
                                CodeBrowseService browseService, AiClient ai) {
        this.jobMapper = jobMapper;
        this.sourceService = sourceService;
        this.browseService = browseService;
        this.ai = ai;
    }

    public CodeScanJob start(ScanRequest req) {
        if (req == null || req.codeSourceId() == null) {
            throw new BizException("缺少代码来源 codeSourceId");
        }
        if (!ai.enabled()) {
            throw new BizException(HttpStatus.SERVICE_UNAVAILABLE, "AI 未配置：缺少 crm.ai.base-url 或 crm.ai.api-key");
        }
        CodeSource src = sourceService.get(req.codeSourceId());
        if (req.paths() == null || req.paths().isEmpty()) {
            throw new BizException("请先圈定扫描范围（勾选目录或文件）");
        }
        List<String> files = expand(src, req.paths());
        if (files.isEmpty()) {
            throw new BizException("圈定范围内没有可分析的文本代码");
        }

        CodeScanJob job = new CodeScanJob();
        job.setClientId(src.getClientId());
        job.setCodeSourceId(src.getId());
        job.setScopeJson(writeJson(files));
        job.setStatus("QUEUED");
        job.setFileCount(files.size());
        job.setModel(ai.getModel());
        job.setMessage("已入队，共 " + files.size() + " 个文件");
        job.setCreatedBy(CurrentUser.get().id());
        job.setCreatedAt(OffsetDateTime.now());
        job.setUpdatedAt(OffsetDateTime.now());
        jobMapper.insert(job);

        pool.submit(() -> run(job, src, files));
        return job;
    }

    public CodeScanJob get(Long id) {
        CodeScanJob job = jobMapper.selectById(id);
        if (job == null) throw new BizException(HttpStatus.NOT_FOUND, "扫描任务不存在");
        CurrentUser.assertCanRead(job.getClientId());
        return job;
    }

    public List<CodeScanJob> listByClient(Long clientId) {
        CurrentUser.assertCanRead(clientId);
        return jobMapper.selectList(new QueryWrapper<CodeScanJob>()
                .eq("client_id", clientId).orderByDesc("id").last("limit 20"));
    }

    // ===== 范围展开 =====

    private List<String> expand(CodeSource src, List<String> paths) {
        Set<String> files = new LinkedHashSet<>();
        for (String raw : paths) {
            if (raw == null || raw.isBlank()) continue;
            String path = raw.trim();
            if (isCodeFile(path)) {
                files.add(path);
            } else {
                collect(src, path, files, 0);
            }
            if (files.size() > MAX_FILES) {
                throw new BizException("圈定范围超过 " + MAX_FILES
                        + " 个文件，请缩小范围（例如只勾一个子目录）");
            }
        }
        return new ArrayList<>(files);
    }

    private void collect(CodeSource src, String path, Set<String> out, int depth) {
        if (depth > MAX_DEPTH) throw new BizException("目录层级过深，请直接勾选子目录");
        List<CodeBrowseService.Node> nodes;
        try {
            nodes = browseService.list(src, path);
        } catch (RuntimeException e) {
            throw new BizException("无法读取目录 " + path + "：" + e.getMessage());
        }
        for (CodeBrowseService.Node n : nodes) {
            if (out.size() > MAX_FILES) return;
            if (n.dir()) {
                collect(src, n.path(), out, depth + 1);
            } else if (isCodeFile(n.name()) && !CodeStorage.isLikelyBinary(n.name())) {
                out.add(n.path());
            }
        }
    }

    private static boolean isCodeFile(String name) {
        if (name == null) return false;
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) return false;
        return CODE_EXT.contains(name.substring(dot + 1).toLowerCase());
    }

    // ===== 后台执行 =====

    private void run(CodeScanJob job, CodeSource src, List<String> files) {
        job.setStatus("RUNNING");
        job.setMessage("正在读取代码…");
        job.setUpdatedAt(OffsetDateTime.now());
        jobMapper.updateById(job);

        try {
            StringBuilder corpus = new StringBuilder();
            int used = 0;
            for (String f : files) {
                if (corpus.length() >= MAX_TOTAL_CHARS) break;
                try {
                    CodeBrowseService.FileView v = browseService.read(src, f);
                    if (v.binary() || v.content() == null || v.content().isBlank()) continue;
                    String c = v.content();
                    if (c.length() > MAX_CHARS_PER_FILE) {
                        c = c.substring(0, MAX_CHARS_PER_FILE) + "\n…（已截断）";
                    }
                    int remain = MAX_TOTAL_CHARS - corpus.length();
                    if (c.length() > remain) c = c.substring(0, remain);
                    corpus.append("===== FILE: ").append(f).append(" =====\n").append(c).append("\n\n");
                    used++;
                } catch (RuntimeException e) {
                    log.warn("扫描读取失败 {}: {}", f, e.getMessage());
                }
            }
            if (used == 0) throw new BizException("圈定范围内没有可读的文本代码");

            String context = contextOf(src, files);
            String raw = ai.complete(SYSTEM, prompt(context, corpus.toString(), used), 4500);
            JsonNode node = AiJson.parse(raw);
            if (node == null) {
                throw new BizException("AI 返回无法解析，请重试或缩小范围");
            }
            ScanResultParser.Result parsed = ScanResultParser.parse(node);

            ArrayNode out = json.createArrayNode();
            int recommended = 0;
            for (ScanResultParser.Candidate c : parsed.candidates()) {
                ObjectNode o = out.addObject();
                o.put("title", c.title());
                o.put("path", c.path());
                o.put("startLine", c.startLine());
                o.put("language", c.language());
                o.put("role", c.role());
                o.put("impact", c.impact());
                o.put("pattern", c.pattern());
                o.put("reason", c.reason());
                o.put("verdict", c.verdict());
                o.put("verdictReason", c.verdictReason());
                o.put("snippet", c.snippet());
                ArrayNode tags = o.putArray("tags");
                for (String tag : c.tags()) tags.add(tag);
                if ("RECOMMEND".equals(c.verdict())) recommended++;
            }

            String summary = parsed.summary().isBlank()
                    ? "读了 " + used + " 个文件，没有发现达到入库标准的设计。可以扩大范围，或换核心模块再试。"
                    : parsed.summary();
            ObjectNode result = json.createObjectNode();
            result.put("summary", cut(summary, 2000));
            result.set("candidates", out);

            job.setStatus("READY");
            job.setFileCount(used);
            job.setResultJson(json.writeValueAsString(result));
            job.setMessage(out.size() == 0
                    ? "分析完成：读了 " + used + " 个文件，未发现值得入库的设计（见总结）"
                    : "分析完成：读了 " + used + " 个文件，产出 " + out.size()
                      + " 条候选，其中建议入库 " + recommended + " 条");
        } catch (Exception e) {
            log.warn("扫描任务失败 job={}", job.getId(), e);
            job.setStatus("FAILED");
            job.setMessage(cut(e.getMessage() == null ? "扫描失败" : e.getMessage(), 1000));
        }
        job.setUpdatedAt(OffsetDateTime.now());
        jobMapper.updateById(job);
    }

    private static String prompt(String context, String corpus, int fileCount) {
        return """
                你在评审一个交付给客户的业务系统的源码。目标：为团队公共代码库挑「值得沉淀的设计」，并且先讲清这段代码在系统里是干什么的。

                请按三步：
                1. 先结合文件路径、包名/imports、同目录文件，判断这批代码在整个系统里承担什么职责、属于哪个模块、被谁调用、处理什么数据；
                2. 再判断其中哪些片段有值得学的设计取舍（并发控制、幂等、性能、扩展性、防御式校验、安全、可读性技巧等）；
                3. 每条给明确结论：RECOMMEND（建议入库）/ MAYBE（可参考）/ SKIP（不建议入库），并说明理由。

                严格输出 JSON 对象，不要解释、不要 markdown：
                {
                  "summary": "这批代码在系统里是什么角色 + 本次是否值得入库（≤120字）",
                  "candidates": [
                    {"title":"≤30字","path":"文件路径","startLine":123,"language":"java",
                     "role":"这段代码在系统里负责什么（模块/调用方/数据流，≤80字）",
                     "impact":"改动会影响哪些功能或模块（≤80字）",
                     "pattern":"设计手法","reason":"值得学的点（≤120字）",
                     "verdict":"RECOMMEND|MAYBE|SKIP","verdictReason":"为什么建议/不建议入库（≤80字）",
                     "tags":["标签"],"snippet":"原文片段，≤40行，保留缩进"}
                  ]
                }
                规则：
                1. 没有达到入库标准时 candidates 设为 []，但 summary 必须说明读了什么、为什么没有。
                2. 最多 4 条候选，宁缺毋滥；SKIP 的 snippet 可以留空。
                3. snippet 必须是给定文件里的原文；path 必须取自下面的 FILE 路径；startLine 估不准给 0。
                4. role 要具体到这个文件在这个系统里做什么，不要写「这是一个 Java 类」这类废话。

                【代码来源与目录上下文】
                %s
                【文件内容】（共 %d 个文件）
                %s
                """.formatted(context, fileCount, corpus);
    }

    /** 给模型一点系统上下文：来源规模 + 每个文件所在目录的同层文件，帮助它判断模块职责。 */
    private String contextOf(CodeSource src, List<String> files) {
        StringBuilder sb = new StringBuilder();
        sb.append("- 来源：").append(src.getName())
          .append("（").append(CodeSource.KIND_PULLED.equals(src.getKind()) ? "仓库拉取" : "本地上传")
          .append("，共 ").append(src.getFileCount() == null ? "?" : src.getFileCount()).append(" 个文件）\n");
        sb.append("- 本次圈定：").append(files.size()).append(" 个文件\n");

        Set<String> dirs = new LinkedHashSet<>();
        for (String f : files) {
            int i = f.lastIndexOf('/');
            dirs.add(i > 0 ? f.substring(0, i) : "");
        }
        int shown = 0;
        for (String dir : dirs) {
            if (shown >= 6) break;
            try {
                List<CodeBrowseService.Node> nodes = browseService.list(src, dir);
                List<String> names = new ArrayList<>();
                for (CodeBrowseService.Node n : nodes) {
                    names.add(n.name() + (n.dir() ? "/" : ""));
                    if (names.size() >= 20) break;
                }
                sb.append("- 目录 ").append(dir.isEmpty() ? "/" : dir).append("：")
                  .append(String.join("、", names)).append("\n");
                shown++;
            } catch (RuntimeException e) {
                log.debug("列目录失败 {}: {}", dir, e.getMessage());
            }
        }
        return sb.toString();
    }

    private String writeJson(List<String> files) {
        try {
            return json.writeValueAsString(files);
        } catch (Exception e) {
            return "[]";
        }
    }

    private static String cut(String s, int max) {
        if (s == null) return null;
        String t = s.strip();
        return t.length() <= max ? t : t.substring(0, max);
    }
}
