package com.crm.code;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * git 子进程执行器。
 *
 * 安全要点：**凭据只进子进程环境，绝不进命令行参数**。
 *   - HTTPS/PAT：用 GIT_CONFIG_COUNT/GIT_CONFIG_KEY_0/GIT_CONFIG_VALUE_0 注入
 *     http.extraHeader，等价于命令行 -c，但不会出现在 ps 的参数表里。
 *   - SSH：GIT_SSH_COMMAND 指定私钥文件（只有路径，不含秘密内容）。
 *   - 统一 GIT_TERMINAL_PROMPT=0：缺凭据时立即失败，不会卡在交互式密码提示。
 */
@Component
public class GitRunner {

    private static final Logger log = LoggerFactory.getLogger(GitRunner.class);

    public record Result(int exitCode, String stdout, String stderr, boolean timedOut) {
        public boolean ok() { return exitCode == 0 && !timedOut; }
        public String combined() { return (stdout + "\n" + stderr).trim(); }
    }

    public record BinaryResult(int exitCode, byte[] data, String stderr, boolean timedOut) {
        public boolean ok() { return exitCode == 0 && !timedOut; }
    }

    /** 统一前缀：关掉一切交互式提示与全局凭据助手。 */
    private static List<String> withGitPrefix(List<String> args) {
        List<String> cmd = new ArrayList<>();
        cmd.add("git");
        cmd.add("-c");
        cmd.add("credential.helper=");
        cmd.add("-c");
        cmd.add("core.askPass=");
        cmd.add("-c");
        cmd.add("safe.directory=*");
        cmd.addAll(args);
        return cmd;
    }

