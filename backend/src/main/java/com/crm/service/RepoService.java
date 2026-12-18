package com.crm.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.crm.code.CodeSourceService;
import com.crm.code.CredentialCipher;
import com.crm.code.RepoPullService;
import com.crm.common.BizException;
import com.crm.entity.CodePullLog;
import com.crm.entity.Repo;
import com.crm.mapper.RepoMapper;
import com.crm.security.AuthUser;
import com.crm.security.CurrentUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

@Service
public class RepoService {

    private static final Logger log = LoggerFactory.getLogger(RepoService.class);

    private static final Set<String> AUTH_TYPES = Set.of("NONE", "PAT", "SSH");

    private final RepoMapper mapper;
    private final CredentialCipher cipher;
    private final RepoPullService pullService;
    private final CodeSourceService codeSourceService;

    /** 拉取线程池：2 条并发，避免一次占满 CPU 与带宽。 */
    private final java.util.concurrent.ExecutorService POOL =
            java.util.concurrent.Executors.newFixedThreadPool(2, r -> {
                Thread t = new Thread(r, "repo-pull");
                t.setDaemon(true);
                return t;
            });

    public RepoService(RepoMapper mapper, CredentialCipher cipher,
                       RepoPullService pullService, CodeSourceService codeSourceService) {
        this.mapper = mapper;
        this.cipher = cipher;
        this.pullService = pullService;
        this.codeSourceService = codeSourceService;
    }

    @jakarta.annotation.PreDestroy
    public void shutdown() {
        POOL.shutdownNow();
    }

    public List<Repo> listByClient(Long clientId) {
        CurrentUser.assertCanRead(clientId);
        return mapper.selectList(new QueryWrapper<Repo>()
                .eq("client_id", clientId).orderByDesc("updated_at"));
    }

    public Repo get(Long id) {
        Repo r = mapper.selectById(id);
        if (r == null) throw new BizException(HttpStatus.NOT_FOUND, "代码仓库不存在");
        CurrentUser.assertCanRead(r.getClientId());
        return r;
    }

    public Repo create(Repo req) {
        CurrentUser.assertCanRead(req.getClientId());
        AuthUser user = CurrentUser.get();
        req.setId(null);
        stripServerFields(req);
        req.setCreatedBy(user.id());
        req.setUpdatedBy(user.id());
        req.setCreatedAt(OffsetDateTime.now());
        req.setUpdatedAt(OffsetDateTime.now());
        if (req.getStatus() == null) req.setStatus("ACTIVE");
        if (req.getDefaultBranch() == null) req.setDefaultBranch("main");
        if (req.getAuthType() == null) req.setAuthType("NONE");
        if (req.getPullEnabled() == null) req.setPullEnabled(false);
        if (req.getPullIntervalHours() == null) req.setPullIntervalHours(24);
        mapper.insert(req);
        return req;
    }

    public Repo update(Long id, Repo req) {
        Repo cur = get(id);
        AuthUser user = CurrentUser.get();
        req.setId(id);
        req.setClientId(cur.getClientId());
        req.setCreatedBy(cur.getCreatedBy());
        req.setCreatedAt(cur.getCreatedAt());
        req.setUpdatedBy(user.id());
        req.setUpdatedAt(OffsetDateTime.now());
        // 认证类型与凭据只走专用接口，更新仓库信息时不许覆盖
        stripServerFields(req);
        req.setAuthType(null);
        req.setPullEnabled(null);
        req.setPullIntervalHours(null);
        mapper.updateById(req);
        return get(id);
    }

    /**
     * 这些字段来自服务端（拉取结果/凭据），绝不允许前端通过普通保存写进来。
     * 不清空的话就是一个凭据与状态字段的越权写入口。
     */
    private void stripServerFields(Repo req) {
        req.setCredentialCipher(null);
        req.setCredentialHint(null);
        req.setSshPublicKey(null);
        req.setLastPullAt(null);
        req.setLastPullStatus(null);
        req.setLastPullMessage(null);
        req.setLastCommit(null);
        req.setLastSyncAt(null);
    }

    public void delete(Long id) {
        Repo r = get(id);
        codeSourceService.deleteByRepo(id);
        deleteKeyDir(id);
        mapper.deleteById(id);
    }

    // ===== 拉取配置 =====

