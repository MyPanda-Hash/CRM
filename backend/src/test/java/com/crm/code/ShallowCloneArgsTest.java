package com.crm.code;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 浅克隆参数：改错一个 flag 就意味着几小时的等待或拉不下东西。 */
class ShallowCloneArgsTest {

    @Test
    void 浅克隆用裸库加depth1加单分支() {
        List<String> a = RepoPullService.cloneArgs("https://github.com/o/r.git", Path.of("/tmp/m"), "main", true);
        assertEquals("clone", a.get(0));
        assertTrue(a.contains("--bare"), "不能带工作区");
        assertTrue(a.contains("--depth=1"), "深度必须是 1，否则等于全量历史");
        assertTrue(a.contains("--single-branch"), "只取默认分支");
        assertEquals("main", a.get(a.indexOf("--branch") + 1));
        assertFalse(a.contains("--mirror"), "mirror 会拉所有 refs 的全部历史");
    }

    @Test
    void 完整模式仍用mirror() {
        List<String> a = RepoPullService.cloneArgs("https://github.com/o/r.git", Path.of("/tmp/m"), "main", false);
        assertEquals(List.of("clone", "--mirror", "https://github.com/o/r.git", "/tmp/m"), a);
    }

    @Test
    void 浅克隆fetch带depth且只更新目标分支() {
        List<String> a = RepoPullService.fetchArgs(Path.of("/tmp/m"), "main", true);
        assertTrue(a.contains("--depth=1"));
        assertTrue(a.contains("+refs/heads/main:refs/heads/main"));
        assertFalse(a.contains("--tags"), "浅克隆不追 tag，否则会连带拉历史对象");
    }

    @Test
    void 完整fetch保持prune加tags() {
        List<String> a = RepoPullService.fetchArgs(Path.of("/tmp/m"), "main", false);
        assertEquals(List.of("--git-dir=/tmp/m", "fetch", "--prune", "--tags", "origin"), a);
    }

    @Test
    void 解析远端默认分支() {
        String out = "ref: refs/heads/main\tHEAD\nbba7191ef39ce8ca46c4044ffe52d335ba71bbda\tHEAD\n";
        assertEquals("main", RepoPullService.parseSymrefBranch(out));
        assertEquals("develop", RepoPullService.parseSymrefBranch("ref: refs/heads/develop HEAD\n"));
        assertEquals("master", RepoPullService.parseSymrefBranch("ref: refs/heads/master"));
    }

    @Test
    void symref无默认分支时返回null() {
        assertNull(RepoPullService.parseSymrefBranch(null));
        assertNull(RepoPullService.parseSymrefBranch(""));
        assertNull(RepoPullService.parseSymrefBranch("bba7191\tHEAD\n"));
        assertNull(RepoPullService.parseSymrefBranch("ref: refs/tags/v1.0\tHEAD\n"));
    }
}
