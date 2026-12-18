package com.crm.ai;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.crm.entity.*;
import com.crm.mapper.*;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * CRM 域工具集。设计直接照搬 doc-nexus 的 chat_tools：
 * 每个工具只读、参数扁平、返回可直接给模型看的紧凑文本。
 *
 * 边界（doc-nexus engine.py 的三条）：
 * ① 工具结果必须回填 role=tool + tool_call_id，否则模型会反复调同一个工具；
 * ② 被拒绝也要给人话，不要只给错误码；
 * ③ 任何工具都必须先过 clientId 权限校验。
 */
@Component
public class CrmTools {

    private final RequirementMapper reqMapper;
    private final ContractMapper contractMapper;
    private final RepoMapper repoMapper;
    private final DocumentMapper docMapper;
    private final ProjectMapper projectMapper;
    private final ClientMapper clientMapper;

    public CrmTools(RequirementMapper reqMapper, ContractMapper contractMapper,
                    RepoMapper repoMapper, DocumentMapper docMapper,
                    ProjectMapper projectMapper, ClientMapper clientMapper) {
        this.reqMapper = reqMapper;
        this.contractMapper = contractMapper;
        this.repoMapper = repoMapper;
        this.docMapper = docMapper;
        this.projectMapper = projectMapper;
        this.clientMapper = clientMapper;
    }

    /** OpenAI tools 数组 */
    public List<Map<String, Object>> schemas() {
        return List.of(
            tool("list_requirements",
                "查询当前客户的需求列表（只读）。可按状态过滤。当用户问「有哪些需求」「还有什么没做」时调用。",
                Map.of(
                    "status", prop("string", "状态过滤：PENDING待评估/ANALYZING方案中/DEVELOPING开发中/"
                        + "ACCEPTING待验收/DELIVERED已交付/CLOSED已关闭/DROPPED已放弃，留空查全部")
                ),
                List.of()),

            tool("get_requirement_detail",
                "查看某条需求的完整内容，包括详细说明、下一步、放弃原因（只读）。",
                Map.of("title_keyword", prop("string", "需求标题关键词，模糊匹配")),
                List.of("title_keyword")),

            tool("list_contracts",
                "查询当前客户的合同列表与金额合计（只读）。",
                Map.of(),
                List.of()),

            tool("list_repos",
                "查询当前客户的代码仓库、技术栈与部署环境（只读）。",
                Map.of(),
                List.of()),

            tool("list_documents",
                "查询当前客户的资料库文件清单（只读）。",
                Map.of(),
                List.of()),

            tool("search_documents",
                "在客户资料库的正文中全文检索（只读）。当用户问「哪个文件里提到过 X」时调用。",
                Map.of("keyword", prop("string", "检索关键词")),
                List.of("keyword")),

            tool("client_overview",
                "获取当前客户的整体概况：项目数、需求数、合同总额、代码库、资料数（只读）。",
                Map.of(),
                List.of())
        );
    }

