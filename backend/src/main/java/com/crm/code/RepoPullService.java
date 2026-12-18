package com.crm.code;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.crm.common.BizException;
import com.crm.entity.CodePullLog;
import com.crm.entity.CodeSource;
import com.crm.entity.Repo;
import com.crm.mapper.CodePullLogMapper;
import com.crm.mapper.CodeSourceMapper;
import com.crm.mapper.RepoMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 仓库拉取。用 bare mirror 做增量同步：
 *   首次  git clone --mirror <url> <mirror.git>
 *   之后  git --git-dir=<mirror.git> fetch --prune --tags origin
 * 文件浏览与下载走 git plumbing（ls-tree / show），不检出工作区，省磁盘也不怕大仓库。
 */
@Service
public class RepoPullService {

    private static final Logger log = LoggerFactory.getLogger(RepoPullService.class);

    private static final Duration CLONE_TIMEOUT = Duration.ofMinutes(15);
    private static final Duration FETCH_TIMEOUT = Duration.ofMinutes(10);
    /** 浅克隆在慢线路上更慢（体积集中在一次传输），给足时间 */
    private static final Duration SHALLOW_CLONE_TIMEOUT = Duration.ofMinutes(40);
    private static final Duration SHALLOW_FETCH_TIMEOUT = Duration.ofMinutes(20);
    private static final Duration QUERY_TIMEOUT = Duration.ofSeconds(60);
    private static final int MAX_STAT_FILES = 200_000;

    private final RepoMapper repoMapper;
    private final CodeSourceMapper sourceMapper;
    private final CodePullLogMapper pullLogMapper;
    private final CodeStorage storage;
    private final CredentialCipher cipher;
    private final GitRunner git;
    /** 可选：GitHub 直连不稳定时给 git 子进程挂代理，例如 http://127.0.0.1:7890 */
    private final String gitProxy;

    public RepoPullService(RepoMapper repoMapper, CodeSourceMapper sourceMapper,
                           CodePullLogMapper pullLogMapper, CodeStorage storage,
                           CredentialCipher cipher, GitRunner git,
                           @org.springframework.beans.factory.annotation.Value("${crm.code.git-proxy:}")
                           String gitProxy) {
        this.repoMapper = repoMapper;
        this.sourceMapper = sourceMapper;
        this.pullLogMapper = pullLogMapper;
        this.storage = storage;
        this.cipher = cipher;
        this.git = git;
        this.gitProxy = gitProxy;
    }

    public record PullOutcome(boolean success, String message, String commit,
                              int newCommits, Integer fileCount, Long totalBytes, Long sourceId) {
    }

    /** 手动拉取：调用方已完成鉴权。actorId 记录到 code_source。 */
    public PullOutcome pull(Repo repo, Long actorId) {
        return doPull(repo, actorId);
    }

    /** 定时拉取入口：无登录上下文，actorId 为 null。 */
    public PullOutcome pullScheduled(Repo repo) {
        return doPull(repo, null);
    }

    /** 同一仓库同时只允许一个拉取在跑（手动按钮与定时任务可能撞车）。 */
    private static final java.util.Set<Long> RUNNING = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** 供僵尸状态清理使用：真正在跑的不能被判死（时间戳判断会误杀长克隆）。 */
    public static boolean isPulling(Long repoId) {
        return repoId != null && RUNNING.contains(repoId);
    }

    private PullOutcome doPull(Repo repo, Long actorId) {
        if (!RUNNING.add(repo.getId())) {
            return new PullOutcome(false, "该仓库正在拉取中，请稍后再试", null, 0, null, null, null);
        }
        try {
            return doPullUnlocked(repo, actorId);
        } finally {
            RUNNING.remove(repo.getId());
        }
    }

