package com.crm.ai;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.crm.common.BizException;
import com.crm.entity.CodeHighlight;
import com.crm.mapper.CodeHighlightMapper;
import com.crm.security.CurrentUser;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Agent 开发资料：读库 → 生成 Skill 文件 → 打包下载或落盘。
 *
 * 落盘目录默认 ~/.dsh/skills（可用 CRM_AGENT_SKILLS_DIR 覆盖），只写
 * <skills-dir>/<skill-name>/SKILL.md 与 snippets/，不往 skills 根目录塞别的文件——
 * 根目录出现没有 SKILL.md 的目录/文件会让技能加载器报无效技能。
 */
@Service
public class AgentDocService {

    private static final int MAX_EXPORT = 500;

    private final CodeHighlightMapper mapper;
    private final String skillsDir;

    public AgentDocService(CodeHighlightMapper mapper,
                           @Value("\u0024{crm.ai.skills-dir:}") String skillsDir) {
        this.mapper = mapper;
        this.skillsDir = skillsDir == null || skillsDir.isBlank()
                ? System.getProperty("user.home") + "/.dsh/skills"
                : skillsDir.trim();
    }

    public AgentDocs.Doc one(Long id) {
        CodeHighlight h = mapper.selectById(id);
        if (h == null) throw new BizException(HttpStatus.NOT_FOUND, "条目不存在");
        return AgentDocs.doc(h);
    }

    /** ids 为空表示导出整库；顺序按 id 升序，保证同样输入导出同样的包。 */
    public List<AgentDocs.Doc> many(List<Long> ids) {
        List<CodeHighlight> rows;
        if (ids == null || ids.isEmpty()) {
            QueryWrapper<CodeHighlight> qw = new QueryWrapper<>();
            qw.orderByAsc("id").last("limit " + MAX_EXPORT);
            rows = mapper.selectList(qw);
        } else {
            List<Long> clean = new ArrayList<>();
            for (Long id : ids) if (id != null && !clean.contains(id)) clean.add(id);
            rows = clean.isEmpty() ? List.of() : mapper.selectBatchIds(clean);
            rows.sort(Comparator.comparing(CodeHighlight::getId));
        }
        if (rows.isEmpty()) throw new BizException("没有可导出的条目");
        List<AgentDocs.Doc> out = new ArrayList<>();
        for (CodeHighlight h : rows) out.add(AgentDocs.doc(h));
        return out;
    }

    public Path skillsRoot() {
        return Path.of(skillsDir);
    }

    public Install install(List<Long> ids) {
        if (!CurrentUser.get().isAdmin()) {
            // 只有管理员能写服务器本机目录：普通用户能写就等于能改这台机器上的技能库
            throw new BizException(HttpStatus.FORBIDDEN, "只有管理员可以写入本机技能目录");
        }
        List<AgentDocs.Doc> docs = many(ids);
        List<String> written = AgentDocs.install(docs, skillsRoot());
        return new Install(skillsRoot().toAbsolutePath().toString(), docs.size(), written);
    }

    public record Install(String dir, int count, List<String> files) {
    }
}