    private Map<String, Object> tool(String name, String desc,
                                     Map<String, Object> props, List<String> required) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", props);
        if (!required.isEmpty()) {
            schema.put("required", required);
        }
        Map<String, Object> t = new LinkedHashMap<>();
        t.put("type", "function");
        Map<String, Object> fn = new LinkedHashMap<>();
        fn.put("name", name);
        fn.put("description", desc);
        fn.put("parameters", schema);
        t.put("function", fn);
        return t;
    }

    private Map<String, Object> prop(String type, String desc) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", type);
        m.put("description", desc);
        return m;
    }

    /** 执行工具。返回给模型看的紧凑文本；出错也返回人话而不是抛异常。 */
    public String run(String name, Map<String, Object> args, Long clientId) {
        try {
            return switch (name) {
                case "list_requirements" -> listRequirements(args, clientId);
                case "get_requirement_detail" -> getRequirementDetail(args, clientId);
                case "list_contracts" -> listContracts(clientId);
                case "list_repos" -> listRepos(clientId);
                case "list_documents" -> listDocuments(clientId);
                case "search_documents" -> searchDocuments(args, clientId);
                case "client_overview" -> overview(clientId);
                default -> "该工具不存在：" + name + "。可用的有 list_requirements、list_contracts、"
                        + "list_repos、list_documents、search_documents、client_overview。";
            };
        } catch (Exception e) {
            // 给人话，模型才知道换个办法；只给异常类名它会重试
            return "调用 " + name + " 时出错：" + e.getMessage() + "。请换一种方式获取信息，或直接告诉用户暂时查不到。";
        }
    }

    private String listRequirements(Map<String, Object> args, Long clientId) {
        QueryWrapper<Requirement> qw = new QueryWrapper<Requirement>().eq("client_id", clientId);
        Object status = args.get("status");
        if (status != null && !String.valueOf(status).isBlank()) {
            qw.eq("status", String.valueOf(status).trim().toUpperCase(Locale.ROOT));
        }
        List<Requirement> list = reqMapper.selectList(qw.orderByDesc("updated_at"));
        if (list.isEmpty()) {
            return "该客户目前没有符合条件的需求记录。";
        }
        StringBuilder sb = new StringBuilder("共 " + list.size() + " 条需求：\n");
        for (Requirement r : list) {
            sb.append("- [").append(r.getStatus()).append("/").append(r.getPriority()).append("] ")
              .append(r.getTitle());
            if (r.getNextStep() != null && !r.getNextStep().isBlank()) {
                sb.append("｜下一步：").append(r.getNextStep());
            }
            if (r.getWorkDays() != null) {
                sb.append("｜").append(r.getWorkDays()).append("人日");
            }
            sb.append("\n");
        }
        return sb.toString();
    }

    private String getRequirementDetail(Map<String, Object> args, Long clientId) {
        Object kw = args.get("title_keyword");
        if (kw == null || String.valueOf(kw).isBlank()) {
            return "请提供 title_keyword 参数（需求标题关键词）。";
        }
        List<Requirement> list = reqMapper.selectList(new QueryWrapper<Requirement>()
                .eq("client_id", clientId)
                .like("title", String.valueOf(kw).trim()));
        if (list.isEmpty()) {
            return "没有找到标题包含「" + kw + "」的需求。";
        }
        StringBuilder sb = new StringBuilder();
        for (Requirement r : list) {
            sb.append("标题：").append(r.getTitle()).append("\n");
            if (r.getDetail() != null) sb.append("说明：").append(r.getDetail()).append("\n");
            sb.append("状态：").append(r.getStatus()).append("｜优先级：").append(r.getPriority()).append("\n");
            if (r.getNextStep() != null) sb.append("下一步：").append(r.getNextStep()).append("\n");
            if (r.getDropReason() != null) sb.append("放弃原因：").append(r.getDropReason()).append("\n");
            sb.append("---\n");
        }
        return sb.toString();
    }

    private String listContracts(Long clientId) {
        List<Contract> list = contractMapper.selectList(
                new QueryWrapper<Contract>().eq("client_id", clientId).orderByDesc("signed_date"));
        if (list.isEmpty()) return "该客户目前没有合同记录。";
        double total = 0;
        StringBuilder sb = new StringBuilder();
        for (Contract c : list) {
            sb.append("- ").append(c.getTitle());
            if (c.getAmount() != null) {
                total += c.getAmount().doubleValue();
                sb.append("｜金额 ").append(c.getAmount()).append(" 元");
            }
            if (c.getSignedDate() != null) sb.append("｜签订 ").append(c.getSignedDate());
            sb.append("｜").append(c.getStatus()).append("\n");
        }
        sb.insert(0, "共 " + list.size() + " 份合同，金额合计 " + total + " 元：\n");
        return sb.toString();
    }

    private String listRepos(Long clientId) {
        List<Repo> list = repoMapper.selectList(
                new QueryWrapper<Repo>().eq("client_id", clientId));
        if (list.isEmpty()) return "该客户目前没有关联代码仓库。";
        StringBuilder sb = new StringBuilder("共 " + list.size() + " 个仓库：\n");
        for (Repo r : list) {
            sb.append("- ").append(r.getName());
            if (r.getTechStack() != null) sb.append("｜技术栈 ").append(r.getTechStack());
            if (r.getRepoUrl() != null) sb.append("｜").append(r.getRepoUrl());
            if (r.getDeployTarget() != null) sb.append("｜部署 ").append(r.getDeployTarget());
            sb.append("\n");
        }
        return sb.toString();
    }

    private String listDocuments(Long clientId) {
        List<Document> list = docMapper.selectList(
                new QueryWrapper<Document>().eq("client_id", clientId).orderByDesc("created_at"));
        if (list.isEmpty()) return "该客户资料库还没有文件。";
        StringBuilder sb = new StringBuilder("共 " + list.size() + " 份资料：\n");
        for (Document d : list) {
            sb.append("- ").append(d.getTitle())
              .append("（").append(d.getCategory()).append("，")
              .append(d.getSizeBytes() == null ? "未知大小" : (d.getSizeBytes() / 1024) + " KB")
              .append("）");
            if (d.getSummary() != null) sb.append("｜已有摘要");
            sb.append("\n");
        }
        return sb.toString();
    }

    private String searchDocuments(Map<String, Object> args, Long clientId) {
        Object kw = args.get("keyword");
        if (kw == null || String.valueOf(kw).isBlank()) {
            return "请提供 keyword 参数（检索关键词）。";
        }
        String keyword = String.valueOf(kw).trim();
        List<Document> list = docMapper.selectList(new QueryWrapper<Document>()
                .eq("client_id", clientId)
                .and(w -> w.like("title", keyword).or().like("content_text", keyword))
                .last("limit 10"));
        if (list.isEmpty()) {
            return "资料库正文里没有找到「" + keyword + "」。注意：目前只有纯文本类文件（txt/md/csv 等）入库了正文。";
        }
        StringBuilder sb = new StringBuilder("命中 " + list.size() + " 份资料：\n");
        for (Document d : list) {
            sb.append("- ").append(d.getTitle());
            String body = d.getContentText();
            if (body != null) {
                int at = body.indexOf(keyword);
                if (at >= 0) {
                    int from = Math.max(0, at - 60);
                    int to = Math.min(body.length(), at + keyword.length() + 120);
                    sb.append("｜片段：…").append(body, from, to).append("…");
                }
            }
            sb.append("\n");
        }
        return sb.toString();
    }

    private String overview(Long clientId) {
        Client c = clientMapper.selectById(clientId);
        if (c == null) return "客户不存在。";
        long reqs = reqMapper.selectCount(new QueryWrapper<Requirement>().eq("client_id", clientId));
        long contracts = contractMapper.selectCount(new QueryWrapper<Contract>().eq("client_id", clientId));
        long repos = repoMapper.selectCount(new QueryWrapper<Repo>().eq("client_id", clientId));
        long docs = docMapper.selectCount(new QueryWrapper<Document>().eq("client_id", clientId));
        long projects = projectMapper.selectCount(new QueryWrapper<Project>().eq("client_id", clientId));
        long pending = reqMapper.selectCount(new QueryWrapper<Requirement>()
                .eq("client_id", clientId).in("status", List.of("PENDING", "ANALYZING")));
        return "客户：" + c.getName()
                + "｜行业：" + (c.getIndustry() == null ? "未填" : c.getIndustry())
                + "\n项目 " + projects + " 个｜需求 " + reqs + " 条（待处理 " + pending + "）"
                + "｜合同 " + contracts + " 份｜代码库 " + repos + " 个｜资料 " + docs + " 份";
    }
}