    private PullOutcome doPullUnlocked(Repo repo, Long actorId) {
        if (repo.getRepoUrl() == null || repo.getRepoUrl().isBlank()) {
            throw new BizException("仓库未填写地址，无法拉取");
        }
        String token = null;
        String url = repo.getRepoUrl().trim();

        OffsetDateTime startedAt = OffsetDateTime.now();
        Path mirror = storage.mirrorDir(repo.getClientId(), repo.getId());
        String commitBefore = null;
        String commitAfter = null;
        int newCommits = 0;
        int fileCount = 0;
        long totalBytes = 0L;

        try {
            // 认证与代理共用 GIT_CONFIG_* 通道：既不进 argv，也不写任何配置文件
            List<String[]> gitCfg = new ArrayList<>();
            GitRunner.addProxyEntries(gitCfg, gitProxy);

            Map<String, String> env;
            if ("PAT".equalsIgnoreCase(repo.getAuthType())) {
                token = cipher.decrypt(repo.getCredentialCipher());
                if (token == null || token.isBlank()) {
                    throw new BizException("尚未配置访问令牌（PAT）");
                }
                gitCfg.add(GitRunner.authEntry(token.trim()));
                env = GitRunner.gitConfig(gitCfg);
            } else if ("SSH".equalsIgnoreCase(repo.getAuthType())) {
                Path key = sshKeyFile(repo.getId());
                if (!Files.exists(key)) {
                    throw new BizException("尚未生成 SSH 密钥，请先点「生成密钥」");
                }
                env = new java.util.LinkedHashMap<>(GitRunner.gitConfig(gitCfg));
                env.putAll(GitRunner.sshEnv(key, knownHostsFile()));
            } else {
                env = GitRunner.gitConfig(gitCfg);
            }

            boolean shallow = Boolean.TRUE.equals(repo.getShallowClone());
            // 浅克隆必须先确定分支：用 ls-remote 问远端 HEAD 指向谁，比猜 main/master 可靠
            String branch = branchOf(repo);
            if (shallow && !Files.exists(mirror.resolve("HEAD"))) {
                String detected = detectDefaultBranch(url, env);
                if (detected != null) branch = detected;
            }

            boolean fresh = !Files.exists(mirror.resolve("HEAD"));
            GitRunner.Result r;
            if (fresh) {
                // 上次拉取中途失败会留下不完整的目录；git clone 遇到非空目录会直接拒绝，
                // 之后每次重试都失败，所以这里先清干净。
                if (Files.exists(mirror)) {
                    try {
                        CodeUploadService.deleteRecursively(mirror);
                    } catch (IOException e) {
                        log.warn("清理残留镜像失败 repo={}", repo.getId(), e);
                    }
                }
                Files.createDirectories(mirror.getParent());
                r = git.run(mirror.getParent(),
                        cloneArgs(url, mirror, branch, shallow), env,
                        shallow ? SHALLOW_CLONE_TIMEOUT : CLONE_TIMEOUT);
            } else {
                commitBefore = revParse(mirror, "refs/heads/" + branch);
                r = git.run(null, fetchArgs(mirror, branch, shallow), env,
                        shallow ? SHALLOW_FETCH_TIMEOUT : FETCH_TIMEOUT);
            }
            if (!r.ok()) {
                String msg = friendlyGitError(GitRunner.scrub(firstMeaningfulLine(r), token));
                return fail(repo, startedAt, commitBefore, "拉取失败：" + msg, token);
            }

            branch = resolveBranch(mirror, repo, branch);
            commitAfter = revParse(mirror, "refs/heads/" + branch);
            if (commitAfter == null) {
                commitAfter = revParse(mirror, "HEAD");
            }
            if (commitAfter == null) {
                return fail(repo, startedAt, commitBefore, "拉取后仍无法解析提交，仓库可能是空的", token);
            }

            if (commitBefore != null && !commitBefore.equals(commitAfter)) {
                // 浅克隆没有历史可数，只能知道「有更新」
                newCommits = shallow ? 1 : countCommits(mirror, commitBefore, commitAfter);
            }

            long[] stats = statTree(mirror, commitAfter);
            fileCount = (int) stats[0];
            totalBytes = stats[1];

            CodeSource source = upsertSource(repo, actorId, branch, commitAfter, fileCount, totalBytes);

            repo.setLastPullAt(OffsetDateTime.now());
            repo.setLastPullStatus("OK");
            repo.setLastPullMessage(fresh ? "首次拉取完成" : ("同步完成，新增 " + newCommits + " 个提交"));
            repo.setLastCommit(commitAfter);
            repo.setLastSyncAt(OffsetDateTime.now());
            repo.setUpdatedAt(OffsetDateTime.now());
            repoMapper.updateById(repo);

            writeLog(repo, startedAt, true, commitBefore, commitAfter, newCommits,
                    "OK " + fileCount + " files");

            return new PullOutcome(true, repo.getLastPullMessage(), commitAfter, newCommits,
                    fileCount, totalBytes, source.getId());
        } catch (BizException e) {
            return fail(repo, startedAt, commitBefore, e.getMessage(), token);
        } catch (IOException e) {
            return fail(repo, startedAt, commitBefore, "本地存储异常：" + e.getMessage(), token);
        } catch (RuntimeException e) {
            log.warn("拉取异常 repo={}", repo.getId(), e);
            return fail(repo, startedAt, commitBefore, "拉取异常：" + e.getMessage(), token);
        }
    }