    public Result run(Path workDir, List<String> args, Map<String, String> extraEnv, Duration timeout) {
        List<String> cmd = withGitPrefix(args);

        ProcessBuilder pb = new ProcessBuilder(cmd);
        if (workDir != null) {
            pb.directory(workDir.toFile());
        }
        Map<String, String> env = pb.environment();
        env.put("GIT_TERMINAL_PROMPT", "0");
        env.put("GIT_ASKPASS", "");
        env.put("SSH_ASKPASS", "");
        env.put("LC_ALL", "C");
        if (extraEnv != null) {
            env.putAll(extraEnv);
        }

        Process p = null;
        try {
            p = pb.start();
            p.getOutputStream().close();
            // 必须先把两侧读空，否则管道写满会死锁
            final Process proc = p;
            StringBuilder out = new StringBuilder();
            StringBuilder err = new StringBuilder();
            Thread tOut = new Thread(() -> drain(proc.getInputStream(), out));
            Thread tErr = new Thread(() -> drain(proc.getErrorStream(), err));
            tOut.start();
            tErr.start();

            boolean finished = p.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS);
            if (!finished) {
                p.destroyForcibly();
                p.waitFor(10, TimeUnit.SECONDS);
                tOut.join(3000);
                tErr.join(3000);
                return new Result(-1, out.toString(), "git 超时（" + timeout.toSeconds() + "s）", true);
            }
            tOut.join(5000);
            tErr.join(5000);
            return new Result(p.exitValue(), out.toString(), err.toString(), false);
        } catch (IOException e) {
            return new Result(-1, "", "无法启动 git：" + e.getMessage(), false);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            if (p != null) p.destroyForcibly();
            return new Result(-1, "", "git 被中断", false);
        }
    }

    /**
     * 二进制安全执行：文件内容下载用（git show 的输出可能是二进制，不能走 String）。
     * data 上限 64MB，超出视为不可下载。
     */
    public BinaryResult runBinary(List<String> args, Map<String, String> extraEnv, Duration timeout) {
        ProcessBuilder pb = new ProcessBuilder(withGitPrefix(args));
        Map<String, String> env = pb.environment();
        env.put("GIT_TERMINAL_PROMPT", "0");
        env.put("GIT_ASKPASS", "");
        env.put("SSH_ASKPASS", "");
        env.put("LC_ALL", "C");
        if (extraEnv != null) env.putAll(extraEnv);

        Process p = null;
        try {
            p = pb.start();
            p.getOutputStream().close();
            final Process proc = p;
            final java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            StringBuilder err = new StringBuilder();
            Thread tOut = new Thread(() -> {
                try (var in = proc.getInputStream()) {
                    byte[] b = new byte[8192];
                    int n;
                    while ((n = in.read(b)) != -1) {
                        if (out.size() + n > 64L * 1024 * 1024) break;
                        out.write(b, 0, n);
                    }
                } catch (IOException ignored) { }
            });
            Thread tErr = new Thread(() -> drain(proc.getErrorStream(), err));
            tOut.start();
            tErr.start();

            boolean finished = p.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS);
            if (!finished) {
                p.destroyForcibly();
                p.waitFor(10, TimeUnit.SECONDS);
                tOut.join(3000);
                tErr.join(3000);
                return new BinaryResult(-1, new byte[0], "git 超时", true);
            }
            tOut.join(5000);
            tErr.join(5000);
            return new BinaryResult(p.exitValue(), out.toByteArray(), err.toString(), false);
        } catch (IOException e) {
            return new BinaryResult(-1, new byte[0], "无法启动 git：" + e.getMessage(), false);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            if (p != null) p.destroyForcibly();
            return new BinaryResult(-1, new byte[0], "git 被中断", false);
        }
    }

    private static void drain(java.io.InputStream in, StringBuilder sink) {
        try (var r = new java.io.BufferedReader(new java.io.InputStreamReader(in, StandardCharsets.UTF_8))) {
            char[] buf = new char[4096];
            int n;
            while ((n = r.read(buf)) != -1) {
                if (sink.length() < 2_000_000) sink.append(buf, 0, n);
            }
        } catch (IOException ignored) {
            // 进程被强杀时正常发生
        }
    }

    // ===== 认证环境构造（纯函数，便于单测）=====

    /**
     * 把若干 (key, value) 配置项编码成 GIT_CONFIG_COUNT/KEY_n/VALUE_n 环境变量。
     * 这是 git 官方支持的「用环境传配置」通道：既不进 argv（ps 看不到），也不改任何配置文件。
     * 认证 header 与代理都走这里，所以两者可以同时生效。
     */
    public static Map<String, String> gitConfig(List<String[]> entries) {
        Map<String, String> env = new LinkedHashMap<>();
        if (entries == null || entries.isEmpty()) {
            return env;
        }
        env.put("GIT_CONFIG_COUNT", String.valueOf(entries.size()));
        for (int i = 0; i < entries.size(); i++) {
            String[] e = entries.get(i);
            env.put("GIT_CONFIG_KEY_" + i, e[0]);
            env.put("GIT_CONFIG_VALUE_" + i, e[1]);
        }
        return env;
    }

    /** PAT：把 token 变成一次性 http.extraHeader，只经环境变量传递。 */
    public static Map<String, String> patEnv(String token) {
        if (token == null || token.isBlank()) {
            return Map.of();
        }
        // 注意：List.of(String[]) 会被当成可变参数展开成 List<String>，必须显式用单元素列表
        return gitConfig(java.util.Collections.singletonList(authEntry(token)));
    }

    public static String[] authEntry(String token) {
        String basic = Base64.getEncoder()
                .encodeToString(("x-access-token:" + token).getBytes(StandardCharsets.UTF_8));
        return new String[]{"http.extraHeader", "Authorization: Basic " + basic};
    }

    /** 代理项。GitHub 直连不稳时用来提速，配置为空则不加。 */
    public static void addProxyEntries(List<String[]> entries, String proxy) {
        if (proxy == null || proxy.isBlank()) return;
        String p = proxy.trim();
        entries.add(new String[]{"http.proxy", p});
        entries.add(new String[]{"https.proxy", p});
    }

    /** SSH：只用指定私钥，首次连接自动接受主机键（避免交互式确认卡死）。 */
    public static Map<String, String> sshEnv(Path privateKey, Path knownHosts) {
        if (privateKey == null) {
            return Map.of();
        }
        String cmd = "ssh -i " + privateKey.toAbsolutePath()
                + " -o IdentitiesOnly=yes"
                + " -o BatchMode=yes"
                + " -o StrictHostKeyChecking=accept-new"
                + (knownHosts != null ? " -o UserKnownHostsFile=" + knownHosts.toAbsolutePath() : "");
        Map<String, String> env = new LinkedHashMap<>();
        env.put("GIT_SSH_COMMAND", cmd);
        return env;
    }

    /** 把 git 输出里的秘密抹掉，任何要落库/回前端的地方都必须先过一遍。 */
    public static String scrub(String text, String... secrets) {
        if (text == null) return null;
        String s = text;
        for (String secret : secrets) {
            if (secret != null && secret.length() >= 4) {
                s = s.replace(secret, "***");
            }
        }
        if (s.length() > 900) {
            s = s.substring(0, 900) + "…";
        }
        return s;
    }

    public void logResult(String what, Result r) {
        if (r.ok()) {
            log.debug("{} ok", what);
        } else {
            log.warn("{} 失败 exit={} err={}", what, r.exitCode(), scrub(r.stderr(), ""));
        }
    }
}