    public Repo updatePullConfig(Long id, Boolean enabled, Integer intervalHours) {
        get(id);
        if (intervalHours != null && (intervalHours < 1 || intervalHours > 24 * 30)) {
            throw new BizException("拉取间隔需在 1 小时到 720 小时之间");
        }
        LambdaUpdateWrapper<Repo> uw = new LambdaUpdateWrapper<Repo>()
                .eq(Repo::getId, id)
                .set(Repo::getUpdatedAt, OffsetDateTime.now())
                .set(Repo::getUpdatedBy, CurrentUser.get().id());
        if (enabled != null) uw.set(Repo::getPullEnabled, enabled);
        if (intervalHours != null) uw.set(Repo::getPullIntervalHours, intervalHours);
        mapper.update(null, uw);
        return get(id);
    }

    // ===== 凭据 =====

    public Repo saveCredential(Long id, String authType, String secret) {
        Repo cur = get(id);
        String type = (authType == null || authType.isBlank()) ? "NONE" : authType.trim().toUpperCase();
        if (!AUTH_TYPES.contains(type)) {
            throw new BizException("未知的认证方式：" + authType);
        }

        LambdaUpdateWrapper<Repo> uw = new LambdaUpdateWrapper<Repo>()
                .eq(Repo::getId, id)
                .set(Repo::getAuthType, type)
                .set(Repo::getUpdatedAt, OffsetDateTime.now())
                .set(Repo::getUpdatedBy, CurrentUser.get().id());

        if ("PAT".equals(type)) {
            String token = secret == null ? "" : secret.trim();
            if (!token.isEmpty()) {
                if (token.length() < 8) throw new BizException("访问令牌看起来不完整");
                if (token.length() > 500) throw new BizException("访问令牌过长");
                uw.set(Repo::getCredentialCipher, cipher.encrypt(token))
                  .set(Repo::getCredentialHint, CredentialCipher.hint(token));
            } else if (cur.getCredentialHint() == null) {
                throw new BizException("请填写访问令牌（Fine-grained PAT，Contents 只读）");
            }
        } else if ("SSH".equals(type)) {
            Path keyFile = pullService.sshKeyFile(id);
            String provided = secret == null ? "" : secret.trim();
            if (!provided.isEmpty()) {
                writePrivateKey(keyFile, provided);
                uw.set(Repo::getCredentialCipher, cipher.encrypt(provided))
                  .set(Repo::getCredentialHint, CredentialCipher.hint(provided.replaceAll("\\s+", "")));
            } else if (!Files.exists(keyFile)) {
                throw new BizException("还没有 SSH 密钥，请先点「生成密钥」");
            }
        } else {
            uw.set(Repo::getCredentialCipher, null)
              .set(Repo::getCredentialHint, null)
              .set(Repo::getPullEnabled, false);
        }
        mapper.update(null, uw);
        return get(id);
    }

    public Repo clearCredential(Long id) {
        return saveCredential(id, "NONE", null);
    }