    private PullOutcome fail(Repo repo, OffsetDateTime startedAt, String commitBefore,
                             String message, String token) {
        String msg = GitRunner.scrub(message, token);
        repo.setLastPullAt(OffsetDateTime.now());
        repo.setLastPullStatus("FAIL");
        repo.setLastPullMessage(msg);
        repo.setUpdatedAt(OffsetDateTime.now());
        try {
            repoMapper.updateById(repo);
        } catch (RuntimeException ignored) { }
        writeLog(repo, startedAt, false, commitBefore, null, 0, msg);
        return new PullOutcome(false, msg, null, 0, null, null, null);
    }

    private void writeLog(Repo repo, OffsetDateTime startedAt, boolean success,
                          String before, String after, int newCommits, String message) {
        try {
            CodePullLog pl = new CodePullLog();
            pl.setRepoId(repo.getId());
            pl.setClientId(repo.getClientId());
            pl.setStartedAt(startedAt);
            pl.setFinishedAt(OffsetDateTime.now());
            pl.setSuccess(success);
            pl.setCommitBefore(before);
            pl.setCommitAfter(after);
            pl.setNewCommits(newCommits);
            pl.setMessage(message);
            pullLogMapper.insert(pl);
        } catch (RuntimeException e) {
            log.warn("写拉取日志失败 repo={}", repo.getId(), e);
        }
    }

    private CodeSource upsertSource(Repo repo, Long actorId, String branch, String commit,
                                    int fileCount, long totalBytes) {
        CodeSource cur = sourceMapper.selectOne(new QueryWrapper<CodeSource>()
                .eq("repo_id", repo.getId())
                .eq("kind", CodeSource.KIND_PULLED));
        Path mirror = storage.mirrorDir(repo.getClientId(), repo.getId());
        String rel = storage.relativize(mirror);
        if (cur == null) {
            CodeSource s = new CodeSource();
            s.setClientId(repo.getClientId());
            s.setRepoId(repo.getId());
            s.setKind(CodeSource.KIND_PULLED);
            s.setName(repo.getName());
            s.setStoragePath(rel);
            s.setBranch(branch);
            s.setCommitSha(commit);
            s.setFileCount(fileCount);
            s.setTotalBytes(totalBytes);
            s.setStatus("READY");
            s.setCreatedBy(actorId);
            s.setCreatedAt(OffsetDateTime.now());
            s.setUpdatedAt(OffsetDateTime.now());
            sourceMapper.insert(s);
            return s;
        }
        cur.setName(repo.getName());
        cur.setStoragePath(rel);
        cur.setBranch(branch);
        cur.setCommitSha(commit);
        cur.setFileCount(fileCount);
        cur.setTotalBytes(totalBytes);
        cur.setStatus("READY");
        cur.setMessage(null);
        cur.setUpdatedAt(OffsetDateTime.now());
        sourceMapper.updateById(cur);
        return cur;
    }

