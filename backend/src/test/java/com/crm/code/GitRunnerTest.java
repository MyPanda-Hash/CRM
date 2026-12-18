package com.crm.code;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class GitRunnerTest {

    @Test
    void PAT通过环境变量注入_且使用xAccessToken方案() {
        String token = "github_pat_11ABCDEFG0abcdefghijklmnop";
        Map<String, String> env = GitRunner.patEnv(token);
        assertEquals("1", env.get("GIT_CONFIG_COUNT"));
        assertEquals("http.extraHeader", env.get("GIT_CONFIG_KEY_0"));
        String header = env.get("GIT_CONFIG_VALUE_0");
        assertNotNull(header);
        assertTrue(header.startsWith("Authorization: Basic "));
        String decoded = new String(Base64.getDecoder()
                .decode(header.substring("Authorization: Basic ".length())), StandardCharsets.UTF_8);
        assertEquals("x-access-token:" + token, decoded,
                "GitHub fine-grained PAT 必须用 x-access-token 作为用户名");
    }

    @Test
    void 认证与代理共用同一套GIT_CONFIG通道且编号连续() {
        List<String[]> cfg = new ArrayList<>();
        GitRunner.addProxyEntries(cfg, "http://127.0.0.1:7890");
        cfg.add(GitRunner.authEntry("ghp_testtoken12345678"));
        Map<String, String> env = GitRunner.gitConfig(cfg);

        assertEquals("3", env.get("GIT_CONFIG_COUNT"));
        assertEquals("http.proxy", env.get("GIT_CONFIG_KEY_0"));
        assertEquals("http://127.0.0.1:7890", env.get("GIT_CONFIG_VALUE_0"));
        assertEquals("https.proxy", env.get("GIT_CONFIG_KEY_1"));
        assertEquals("http.extraHeader", env.get("GIT_CONFIG_KEY_2"));
        assertNotNull(env.get("GIT_CONFIG_VALUE_2"));
        assertNull(env.get("GIT_CONFIG_KEY_3"), "编号必须连续，否则 git 会忽略后面的配置");
    }

    @Test
    void 未配置代理时不产生代理项() {
        List<String[]> cfg = new ArrayList<>();
        GitRunner.addProxyEntries(cfg, "");
        GitRunner.addProxyEntries(cfg, null);
        assertTrue(cfg.isEmpty());
        assertTrue(GitRunner.gitConfig(cfg).isEmpty());
    }

    @Test
    void 空token不产生任何认证环境() {
        assertTrue(GitRunner.patEnv(null).isEmpty());
        assertTrue(GitRunner.patEnv("   ").isEmpty());
        assertTrue(GitRunner.sshEnv(null, null).isEmpty());
    }

    @Test
    void SSH强制指定私钥并禁用交互() {
        Map<String, String> env = GitRunner.sshEnv(Path.of("/tmp/key/id_ed25519"), Path.of("/tmp/known_hosts"));
        String cmd = env.get("GIT_SSH_COMMAND");
        assertNotNull(cmd);
        assertTrue(cmd.contains("-i /tmp/key/id_ed25519"));
        assertTrue(cmd.contains("IdentitiesOnly=yes"));
        assertTrue(cmd.contains("BatchMode=yes"), "缺 BatchMode 会在无主机键时卡在交互确认");
        assertTrue(cmd.contains("StrictHostKeyChecking=accept-new"));
    }

    @Test
    void 输出清洗会抹掉token_防止写进日志或接口() {
        String token = "ghp_secretTokenValue1234567890";
        String raw = "fatal: Authentication failed for 'https://x-access-token:" + token + "@github.com/a/b'";
        String scrubbed = GitRunner.scrub(raw, token);
        assertFalse(scrubbed.contains(token), "凭据明文绝不能从任何返回给前端/日志的文本里出现");
        assertTrue(scrubbed.contains("***"));
    }
}
