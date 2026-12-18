package com.crm.ai;

import com.crm.entity.CodeHighlight;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Agent 开发资料生成：约束是「Agent 拿到就能照做」，所以测的是
 * ① frontmatter 能被技能加载器解析 ② 规则来自真实字段而不是编的
 * ③ 脱敏不透传 ④ zip/落盘的目录结构真的能放进 skills 目录。
 */
class AgentDocsTest {

    private static CodeHighlight hl(long id) {
        CodeHighlight h = new CodeHighlight();
        h.setId(id);
        h.setTitle("HMAC 签名直链");
        h.setPattern("签名校验");
        h.setLanguage("java");
        h.setArea("BACKEND");
        h.setMaskedClient("某金属加工客户");
        h.setRole("负责静态资源的临时授权读取。签名在 AssetToken 里生成与校验。");
        h.setReason("用 MessageDigest.isEqual 做常量时间比较，避免时序攻击。密钥不落磁盘。避免把有效期写死成常量。");
        h.setTags("安全,签名");
        h.setSourcePath("src/main/java/com/crm/ai/AssetToken.java");
        h.setSnippet("public class AssetToken {\n    public static boolean verify(String raw) { return false; }\n}");
        return h;
    }

    private static List<AgentDocs.Doc> docs() {
        List<AgentDocs.Doc> out = new ArrayList<>();
        out.add(AgentDocs.doc(hl(3)));
        CodeHighlight b = hl(4);
        b.setTitle("登录三态状态机");
        b.setLanguage("vue");
        b.setArea("FRONTEND");
        b.setPattern("状态机");
        b.setSnippet("const state = ref('idle')\n");
        out.add(AgentDocs.doc(b));
        return out;
    }

    @Test
    void frontmatterIsSkillLoaderSafe() {
        String md = AgentDocs.doc(hl(3)).markdown();
        assertTrue(md.startsWith("---\n"), "必须从 YAML frontmatter 开始");
        int end = md.indexOf("\n---\n", 3);
        assertTrue(end > 0, "frontmatter 必须有闭合的 ---");
        String body = md.substring(3, end);
        assertTrue(body.contains("name: ") && body.contains("description: "), "frontmatter 需要 name 与 description");
        String name = AgentDocs.doc(hl(3)).name();
        assertTrue(name.matches("[a-z0-9][a-z0-9-]{1,63}"), "skill name 只能小写字母数字与连字符: " + name);
        assertTrue(body.contains("name: " + name));
    }

    @Test
    void descriptionStaysSingleLineAndBounded() {
        AgentDocs.Doc d = AgentDocs.doc(hl(3));
        assertFalse(d.description().contains("\n"), "description 必须单行，否则 YAML 解析错位");
        assertTrue(d.description().length() > 10 && d.description().length() <= 1024,
                "description 长度需在 (10,1024]: " + d.description().length());
        String line = d.markdown().lines().filter(l -> l.startsWith("description: ")).findFirst().orElseThrow();
        assertTrue(line.length() > "description: ".length() + 2);
    }

    @Test
    void rulesAreSplitFromRealReason() {
        String md = AgentDocs.doc(hl(3)).markdown();
        int mustS = md.indexOf("## 关键约束");
        int notS = md.indexOf("## 不要这样做");
        int codeS = md.indexOf("## 可直接复制的实现");
        assertTrue(mustS > 0 && notS > mustS && codeS > notS, "区块顺序不对");
        String mustBlock = md.substring(mustS, notS);
        String notBlock = md.substring(notS, codeS);
        assertTrue(mustBlock.contains("常量时间比较"), "「用 X 做 Y」是 must-do: " + mustBlock);
        assertFalse(notBlock.contains("避免时序攻击"), "以「用」开头的句子不该进反例区: " + notBlock);
        assertTrue(notBlock.contains("避免把有效期写死"), "以否定词开头的句子才进反例区: " + notBlock);
    }