    // ===== git 查询辅助 =====

    private String branchOf(Repo repo) {
        String b = repo.getDefaultBranch();
        return (b == null || b.isBlank()) ? "main" : b.trim();
    }

    /** 仓库可能用 main 也可能用 master，逐个探测；preferred 是已知的正确分支。 */
    private String resolveBranch(Path mirror, Repo repo, String preferred) {
        List<String> candidates = new ArrayList<>();
        if (preferred != null && !preferred.isBlank()) candidates.add(preferred);
        candidates.add(branchOf(repo));
        candidates.add("main");
        candidates.add("master");
        for (String c : candidates) {
            if (revParse(mirror, "refs/heads/" + c) != null) return c;
        }
        return branchOf(repo);
    }

    // ===== 参数构造（纯函数，便于单测）=====

    /** 完整模式用 --mirror；浅克隆用 --bare + --single-branch + --depth=1，只要默认分支最新树。 */
    static List<String> cloneArgs(String url, Path dir, String branch, boolean shallow) {
        if (shallow) {
            return List.of("clone", "--bare", "--depth=1", "--single-branch",
                    "--branch", branch, url, dir.toAbsolutePath().toString());
        }
        return List.of("clone", "--mirror", url, dir.toAbsolutePath().toString());
    }

    static List<String> fetchArgs(Path mirror, String branch, boolean shallow) {
        String gitDir = "--git-dir=" + mirror.toAbsolutePath();
        if (shallow) {
            return List.of(gitDir, "fetch", "--depth=1", "--prune", "origin",
                    "+refs/heads/" + branch + ":refs/heads/" + branch);
        }
        return List.of(gitDir, "fetch", "--prune", "--tags", "origin");
    }

    /** 解析 `git ls-remote --symref <url> HEAD` 的默认分支，形如 "ref: refs/heads/main	HEAD"。 */
    static String parseSymrefBranch(String out) {
        if (out == null || out.isBlank()) return null;
        for (String line : out.split("\n")) {
            String t = line.trim();
            if (!t.startsWith("ref:")) continue;
            String rest = t.substring(4).trim();
            if (!rest.startsWith("refs/heads/")) continue;
            String name = rest.substring("refs/heads/".length());
            int sp = name.indexOf('\t');
            if (sp < 0) sp = name.indexOf(' ');
            if (sp >= 0) name = name.substring(0, sp);
            return name.isBlank() ? null : name;
        }
        return null;
    }

    private String detectDefaultBranch(String url, Map<String, String> env) {
        GitRunner.Result r = git.run(null, List.of("ls-remote", "--symref", url, "HEAD"), env, QUERY_TIMEOUT);
        if (!r.ok()) return null;
        return parseSymrefBranch(r.stdout());
    }

    private String revParse(Path mirror, String ref) {
        GitRunner.Result r = git.run(null,
                List.of("--git-dir=" + mirror.toAbsolutePath(), "rev-parse", "--verify", "--quiet", ref),
                Map.of(), QUERY_TIMEOUT);
        if (!r.ok()) return null;
        String s = r.stdout().trim();
        return s.isEmpty() ? null : s;
    }

