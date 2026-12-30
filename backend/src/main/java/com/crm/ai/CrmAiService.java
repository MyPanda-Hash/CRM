package com.crm.ai;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.crm.common.BizException;
import com.crm.entity.*;
import com.crm.mapper.*;
import com.crm.security.CurrentUser;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

@Service
public class CrmAiService {

    private final AiClient ai;
    private final RequirementMapper reqMapper;
    private final ContractMapper contractMapper;
    private final RepoMapper repoMapper;
    private final DocumentMapper docMapper;
    private final ClientNoteMapper noteMapper;
    private final ClientMapper clientMapper;
    private final ProjectMapper projectMapper;

    public CrmAiService(AiClient ai,
                        RequirementMapper reqMapper,
                        ContractMapper contractMapper,
                        RepoMapper repoMapper,
                        DocumentMapper docMapper,
                        ClientNoteMapper noteMapper,
                        ClientMapper clientMapper,
                        ProjectMapper projectMapper) {
        this.ai = ai;
        this.reqMapper = reqMapper;
        this.contractMapper = contractMapper;
        this.repoMapper = repoMapper;
        this.docMapper = docMapper;
        this.noteMapper = noteMapper;
        this.clientMapper = clientMapper;
        this.projectMapper = projectMapper;
    }

    private static final String SYSTEM_ANALYST = """
            你是一个 MES/ERP 工业软件交付团队的技术分析师。
            你的任务是阅读客户资料并给出结构化、可执行的分析结论。
            要求：
            1. 只依据提供的资料，不要编造不存在的客户信息。
            2. 用中文回答，简洁，避免空话。
            3. 需要列举时用短句，每条不超过 30 字。
            """;

    /** 客户全景分析：把该客户的需求/合同/代码/文档/微信聊天记录/备忘录汇总后交给模型 */
    public String analyzeClient(Long clientId) {
        CurrentUser.assertCanRead(clientId);
        if (!ai.enabled()) {
            throw new BizException(HttpStatus.SERVICE_UNAVAILABLE, "AI 未配置");
        }
        Client client = clientMapper.selectById(clientId);
        if (client == null) throw new BizException(HttpStatus.NOT_FOUND, "客户不存在");

        List<Project> projects = projectMapper.selectList(
                new QueryWrapper<Project>().eq("client_id", clientId));
        List<Requirement> reqs = reqMapper.selectList(
                new QueryWrapper<Requirement>().eq("client_id", clientId).orderByDesc("updated_at"));
        List<Contract> contracts = contractMapper.selectList(
                new QueryWrapper<Contract>().eq("client_id", clientId));
        List<Repo> repos = repoMapper.selectList(
                new QueryWrapper<Repo>().eq("client_id", clientId));
        List<Document> docs = docMapper.selectList(
                new QueryWrapper<Document>().eq("client_id", clientId).orderByDesc("updated_at").last("limit 30"));
        List<ClientNote> notes = noteMapper.selectList(
                new QueryWrapper<ClientNote>().eq("client_id", clientId)
                        .orderByDesc("pinned").orderByDesc("updated_at").last("limit 30"));

        StringBuilder sb = new StringBuilder();
        sb.append("【客户】").append(client.getName());
        if (client.getIndustry() != null) sb.append("（行业：").append(client.getIndustry()).append("）");
        sb.append("\n");

        sb.append("\n【项目 ").append(projects.size()).append(" 个】\n");
        for (Project p : projects) {
            sb.append("- ").append(p.getName());
            if (p.getPhase() != null) sb.append(" / ").append(p.getPhase());
            if (p.getStatus() != null) sb.append(" / ").append(p.getStatus());
            sb.append("\n");
        }

        sb.append("\n【需求 ").append(reqs.size()).append(" 条】\n");
        for (Requirement r : reqs) {
            sb.append("- [").append(r.getStatus()).append("/").append(r.getPriority()).append("] ")
              .append(r.getTitle());
            if (r.getDetail() != null && !r.getDetail().isBlank()) {
                sb.append("：").append(truncate(r.getDetail(), 120));
            }
            if (r.getNextStep() != null) sb.append("（下一步：").append(r.getNextStep()).append("）");
            sb.append("\n");
        }

        sb.append("\n【合同 ").append(contracts.size()).append(" 份】\n");
        for (Contract c : contracts) {
            sb.append("- ").append(c.getTitle());
            if (c.getAmount() != null) sb.append(" ").append(c.getAmount()).append(" 元");
            if (c.getStatus() != null) sb.append(" / ").append(c.getStatus());
            sb.append("\n");
        }

        sb.append("\n【代码仓库 ").append(repos.size()).append(" 个】\n");
        for (Repo r : repos) {
            sb.append("- ").append(r.getName());
            if (r.getTechStack() != null) sb.append("：").append(r.getTechStack());
            sb.append("\n");
        }

        sb.append(ClientEvidenceContext.documentsBlock(docs, ClientEvidenceContext.DOCUMENTS_BUDGET));
        sb.append(ClientEvidenceContext.notesBlock(notes, ClientEvidenceContext.NOTES_BUDGET));

        String prompt = """
                请基于以下客户资料（包括上传的微信聊天记录和客户备忘录），输出一份客户分析报告，严格按这个结构：
                资料正文里出现的事实要优先于标题、文件名里的推测；没有依据的内容不要写。

                ## 业务特征
                （3-5 条，这个客户的业务与技术要求有什么特点）

                ## 需求状况
                （需求集中在哪些模块，有多少未完成，风险点在哪）

                ## 交付风险
                （3 条以内，明确指出哪些地方可能出问题）

                ## 建议下一步
                （3 条以内，具体动作，不要泛泛而谈）

                客户资料：
                """ + sb;

        return ai.complete(SYSTEM_ANALYST, prompt);
    }

