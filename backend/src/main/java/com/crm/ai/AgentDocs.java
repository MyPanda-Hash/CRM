package com.crm.ai;

import com.crm.entity.CodeHighlight;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 把公共代码库条目转成 Agent 能直接消费的开发资料。
 *
 * 为什么要有它：库里存的是给人看的叙述（标题/原因/职责/手法），Agent 拿到只会「读一遍」，
 * 不会「照做」。一份 Agent 资料至少要有：什么时候用、硬规则、能复制的实现、
 * 反例、怎么验证。这里全部由已有字段确定性生成，不调模型——
 * 同样的库导出两次必须逐字节相同，否则没法 review，也没法写测试锁定。
 *
 * 脱敏：只读 maskedClient，绝不读 clientId 推导出的真名；另有 clean() 兜底吃掉客户编号形态。
 */
public final class AgentDocs {

    /** 一份可加载的技能资料。 */
    public record Doc(String slug, String name, String description, String markdown,
                      String language, String ext, String snippet, String title,
                      String maskedClient) {
    }

    /** 从条目里拆出来的各段内容，markdown 与 json 共用同一份，避免两处说法不一致。 */
    private record Parts(List<String> mustDo, List<String> mustNot, List<String> grepTargets,
                         List<String> whenToUse, List<String> checklist, List<String> verify) {
    }

    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(SerializationFeature.INDENT_OUTPUT);

    private static final String[] MUST_NOT_MARKERS = {"避免", "禁止", "防止", "不要", "别把", "忽略", "绕过"};
    private static final Pattern CLIENT_CODE = Pattern.compile("CUS-\\d{6}-\\d{3,4}");

    /** 语言自带类型/关键字：出现在搜索目标里只会让人搜到全项目，必须过滤。 */
    private static final Set<String> NOISE = Set.of(
            "String", "Integer", "Boolean", "Object", "Double", "Float", "Long", "Void", "Char",
            "List", "Map", "Set", "Array", "Bytes", "Stream", "Builder", "Optional", "Override",
            "Exception", "Runtime", "RuntimeException", "Class", "Public", "Private", "Static",
            "Final", "Return", "Import", "This", "Super", "Null", "True", "False", "Main",
            "Test", "Ref", "Computed", "Props", "Emits", "Watch", "Setup",
            // JDK / 标准库 API：搜这些等于搜全项目，没有判别力（子 Agent 实测反馈）
            "System", "StandardCharsets", "MessageDigest", "SecretKeySpec", "SecureRandom",
            "Cipher", "Base64", "Mac", "Thread", "Executors", "Files", "Paths", "UUID",
            "LocalDateTime", "OffsetDateTime", "Instant", "Duration", "StringBuilder",
            "Objects", "Arrays", "Collections", "HashMap", "ArrayList", "Logger",
            "LoggerFactory", "Assertions", "IOException", "IllegalArgumentException",
            "IllegalStateException", "JsonNode", "ObjectMapper");

    /** 片段里被引用、但没有赋值的大写常量：照抄会编译不过，必须点名让 Agent 去原实现确认。 */
    private static final Pattern CONST = Pattern.compile("(?<![A-Za-z0-9_.])[A-Z][A-Z0-9_]{2,}(?![A-Za-z0-9_])");

    private AgentDocs() {
    }

    // ===== 对外 =====

    public static Doc doc(CodeHighlight h) {
        long id = h.getId() == null ? 0L : h.getId();
        String title = orDefault(clean(h.getTitle()), "未命名亮点");
        String slug = slug(id, h.getPattern());
        String language = orDefault(h.getLanguage(), "text");
        String ext = extOf(language);
        String snippet = h.getSnippet() == null ? "" : h.getSnippet();
        String maskedClient = orDefault(clean(h.getMaskedClient()), "来源已脱敏");
        Parts parts = parts(h, title);
        String description = clean(title + "。" + firstSentence(orDefault(clean(h.getRole()),
                orDefault(clean(h.getReason()), "生产验证过的实现"))) + "需要复用这套已验证的实现时加载。");
        if (description.length() > 1024) description = description.substring(0, 1020) + "…";

        String markdown = render(h, title, slug, description, language, ext, snippet,
                maskedClient, parts);
        return new Doc(slug, slug, description, markdown, language, ext, snippet, title, maskedClient);
    }