    @Test
    void grepTargetsSkipLanguageNoise() {
        String md = AgentDocs.doc(hl(3)).markdown();
        int s = md.indexOf("## 先搜一遍");
        int e = md.indexOf("##", s + 5);
        assertTrue(s > 0 && e > s, "缺少先搜一遍区块");
        String block = md.substring(s, e);
        assertFalse(block.contains("String"), "语言类型不是搜索目标: " + block);
        assertFalse(block.contains("Seconds"), "标识符碎片不是搜索目标: " + block);
        assertFalse(block.contains("getBytes"), "小写开头的访问器是噪声: " + block);
        assertTrue(block.contains("AssetToken"), block);
    }

    @Test
    void grepTargetsSkipJdkApi() {
        // 子 Agent 实测反馈：把 JDK API 当搜索目标没有判别力，
        // StandardCharsets.UTF_8 在 Java 项目里几乎每个文件都命中。
        CodeHighlight h = hl(3);
        h.setSnippet("public class AssetToken {\n"
                + "    private static final String ALG = \"HmacSHA256\";\n"
                + "    byte[] b = raw.getBytes(StandardCharsets.UTF_8);\n"
                + "    long now = System.currentTimeMillis();\n"
                + "    boolean ok = MessageDigest.isEqual(a, b);\n"
                + "}");
        String md = AgentDocs.doc(h).markdown();
        int s = md.indexOf("## 先搜一遍");
        int e = md.indexOf("##", s + 5);
        String block = md.substring(s, e);
        assertFalse(block.contains("StandardCharsets"), block);
        assertFalse(block.contains("currentTimeMillis"), block);
        assertFalse(block.contains("MessageDigest"), block);
        assertTrue(block.contains("AssetToken"), block);
    }

    @Test
    void missingConstantsAreCalledOut() {
        // 片段引用了 ALG 却没有任何赋值：照抄编译不过，必须显式告诉 Agent 要补齐什么
        CodeHighlight h = hl(3);
        h.setSnippet("public static String sign(long id) {\n"
                + "    Mac mac = Mac.getInstance(ALG);\n"
                + "    return mac.doFinal();\n"
                + "}");
        String md = AgentDocs.doc(h).markdown();
        assertTrue(md.contains("## 接入前必须补齐"), "缺少前置补齐说明: " + md);
        int s = md.indexOf("## 接入前必须补齐");
        int e = md.indexOf("##", s + 5);
        String block = md.substring(s, e);
        assertTrue(block.contains("ALG"), "必须点名未定义的常量: " + block);
    }

    @Test
    void definedConstantsAreNotFlagged() {
        CodeHighlight h = hl(3);
        h.setSnippet("private static final String ALG = \"HmacSHA256\";\n"
                + "public static String sign(long id) { return ALG; }");
        String md = AgentDocs.doc(h).markdown();
        int s = md.indexOf("## 接入前必须补齐");
        if (s > 0) {
            int e = md.indexOf("##", s + 5);
            String block = md.substring(s, Math.max(e, s + 1));
            assertFalse(block.contains("ALG"), "已定义的常量不该被列为缺口: " + block);
        }
    }

    @Test
    void noIdentifiersMeansInstructionNotBogusSearch() {
        // 片段里只有语言内置类型时，不能把中文标题当搜索词拼出一条假的 rg 命令
        CodeHighlight h = hl(3);
        h.setSnippet("public static String sign(long id) { return String.valueOf(id); }");
        h.setRole(null);
        h.setReason("服务端不落库，只按参数重算。");
        String md = AgentDocs.doc(h).markdown();
        int s = md.indexOf("## 先搜一遍");
        int e = md.indexOf("##", s + 5);
        String block = md.substring(s, e);
        assertFalse(block.contains("rg -n"), "没有可搜索标识符时不该给假的 rg 命令: " + block);
        assertTrue(block.contains("没有可直接搜索"), block);
    }

