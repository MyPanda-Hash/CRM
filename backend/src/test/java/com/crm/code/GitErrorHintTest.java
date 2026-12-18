package com.crm.code;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** git 报错翻译：用户看到的是能照着做的提示，不是 fatal: 原文。 */
class GitErrorHintTest {

    @Test
    void 认证失败提示去配置凭据() {
        String h = RepoPullService.friendlyGitError(
                "fatal: could not read Username for 'http://127.0.0.1:8899': terminal prompts disabled");
        assertTrue(h.contains("认证失败"), h);
        assertTrue(h.contains("Contents"), "要告诉用户需要什么权限：" + h);
    }

    @Test
    void 仓库不存在提示凭据无权() {
        String h = RepoPullService.friendlyGitError(
                "remote: Repository not found.\nfatal: repository 'https://github.com/a/b.git/' not found");
        assertTrue(h.contains("不存在"), h);
    }

    @Test
    void 连不上服务器提示代理开关() {
        String h = RepoPullService.friendlyGitError(
                "fatal: unable to access 'https://github.com/a/b.git/': Could not resolve host: github.com");
        assertTrue(h.contains("CRM_CODE_GIT_PROXY"), h);
    }

    @Test
    void 传输中断提示重试或代理() {
        String h = RepoPullService.friendlyGitError(
                "fetch-pack: unexpected disconnect while reading sideband packet\nfatal: early EOF");
        assertTrue(h.contains("中断"), h);
    }

    @Test
    void 未知错误保留原文并截断() {
        String raw = "fatal: something weird happened";
        assertEquals(raw, RepoPullService.friendlyGitError(raw));
        String longRaw = "x".repeat(500);
        assertTrue(RepoPullService.friendlyGitError(longRaw).length() <= 201);
        assertEquals("拉取失败（git 未返回原因）", RepoPullService.friendlyGitError("  "));
    }
}