    /** 技能名（= 目录名）：必须是小写 ASCII，且不能因为手法字段带斜杠逃出目录。 */
    public static String slug(long id, String pattern) {
        String base = "crm-hl-" + Math.max(0L, id);
        if (pattern == null) return base;
        String ascii = pattern.trim().toLowerCase()
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+|-+$", "");
        if (ascii.isEmpty()) return base;
        String merged = base + "-" + ascii;
        return merged.length() <= 64 ? merged : merged.substring(0, 64).replaceAll("-+$", "");
    }

    /** 脱敏兜底：吃掉客户编号形态与多余空白。已经入库的字段是脱敏过的，这层只防漏。 */
    public static String clean(String s) {
        if (s == null) return null;
        String out = CLIENT_CODE.matcher(s).replaceAll("某客户");
        out = out.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ');
        out = out.replaceAll(" {2,}", " ").trim();
        return out.isEmpty() ? null : out;
    }

    public static String indexMarkdown(List<Doc> docs) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Agent 开发资料包（CRM 公共代码库导出）\n\n");
        sb.append("条目：").append(docs.size()).append(" 条。客户信息在入库时已脱敏，这里不含真名与编号。\n\n");
        sb.append("## 怎么用\n\n");
        sb.append("**装成技能（推荐）**\n\n");
        sb.append("把 \u0060skills/\u0060 下的每个目录整体拷进你的技能目录：\n\n");
        sb.append("| 宿主 | 目录 |\n|---|---|\n");
        sb.append("| DSH | \u0060~/.dsh/skills/\u0060 |\n");
        sb.append("| Claude Code | \u0060~/.claude/skills/\u0060 或项目内 \u0060.claude/skills/\u0060 |\n");
        sb.append("| 任意 agent | 项目里任何会自动读 markdown 的目录，再把路径写进 AGENTS.md |\n\n");
        sb.append("拷完重新加载会话：Agent 在 \u0060description\u0060 匹配到任务时会自动加载对应 SKILL.md，"
                + "不需要每次都把这些内容塞进提示词。\n\n");
        sb.append("**不装技能**\n\n");
        sb.append("直接把本文件追加到项目的 \u0060AGENTS.md\u0060 末尾，索引与规则同样生效。\n\n");
        sb.append("## 索引\n\n");
        sb.append("| 技能 | 什么时候用 | 文件 |\n|---|---|---|\n");
        for (Doc d : docs) {
            sb.append("| \u0060").append(d.name()).append("\u0060 | ")
                    .append(esc(shorten(d.description(), 90))).append(" | \u0060skills/")
                    .append(d.slug()).append("/SKILL.md\u0060 |\n");
        }
        sb.append("\n## 选用规则\n\n");
        sb.append("1. 动手前先看索引里有没有对口的手法；没有就正常实现，不要硬套。\n");
        sb.append("2. 有对口手法时，先按该技能里的「先搜一遍」确认项目里是否已有等价实现。\n");
        sb.append("3. 复用的是设计，不是语法：语言/框架不一致时只搬约束与结构。\n");
        sb.append("4. 每条技能的「出处与边界」说明它的适用前提，换场景前先确认前提成立。\n");
        return sb.toString();
    }

    public static String bundleJson(List<Doc> docs) {
        List<Map<String, Object>> skills = new ArrayList<>();
        for (Doc d : docs) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", d.name());
            m.put("title", d.title());
            m.put("description", d.description());
            m.put("language", d.language());
            Map<String, Object> code = new LinkedHashMap<>();
            code.put("language", d.language());
            code.put("snippet", d.snippet());
            m.put("code", code);
            m.put("source", Map.of("masked_client", d.maskedClient(),
                    "file", "skills/" + d.slug() + "/SKILL.md"));
            skills.add(m);
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("schema", "crm-agent-kit/1");
        root.put("count", docs.size());
        root.put("skills", skills);
        try {
            return JSON.writeValueAsString(root);
        } catch (Exception e) {
            throw new IllegalStateException("生成 bundle.json 失败", e);
        }
    }

    public static byte[] zip(List<Doc> docs) {
        try (ByteArrayOutputStream bos = new ByteArrayOutputStream();
             ZipOutputStream zos = new ZipOutputStream(bos, StandardCharsets.UTF_8)) {
            put(zos, "AGENT-KIT.md", indexMarkdown(docs));
            put(zos, "bundle.json", bundleJson(docs));
            for (Doc d : docs) {
                put(zos, "skills/" + d.slug() + "/SKILL.md", d.markdown());
                put(zos, "skills/" + d.slug() + "/snippets/" + d.slug() + "." + d.ext(), d.snippet());
            }
            zos.finish();
            return bos.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("打包 Agent 资料失败", e);
        }
    }

    /** 落盘：只写能被技能加载器直接发现的 SKILL.md 与其片段，不往 skills 根目录塞别的文件。 */
    public static List<String> install(List<Doc> docs, Path root) {
        List<String> written = new ArrayList<>();
        try {
            Files.createDirectories(root);
            Path base = root.toAbsolutePath().normalize();
            for (Doc d : docs) {
                Path dir = base.resolve(d.slug()).normalize();
                if (!dir.startsWith(base)) throw new IllegalStateException("非法技能目录: " + d.slug());
                Files.createDirectories(dir.resolve("snippets"));
                Path skill = dir.resolve("SKILL.md");
                Files.writeString(skill, d.markdown(), StandardCharsets.UTF_8);
                written.add(skill.toString());
                Path snip = dir.resolve("snippets").resolve(d.slug() + "." + d.ext());
                Files.writeString(snip, d.snippet(), StandardCharsets.UTF_8);
                written.add(snip.toString());
            }
            return written;
        } catch (IOException e) {
            throw new IllegalStateException("写入技能目录失败: " + e.getMessage(), e);
        }
    }

    public static String extOf(String language) {
        if (language == null) return "txt";
        return switch (language.trim().toLowerCase()) {
            case "java" -> "java";
            case "js", "javascript", "mjs", "cjs" -> "js";
            case "ts", "typescript" -> "ts";
            case "tsx" -> "tsx";
            case "jsx" -> "jsx";
            case "vue" -> "vue";
            case "py", "python" -> "py";
            case "go" -> "go";
            case "rs", "rust" -> "rs";
            case "kt", "kotlin" -> "kt";
            case "sql" -> "sql";
            case "yaml", "yml" -> "yml";
            case "sh", "bash" -> "sh";
            case "css" -> "css";
            case "scss" -> "scss";
            case "html", "htm" -> "html";
            case "json" -> "json";
            default -> "txt";
        };
    }

    // ===== 内部 =====

    private static Parts parts(CodeHighlight h, String title) {
        String role = clean(h.getRole());
        String reason = clean(h.getReason());
        String pattern = clean(h.getPattern());
        String area = areaLabel(h.getArea());

        List<String> mustDo = new ArrayList<>();
        List<String> mustNot = new ArrayList<>();
        for (String s : sentences(reason)) {
            // 只有以否定词开头的句子才是「不要这样做」；「用 X 做 Y，避免 Z」是 must-do，
            // 按关键字一刀切会把明确的做法指导塞进反例区，Agent 会照反着做。
            boolean negative = false;
            for (String m : MUST_NOT_MARKERS) {
                if (s.startsWith(m)) { negative = true; break; }
            }
            if (negative) mustNot.add(s); else mustDo.add(s);
        }
        if (mustDo.isEmpty()) {
            mustDo.add("按下面「可直接复制的实现」原样落地，不要自行放宽其中的校验。");
        }

        List<String> when = new ArrayList<>();
        if (role != null) when.add("当你要改动的逻辑属于「" + firstSentence(role) + "」这一块、需要复用已验证做法时。");
        if (pattern != null) when.add("当你需要实现「" + pattern + "」这类能力，且项目里还没有等价实现时。");
        when.add("适用区域：" + area + " / 语言：" + orDefault(h.getLanguage(), "text")
                + "。区域不同就只搬设计，不搬语法。");

        List<String> checklist = List.of(
                "把上面的实现落到独立文件（类/模块/组合式函数），不要塞进 Controller、入口函数或视图组件。",
                "在调用点替换原有实现，保持对外签名不变，避免同时改动调用方。",
                "按「先搜一遍」确认没有第二份等价实现留在项目里。",
                "按「验证」逐条自检；不通过就回退，不要带着半成品提交。");

        List<String> targets = grepTargets(h);
        List<String> verify = new ArrayList<>(List.of(
                "正常路径：按原实现的行为跑通一次。",
                "非法输入：按你的接口形态明确拒绝（HTTP 4xx、抛业务异常、或返回 false 都行），"
                        + "但不得静默放行，也不得把可预期的拒绝变成 500。"));
        // 反向用例从约束里推出来：通用清单证明不了「关键约束」真的成立
        String corpus = title + " " + orDefault(role, "") + " " + orDefault(reason, "")
                + " " + orDefault(pattern, "");
        verify.addAll(derivedVerify(corpus));
        // 有些约束改坏了功能用例照样全绿（常量时间比较、URL-safe 编码），只能静态核对
        verify.addAll(staticChecks(corpus));
        verify.add(targets.isEmpty()
                ? "调用点：确认所有调用方已跟随改动（没有可搜索的类名，从原路径入手逐个看）。"
                : "调用点：用上面的 rg 命令确认所有调用方已跟随改动；测试文件建议命名为含「"
                        + targets.get(0) + "」的名字。");
        verify.add(testHint(h.getLanguage(), title));

        return new Parts(mustDo, mustNot, targets, when, checklist, verify);
    }

    private static String render(CodeHighlight h, String title, String slug, String description,
                                 String language, String ext, String snippet, String maskedClient,
                                 Parts p) {
        String role = orDefault(clean(h.getRole()), "（未记录）");
        List<String> tags = splitTags(h.getTags());
        int lines = snippet.isEmpty() ? 0 : snippet.split("\n", -1).length;

        StringBuilder sb = new StringBuilder();
        sb.append("---\n");
        sb.append("name: ").append(slug).append("\n");
        sb.append("description: \"").append(yaml(description)).append("\"\n");
        sb.append("area: ").append(orDefault(h.getArea(), "OTHER")).append("\n");
        sb.append("language: ").append(language).append("\n");
        sb.append("---\n\n");

        sb.append("# ").append(title).append("\n\n");
        sb.append("> 实现手册：照「关键约束」与「可直接复制的实现」落地，按「验证」自检。\n");
        sb.append("> 复用设计，不要照搬到与下面「出处与边界」不符的模块。\n\n");

        sb.append("## 它在系统里的位置\n\n").append(role).append("\n\n");
        sb.append("- 区域：").append(areaLabel(h.getArea())).append("\n");
        sb.append("- 语言：").append(language).append("\n");
        if (clean(h.getPattern()) != null) sb.append("- 手法：").append(clean(h.getPattern())).append("\n");
        if (!tags.isEmpty()) sb.append("- 标签：").append(String.join("、", tags)).append("\n");
        if (clean(h.getSourcePath()) != null) sb.append("- 原路径：").append(clean(h.getSourcePath())).append("\n");
        sb.append("- 来源：").append(maskedClient).append("（已脱敏）\n\n");

        sb.append("## 何时使用\n\n");
        for (String w : p.whenToUse()) sb.append("- ").append(w).append("\n");
        sb.append("- **不要用**：项目里已经有等价实现（先按「先搜一遍」确认），"
                + "或当前需求与「").append(title).append("」的约束不一致。\n\n");

        sb.append("## 关键约束（照做）\n\n");
        int i = 1;
        for (String s : p.mustDo()) sb.append(i++).append(". ").append(s).append("\n");
        sb.append('\n');

        sb.append("## 不要这样做\n\n");
        if (p.mustNot().isEmpty()) {
            sb.append("- 不要把它当通用模板套到无关模块；先确认「出处与边界」里的前提仍然成立。\n");
        } else {
            for (String s : p.mustNot()) sb.append("- ").append(s).append("\n");
        }
        sb.append('\n');

        List<String> missing = missingConstants(snippet);
        sb.append("## 接入前必须补齐\n\n");
        sb.append("这段是原实现的片段，照抄不一定能直接编译，先处理完再落地：\n\n");
        if (!missing.isEmpty()) {
            sb.append("- 常量 \u0060").append(String.join("\u0060、\u0060", missing))
                    .append("\u0060 在片段里只被使用、没有赋值 → 去原实现（见「它在系统里的位置」的原路径）确认取值，不要猜。\n");
        }
        if (!containsAny(snippet, "class ", "interface ", "enum ", "function ", "def ")) {
            sb.append("- 片段是方法级的，没有类声明与 import → 自己落成一个类/模块，补齐 import。\n");
        }
        if (Pattern.compile("==\\s*null\\s*\\?\\s*\"\"\\s*:").matcher(snippet).find()) {
            sb.append("- \u0060== null ? \"\"\u0060 **不是兜底**：把空串交给强类型构造器或加解密 API 会直接抛异常")
                    .append("（例如 SecretKeySpec 报 Empty key），配好之后在 web 层就是 500。")
                    .append("要的是「配置缺失就拒绝启动」，不是把空串传下去。\n");
        }
        sb.append("- 空值兜底与边界语义（null 入参、是否含等号、时钟偏移）这份资料不替你定：")
                .append("按业务选择，并写进测试锁定，别让调用方各自猜。这样选会影响与既有数据的互认，")
                .append("改之前先确认线上是否已有签发的直链在跑。\n\n");

        sb.append("## 可直接复制的实现\n\n");
        sb.append("\u0060\u0060\u0060").append(ext).append('\n').append(snippet).append('\n');
        sb.append("\u0060\u0060\u0060\n\n");

        sb.append("## 先搜一遍\n\n");
        if (p.grepTargets().isEmpty()) {
            sb.append("这段没有可直接搜索的类名/函数名（片段里只有语言内置类型），别硬搜。\n\n");
            sb.append("改按原路径（见「它在系统里的位置」）确认项目里是否已有同类实现：先按文件名找，")
                    .append("再用「").append(orDefault(clean(h.getPattern()), clean(h.getTitle())))
                    .append("」这类业务词搜注释与文档。\n\n");
        } else {
            sb.append("先确认项目里没有等价实现，有就复用而不是再造：\n\n");
            sb.append("\u0060\u0060\u0060bash\nrg -n \"").append(String.join("|", p.grepTargets()))
                    .append("\"\n\u0060\u0060\u0060\n\n");
        }

        sb.append("## 接入步骤\n\n");
        i = 1;
        for (String s : p.checklist()) sb.append(i++).append(". ").append(s).append("\n");
        sb.append('\n');

        sb.append("## 验证\n\n");
        for (String s : p.verify()) sb.append("- [ ] ").append(s).append("\n");
        sb.append('\n');

        sb.append("## 出处与边界\n\n");
        sb.append("共 ").append(lines).append(" 行，来自 ").append(maskedClient)
                .append(" 的").append(areaLabel(h.getArea())).append("代码。\n");
        if (clean(h.getSourcePath()) != null) {
            sb.append("原路径：").append(clean(h.getSourcePath()))
                    .append("（要确认常量取值、补齐 import 或核对边界语义时回这里看原实现）\n");
        }
        sb.append("「关键约束」里的判断是原实现的选择，不是通用结论；换场景前先确认前提仍然成立。\n");
        return sb.toString();
    }

    private static List<String> grepTargets(CodeHighlight h) {
        Set<String> out = new LinkedHashSet<>();
        String[] sources = {h.getSnippet(), h.getReason(), h.getRole()};
        // 词边界很关键：没有 (?<![A-Za-z0-9_]) 时 ttlSeconds 会被切成 "Seconds"，
        // rg 一跑命中整库，Agent 拿到的搜索目标就废了。
        Pattern camel = Pattern.compile("(?<![A-Za-z0-9_])[A-Z][A-Za-z0-9]{4,}");
        Pattern method = Pattern.compile("(?<![A-Za-z0-9_])[A-Z][A-Za-z0-9]*\\.[a-zA-Z_][A-Za-z0-9_]*");
        for (String s : sources) {
            if (s == null) continue;
            Matcher dm = method.matcher(s);
            while (dm.find() && out.size() < 8) {
                String v = dm.group();
                String owner = v.contains(".") ? v.substring(0, v.indexOf('.')) : v;
                // Class.method 只在 Class 是本项目自己的类型时才有搜索价值
                if (v.length() <= 60 && !NOISE.contains(v) && !NOISE.contains(owner)) out.add(v);
            }
            Matcher m = camel.matcher(s);
            while (m.find() && out.size() < 8) {
                String v = m.group();
                if (!NOISE.contains(v)) out.add(v);
            }
        }
        // 找不到项目自己的标识符就返回空：把中文标题塞进 rg 命令只会给出一条永远搜不到的假线索
        List<String> list = new ArrayList<>(out);
        return list.size() > 6 ? list.subList(0, 6) : list;
    }

    /** 按约束里的关键词反推一条可直接执行的反向用例；推不出来就不编。 */
    private static List<String> derivedVerify(String corpus) {
        List<String> out = new ArrayList<>();
        if (containsAny(corpus, "签名", "验签", "HMAC", "hmac")) {
            out.add("篡改：改动签名本身，或改动它覆盖的参数（如 id）但沿用原签名 → 必须被拒绝");
        }
        if (containsAny(corpus, "过期", "有效期", "expires")) {
            out.add("过期：过期后访问 → 拒绝；把过期时间改大但沿用原签名 → 同样拒绝，否则等于没绑定");
        }
        if (containsAny(corpus, "权限", "越权", "403", "数据域", "scope", "隔离")) {
            out.add("越权：用无权身份访问 → 403，且不得用不同错误信息区分「不存在」与「无权限」");
        }
        if (containsAny(corpus, "加密", "解密", "AES", "AEAD", "密文", "GCM")) {
            out.add("篡改密文或 IV → 解密必须失败，不得返回明文或半明文");
        }
        if (containsAny(corpus, "穿越", "路径", "上传", "解包", "zip")) {
            out.add("路径穿越：输入 ../ 与绝对路径 → 必须被拒绝，且不得落盘到目标目录之外");
        }
        if (containsAny(corpus, "锁", "并发", "单飞", "幂等", "重复提交")) {
            out.add("并发：同时触发两次 → 只有一次真正执行，另一次等待或复用结果");
        }
        // 只有「脱敏/日志/密钥」才算脱敏约束；单独出现 token 常常只是「不存 token」，是另一件事
        if (containsAny(corpus, "脱敏", "日志", "密钥", "accessKey", "secret")) {
            out.add("脱敏：构造一次会打日志的失败路径 → 日志里不得出现原始凭据或客户真名");
        }
        return out.size() > 4 ? out.subList(0, 4) : out;
    }

    /** 功能用例区分不了的约束：只能靠读代码/看字符集核对。 */
    private static List<String> staticChecks(String corpus) {
        List<String> out = new ArrayList<>();
        if (containsAny(corpus, "常量时间", "时序", "isEqual", "比较")) {
            out.add("静态核对（功能用例抓不到）：比较必须走常量时间的实现（如 MessageDigest.isEqual）。"
                    + "换成 String.equals / Arrays.equals 返回值一模一样，跑用例全绿，只能靠读代码确认");
        }
        if (containsAny(corpus, "Base64", "base64", "padding", "URL-safe", "url-safe")) {
            out.add("静态核对（功能用例抓不到）：输出字符集只含 [A-Za-z0-9_-] 且不含 '='。"
                    + "换成带 padding 的标准 Base64，sign/verify 自己往返照样通过");
        }
        if (containsAny(corpus, "空值", "null", "兜底")) {
            out.add("静态核对：空值路径是明确拒绝（抛业务异常 / 返回 false），不是把空串或 null 交给构造器");
        }
        return out.size() > 3 ? out.subList(0, 3) : out;
    }

    /** 片段里引用了、但没在本片段里赋值的常量。没有就在文档里说「不用补」。 */
    private static List<String> missingConstants(String snippet) {
        if (snippet == null || snippet.isBlank()) return List.of();
        String code = snippet.replaceAll("\"([^\"\\\\]|\\\\.)*\"", "\"\"");
        Set<String> out = new LinkedHashSet<>();
        Matcher m = CONST.matcher(code);
        while (m.find()) {
            String name = m.group();
            if ("TODO".equals(name) || "NULL".equals(name) || "TRUE".equals(name) || "FALSE".equals(name)) continue;
            if (Pattern.compile("\\b" + Pattern.quote(name) + "\\s*=").matcher(code).find()) continue;
            out.add(name);
            if (out.size() >= 5) break;
        }
        return new ArrayList<>(out);
    }

    private static boolean containsAny(String s, String... keys) {
        if (s == null) return false;
        for (String k : keys) if (s.contains(k)) return true;
        return false;
    }

    private static List<String> sentences(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        for (String raw : text.split("[。；;！!？?\\n]")) {
            String s = raw.trim().replaceAll("^[0-9]+[.、]\\s*", "");
            if (s.length() >= 4) out.add(s);
            if (out.size() >= 6) break;
        }
        return out;
    }

    private static String firstSentence(String text) {
        List<String> s = sentences(text);
        String out = s.isEmpty() ? orDefault(text, "生产验证过的实现") : s.get(0);
        if (out.length() > 80) out = out.substring(0, 80) + "…";
        return out.endsWith("。") ? out : out + "。";
    }

    private static String testHint(String language, String title) {
        String lang = language == null ? "text" : language.trim().toLowerCase();
        String hint = switch (lang) {
            case "java" -> "mvn -q test（或先补一条覆盖该分支的单测再跑）";
            case "js", "javascript", "ts", "typescript", "vue", "tsx", "jsx" -> "npm run build && 手动走一遍触发路径（前端没有网络请求也算通过）";
            case "py", "python" -> "pytest -q -k " + title.replaceAll("\\s+", "_");
            case "go" -> "go test ./...";
            default -> "跑一次能覆盖该分支的构建或测试命令";
        };
        return "构建/测试：" + hint + "。";
    }

    private static List<String> splitTags(String tags) {
        List<String> out = new ArrayList<>();
        if (tags == null || tags.isBlank()) return out;
        for (String t : tags.split(",")) {
            String v = clean(t);
            if (v != null) out.add(v);
        }
        return out;
    }

    private static String areaLabel(String area) {
        if (area == null) return "其他";
        return switch (area.trim().toUpperCase()) {
            case "FRONTEND" -> "前端";
            case "BACKEND" -> "后端";
            default -> "其他";
        };
    }

    private static String yaml(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String esc(String s) {
        return s == null ? "" : s.replace("|", "\\|");
    }

    private static String shorten(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }

    private static String orDefault(String s, String d) {
        return s == null || s.isBlank() ? d : s;
    }

    private static void put(ZipOutputStream zos, String name, String content) throws IOException {
        ZipEntry e = new ZipEntry(name);
        e.setTimeLocal(java.time.LocalDateTime.of(2026, 1, 1, 0, 0));
        zos.putNextEntry(e);
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }
}