    @Test
    void tokenWordAloneDoesNotImplyRedactionCase() {
        // 「服务端无需存 token」跟日志脱敏是两件事，不能凭一个词就生成脱敏用例
        CodeHighlight h = hl(3);
        h.setReason("把 assetId 与过期时间拼进 payload 再签名，服务端无需存 token。");
        h.setRole(null);
        String md = AgentDocs.doc(h).markdown();
        int s = md.indexOf("## 验证");
        int e = md.indexOf("##", s + 5);
        assertFalse(md.substring(s, e).contains("脱敏"), "只是提到 token 不代表要脱敏: " + md.substring(s, e));
    }

    @Test
    void emptyStringFallbackIsWarned() {
        // 子 Agent 实测：'secret == null ? "" : secret' 看着像兜底，实际 SecretKeySpec 会抛 Empty key → 500
        CodeHighlight h = hl(3);
        h.setSnippet("public static String sign(String secret) {\n"
                + "    key = new SecretKeySpec((secret == null ? \"\" : secret).getBytes(), \"HmacSHA256\");\n"
                + "    return key.toString();\n}");
        String md = AgentDocs.doc(h).markdown();
        int s = md.indexOf("## 接入前必须补齐");
        int e = md.indexOf("##", s + 5);
        String block = md.substring(s, e);
        assertTrue(block.contains("不是兜底"), "必须点名假兜底: " + block);
    }

    @Test
    void staticChecksCoverWhatFunctionalTestsCannot() {
        // 常量时间比较与 URL-safe 编码改坏了，功能用例照样全绿——只能静态核对
        CodeHighlight h = hl(3);
        h.setReason("比较用 MessageDigest.isEqual 做常量时间比较。输出用 URL-safe Base64 去掉 padding。");
        String md = AgentDocs.doc(h).markdown();
        int s = md.indexOf("## 验证");
        int e = md.indexOf("##", s + 5);
        String block = md.substring(s, e);
        assertTrue(block.contains("静态核对"), "缺少静态核对项: " + block);
        assertTrue(block.contains("常量时间") || block.contains("MessageDigest"), block);
        assertTrue(block.contains("padding") || block.contains("Base64"), block);
    }

    @Test
    void boundarySectionCarriesOriginalPath() {
        // 正文两处说「见出处与边界的原路径」，那段必须真的有路径，否则跳过去扑空
        CodeHighlight h = hl(3);
        h.setSourcePath("src/main/java/com/crm/ai/AssetToken.java");
        String md = AgentDocs.doc(h).markdown();
        int s = md.indexOf("## 出处与边界");
        String block = md.substring(s);
        assertTrue(block.contains("src/main/java/com/crm/ai/AssetToken.java"), "出处段缺原路径: " + block);
    }

    @Test
    void rejectWordingWorksForNonHttpReturnTypes() {
        CodeHighlight h = hl(3);
        String md = AgentDocs.doc(h).markdown();
        int s = md.indexOf("## 验证");
        int e = md.indexOf("##", s + 5);
        String block = md.substring(s, e);
        assertTrue(block.contains("返回 false") || block.contains("拒绝"), "要覆盖非 HTTP 返回类型: " + block);
        assertTrue(block.contains("不得静默放行"), block);
    }

    @Test
    void verifyCasesAreDerivedFromConstraints() {
        // 「改 id / 改签名 / 延长过期」这类反向用例必须由约束推导出来，
        // 否则按通用清单自检证明不了约束成立（子 Agent 实测反馈）。
        CodeHighlight h = hl(3);
        h.setReason("把 assetId 与过期时间拼进 payload 再签名，改 id 会验签失败。"
                + "过期后必须拒绝，避免把有效期写死。");
        String md = AgentDocs.doc(h).markdown();
        int s = md.indexOf("## 验证");
        int e = md.indexOf("##", s + 5);
        String block = md.substring(s, e);
        assertTrue(block.contains("篡改"), "签名类约束应生成篡改用例: " + block);
        assertTrue(block.contains("过期"), "过期类约束应生成过期用例: " + block);
        assertTrue(block.contains("沿用原签名"), "应包含「改大过期时间沿用原签名」这条: " + block);
    }