    private int countCommits(Path mirror, String before, String after) {
        GitRunner.Result r = git.run(null,
                List.of("--git-dir=" + mirror.toAbsolutePath(), "rev-list", "--count",
                        before + ".." + after),
                Map.of(), QUERY_TIMEOUT);
        if (!r.ok()) return 0;
        try {
            return Integer.parseInt(r.stdout().trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private long[] statTree(Path mirror, String commit) {
        GitRunner.Result r = git.run(null,
                List.of("--git-dir=" + mirror.toAbsolutePath(), "ls-tree", "-r", "-l", commit),
                Map.of(), QUERY_TIMEOUT);
        if (!r.ok()) return new long[]{0L, 0L};
        return parseLsTree(r.stdout());
    }

    /**
     * 解析 `git ls-tree -r -l` 输出，返回 [文件数, 总字节]。
     * 每行形如：`100644 blob <sha>      47<TAB>README.md`
     *
     * 坑：元信息与路径之间是 TAB，元信息内部是空格。Java 15+ 里 "\s" 是合法转义（等于空格），
     * 写成 split("\s+") 会退化成按空格切，遇到 TAB 就把路径粘进 size 字段导致字节数永远是 0。
     * 所以这里先按 TAB 切开，再对元信息用 split("\\s+")。
     */
    static long[] parseLsTree(String out) {
        if (out == null || out.isEmpty()) return new long[]{0L, 0L};
        long count = 0L;
        long bytes = 0L;
        for (String line : out.split("\n")) {
            if (line.isBlank()) continue;
            count++;
            if (count > MAX_STAT_FILES) break;
            int tab = line.indexOf('\t');
            String meta = tab >= 0 ? line.substring(0, tab) : line;
            String[] parts = meta.trim().split("\\s+");
            if (parts.length >= 4) {
                try {
                    bytes += Long.parseLong(parts[3]);
                } catch (NumberFormatException ignored) { }
            }
        }
        return new long[]{count, bytes};
    }

    /**
     * 把 git 的原始报错翻译成用户能照着做的提示。
     * 纯函数，便于单测。
     */
    static String friendlyGitError(String raw) {
        if (raw == null || raw.isBlank()) return "拉取失败（git 未返回原因）";
        String t = raw.toLowerCase();
        if (t.contains("could not read username") || t.contains("authentication failed")
                || t.contains("invalid username or password") || t.contains("terminal prompts disabled")
                || t.contains("401")) {
            return "认证失败：私密仓库需要先配置凭据（访问令牌需有该仓库的 Contents 只读权限，或用 SSH 密钥）";
        }
        if (t.contains("repository not found") || t.contains("not found")) {
            return "仓库不存在，或凭据无权访问该仓库";
        }
        if (t.contains("could not resolve host") || t.contains("failed to connect")
                || t.contains("connection timed out") || t.contains("unable to access")
                || t.contains("operation timed out")) {
            return "连不上 Git 服务器（网络不通或被墙）。可在 crm-local.env 设置 CRM_CODE_GIT_PROXY 走代理";
        }
        if (t.contains("early eof") || t.contains("unexpected disconnect")
                || t.contains("rpc failed") || t.contains("remote end hung up")) {
            return "传输被中断（网络不稳）。可重试，或设置 CRM_CODE_GIT_PROXY 走代理";
        }
        if (t.contains("already exists")) {
            return "本地镜像目录已存在且非空，请删除该仓库重新添加";
        }
        return raw.length() > 200 ? raw.substring(0, 200) + "…" : raw;
    }

    private static String firstMeaningfulLine(GitRunner.Result r) {
        String text = (r.stderr() == null || r.stderr().isBlank()) ? r.stdout() : r.stderr();
        if (text == null || text.isBlank()) {
            return r.timedOut() ? "超时" : ("git 退出码 " + r.exitCode());
        }
        for (String line : text.split("\n")) {
            String t = line.trim();
            if (t.isEmpty()) continue;
            if (t.startsWith("Cloning into") || t.startsWith("Fetching")) continue;
            return t;
        }
        return text.trim();
    }

    // ===== SSH 密钥落位 =====

    public Path sshKeyFile(Long repoId) {
        return storage.resolveInside(storage.root().resolve("keys").resolve("repo-" + repoId), "id_ed25519");
    }

    public Path knownHostsFile() {
        Path keys = storage.root().resolve("keys");
        try {
            Files.createDirectories(keys);
        } catch (IOException e) {
            throw new BizException(HttpStatus.INTERNAL_SERVER_ERROR, "无法创建密钥目录");
        }
        return keys.resolve("known_hosts");
    }

    public List<CodePullLog> recentLogs(Long repoId, int limit) {
        return pullLogMapper.selectList(new QueryWrapper<CodePullLog>()
                .eq("repo_id", repoId)
                .orderByDesc("started_at")
                .last("limit " + Math.max(1, Math.min(limit, 50))));
    }
}