    /**
     * 生成 ed25519 密钥对：私钥 600 落盘 + 加密入库，公钥返回给用户贴到 GitHub Deploy keys。
     * 已有密钥时直接复用，不覆盖（避免用户已经贴过公钥却失效）。
     */
    public Repo generateSshKey(Long id) {
        Repo cur = get(id);
        Path keyFile = pullService.sshKeyFile(id);
        Path pubFile = keyFile.resolveSibling("id_ed25519.pub");

        if (!Files.exists(keyFile) || !Files.exists(pubFile)) {
            try {
                Path dir = keyFile.getParent();
                Files.createDirectories(dir);
                try {
                    Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwx------"));
                } catch (UnsupportedOperationException ignored) { }
                Files.deleteIfExists(keyFile);
                Files.deleteIfExists(pubFile);

                ProcessBuilder pb = new ProcessBuilder(sshKeygenBinary(),
                        "-t", "ed25519", "-N", "", "-C", "crm-repo-" + id,
                        "-f", keyFile.toAbsolutePath().toString());
                pb.redirectErrorStream(true);
                Process p = pb.start();
                String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                if (!p.waitFor(30, TimeUnit.SECONDS) || p.exitValue() != 0) {
                    throw new BizException("生成 SSH 密钥失败：" + out.trim());
                }
                try {
                    Files.setPosixFilePermissions(keyFile, PosixFilePermissions.fromString("rw-------"));
                } catch (UnsupportedOperationException ignored) { }
            } catch (IOException e) {
                throw new BizException("生成 SSH 密钥失败：" + e.getMessage());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new BizException("生成 SSH 密钥被中断");
            }
        }

        String pub;
        try {
            pub = Files.readString(pubFile, StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            throw new BizException("读取公钥失败：" + e.getMessage());
        }

        LambdaUpdateWrapper<Repo> uw = new LambdaUpdateWrapper<Repo>()
                .eq(Repo::getId, id)
                .set(Repo::getSshPublicKey, pub)
                .set(Repo::getAuthType, "SSH")
                .set(Repo::getUpdatedAt, OffsetDateTime.now())
                .set(Repo::getUpdatedBy, CurrentUser.get().id());
        // 私钥也加密入库一份，这样数据库备份能覆盖到
        try {
            String priv = Files.readString(keyFile, StandardCharsets.UTF_8);
            uw.set(Repo::getCredentialCipher, cipher.encrypt(priv))
              .set(Repo::getCredentialHint, CredentialCipher.hint(priv.replaceAll("\\s+", "")));
        } catch (IOException e) {
            log.warn("读取私钥失败，仅保留磁盘副本 repo={}", id, e);
        }
        mapper.update(null, uw);
        return get(id);
    }

    private void writePrivateKey(Path keyFile, String pem) {
        try {
            Files.createDirectories(keyFile.getParent());
            Files.writeString(keyFile, pem.endsWith("\n") ? pem : pem + "\n", StandardCharsets.UTF_8);
            try {
                Files.setPosixFilePermissions(keyFile, PosixFilePermissions.fromString("rw-------"));
                Files.setPosixFilePermissions(keyFile.getParent(),
                        PosixFilePermissions.fromString("rwx------"));
            } catch (UnsupportedOperationException ignored) { }
        } catch (IOException e) {
            throw new BizException("写入私钥失败：" + e.getMessage());
        }
    }

    private void deleteKeyDir(Long id) {
        Path dir = pullService.sshKeyFile(id).getParent();
        if (dir == null || !Files.exists(dir)) return;
        try (Stream<Path> s = Files.walk(dir)) {
            s.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                try { Files.deleteIfExists(p); } catch (IOException ignored) { }
            });
        } catch (IOException ignored) { }
    }

    private static String sshKeygenBinary() {
        Path p = Path.of("/usr/bin/ssh-keygen");
        return Files.exists(p) ? p.toString() : "ssh-keygen";
    }

    // ===== 拉取 =====

    /**
     * 异步拉取：接口立刻返回，拉取在后台线程跑，前端轮询仓库状态。
     *
     * 必须异步的原因：Cloudflare 免费版对源站有 100 秒超时，
     * 大仓库首次 clone 动辄几分钟，同步接口会被边缘直接切断（表现为 502 / 空响应），
     * 而服务端其实还在拉，状态就永远停在 RUNNING。
     */
    public Repo startPull(Long id) {
        Repo repo = get(id);
        if (repo.getRepoUrl() == null || repo.getRepoUrl().isBlank()) {
            throw new BizException("请先填写仓库地址");
        }
        Long actorId = CurrentUser.get().id();
        mapper.update(null, new LambdaUpdateWrapper<Repo>()
                .eq(Repo::getId, id)
                .set(Repo::getLastPullStatus, "RUNNING")
                .set(Repo::getLastPullMessage, "已开始拉取，完成前请勿关闭页面")
                .set(Repo::getLastPullAt, OffsetDateTime.now())
                .set(Repo::getUpdatedAt, OffsetDateTime.now()));
        POOL.submit(() -> {
            try {
                pullService.pull(repo, actorId);
            } catch (RuntimeException e) {
                log.warn("后台拉取异常 repo={}", id, e);
                markFailed(id, e.getMessage());
            }
        });
        return get(id);
    }

    private void markFailed(Long id, String message) {
        try {
            mapper.update(null, new LambdaUpdateWrapper<Repo>()
                    .eq(Repo::getId, id)
                    .set(Repo::getLastPullStatus, "FAIL")
                    .set(Repo::getLastPullMessage, message == null ? "拉取失败" : message)
                    .set(Repo::getLastPullAt, OffsetDateTime.now())
                    .set(Repo::getUpdatedAt, OffsetDateTime.now()));
        } catch (RuntimeException ignored) { }
    }

    public List<CodePullLog> pullLogs(Long id) {
        get(id);
        return pullService.recentLogs(id, 20);
    }
}