    @Test
    void grepTargetsComeFromSnippet() {
        String md = AgentDocs.doc(hl(3)).markdown();
        assertTrue(md.contains("## 先搜一遍"), "缺少重复造轮子检查");
        assertTrue(md.contains("AssetToken"), "应把 snippet 里的类名作为搜索目标");
    }

    @Test
    void codeFenceUsesRealLanguage() {
        String md = AgentDocs.doc(hl(3)).markdown();
        assertTrue(md.contains("\u0060\u0060\u0060java"), "代码围栏应带语言标记");
        assertTrue(md.contains("public class AssetToken"));
    }

    @Test
    void cleanDropsClientCodesAndCollapsesWhitespace() {
        String out = AgentDocs.clean("客户 CUS-202611-001 的需求\n\n  后续  跟进");
        assertFalse(out.contains("CUS-202611-001"), "脱敏兜底必须吃掉客户编号");
        assertFalse(out.contains("\n\n"), "多余空行应压缩");
    }

    @Test
    void slugIsAsciiAndCannotEscapeDirectory() {
        String s = AgentDocs.slug(7, "../etc/passwd");
        assertTrue(s.startsWith("crm-hl-7"), s);
        assertFalse(s.contains("/"), s);
        assertFalse(s.contains(".."), s);
        assertTrue(s.matches("[a-z0-9-]+"), s);
        String cn = AgentDocs.slug(8, "签名校验");
        assertEquals("crm-hl-8", cn, "中文手法不参与 slug，靠 id 保唯一");
    }

    @Test
    void zipContainsInstallableTree() throws Exception {
        List<AgentDocs.Doc> docs = docs();
        TreeSet<String> names = new TreeSet<>();
        try (ZipInputStream zin = new ZipInputStream(new ByteArrayInputStream(AgentDocs.zip(docs)))) {
            ZipEntry e;
            while ((e = zin.getNextEntry()) != null) names.add(e.getName());
        }
        assertTrue(names.contains("AGENT-KIT.md"), names.toString());
        assertTrue(names.contains("bundle.json"), names.toString());
        String s3 = docs.get(0).slug();
        assertTrue(names.contains("skills/" + s3 + "/SKILL.md"), names.toString());
        assertTrue(names.contains("skills/" + s3 + "/snippets/" + s3 + ".java"), names.toString());
        assertTrue(names.contains("skills/" + docs.get(1).slug() + "/SKILL.md"), names.toString());
    }

    @Test
    void indexExplainsWhereToPutItAndListsEverySkill() {
        List<AgentDocs.Doc> docs = docs();
        String index = AgentDocs.indexMarkdown(docs);
        assertTrue(index.contains("~/.dsh/skills"), "必须写明落到哪个目录: " + index.substring(0, Math.min(200, index.length())));
        assertTrue(index.contains(".claude/skills"), "也要覆盖 Claude Code 的目录");
        for (AgentDocs.Doc d : docs) {
            assertTrue(index.contains(d.name()), "索引缺少 " + d.name());
            assertTrue(index.contains("skills/" + d.slug() + "/SKILL.md"), "索引缺少相对路径");
        }
    }

    @Test
    void installWritesSkillFilesUnderRoot(@TempDir Path root) throws Exception {
        List<AgentDocs.Doc> docs = docs();
        List<String> written = AgentDocs.install(docs, root);
        assertEquals(docs.size() * 2, written.size(), written.toString());
        for (AgentDocs.Doc d : docs) {
            Path skill = root.resolve(d.slug()).resolve("SKILL.md");
            assertTrue(Files.exists(skill), "缺 " + skill);
            assertTrue(Files.readString(skill, StandardCharsets.UTF_8).startsWith("---"));
            assertTrue(Files.exists(root.resolve(d.slug()).resolve("snippets").resolve(d.slug() + "." + d.ext())));
        }
    }
}