    /** 文档总结：对某个文档正文做摘要 */
    public String summarizeDocument(Long documentId) {
        Document doc = docMapper.selectById(documentId);
        if (doc == null) throw new BizException(HttpStatus.NOT_FOUND, "文档不存在");
        CurrentUser.assertCanRead(doc.getClientId());
        if (!ai.enabled()) throw new BizException(HttpStatus.SERVICE_UNAVAILABLE, "AI 未配置");

        String body = doc.getContentText();
        if (body == null || body.isBlank()) {
            throw new BizException("该文件没有可提取的正文（目前仅支持纯文本类文件）");
        }

        String prompt = """
                请总结这份客户文档，按以下结构输出：
                
                ### 一句话结论
                ### 关键条目（最多 8 条，每条一行）
                ### 提到的需求点（如果没有写「无」）
                ### 需要注意的风险或待确认事项
                
                文档标题：%s
                文档正文：
                %s
                """.formatted(doc.getTitle(), truncate(body, 12000));

        return ai.complete(SYSTEM_ANALYST, prompt);
    }

    /** 需求整理：从文档正文里抽取结构化需求条目（返回 markdown 列表） */
    public String extractRequirements(Long documentId) {
        Document doc = docMapper.selectById(documentId);
        if (doc == null) throw new BizException(HttpStatus.NOT_FOUND, "文档不存在");
        CurrentUser.assertCanRead(doc.getClientId());
        if (!ai.enabled()) throw new BizException(HttpStatus.SERVICE_UNAVAILABLE, "AI 未配置");

        String body = doc.getContentText();
        if (body == null || body.isBlank()) {
            throw new BizException("该文件没有可提取的正文");
        }

        String prompt = """
                从下面的客户文档中抽取需求条目。输出 JSON 数组，不要任何解释文字、不要 markdown 代码块：
                [{"title":"需求标题(不超过30字)","detail":"具体要求","priority":"HIGH|MEDIUM|LOW","reqType":"NEW|CHANGE|DEFECT"}]
                如果抽不出需求，返回 []。
                
                文档标题：%s
                文档正文：
                %s
                """.formatted(doc.getTitle(), truncate(body, 12000));

        return ai.complete(SYSTEM_ANALYST, prompt);
    }

    /** 客户范围内的自由对话 */
    public String chat(Long clientId, String question) {
        CurrentUser.assertCanRead(clientId);
        if (!ai.enabled()) throw new BizException(HttpStatus.SERVICE_UNAVAILABLE, "AI 未配置");
        Client client = clientMapper.selectById(clientId);
        if (client == null) throw new BizException(HttpStatus.NOT_FOUND, "客户不存在");

        List<Requirement> reqs = reqMapper.selectList(
                new QueryWrapper<Requirement>().eq("client_id", clientId).last("limit 50"));

        StringBuilder ctx = new StringBuilder("当前客户：").append(client.getName()).append("\n");
        if (!reqs.isEmpty()) {
            ctx.append("该客户已有需求（部分）：\n");
            for (Requirement r : reqs) {
                ctx.append("- [").append(r.getStatus()).append("] ").append(r.getTitle()).append("\n");
            }
        }

        return ai.complete(
                SYSTEM_ANALYST + "\n以下是你可以参考的客户上下文：\n" + ctx,
                question);
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max) + "…（已截断）";
    }
}
