package com.crm.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.crm.common.BizException;
import com.crm.security.CurrentUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * 对话主循环：模型可能先说话、再调工具、再说话，直到收敛。
 *
 * 三条边界直接照搬 doc-nexus engine.py 的教训：
 * ① 工具结果必须以 role=tool 回填且带 tool_call_id，否则模型会反复调同一个工具；
 * ② 被拒绝的工具也要回一句人话，只给错误码模型会重试；
 * ③ 轮数必须封顶（默认 3），否则工具链可能永不收敛。
 */
@Service
public class AgentEngine {

    private static final Logger log = LoggerFactory.getLogger(AgentEngine.class);

    private static final int MAX_ROUNDS = 3;

    private static final String SYSTEM_PROMPT = """
            你是「客户交付中枢」里的 AI 助手，服务于一个做 MES/ERP 工业软件交付的团队。

            你的职责：
            - 基于当前客户的需求、合同、代码仓库、资料库回答提问
            - 需要具体数据时调用工具，不要凭印象编造
            - 用中文回答，简洁、可执行，不要空话

            重要约束：
            - 你只能看到「当前客户」的数据，不同客户之间互相隔离
            - 查不到就说查不到，不要虚构需求、金额或文件名
            - 回答涉及数字（金额、需求数、工作量）时必须来自工具结果
            """;

    private final LlmClient llm;
    private final CrmTools tools;
    private final ObjectMapper json = new ObjectMapper();

    public AgentEngine(LlmClient llm, CrmTools tools) {
        this.llm = llm;
        this.tools = tools;
    }

    public record TurnResult(String text, int rounds, List<String> toolsUsed) {
    }

    /**
     * 跑一轮完整对话。
     * @param clientId 当前客户（所有工具都会做权限校验）
     * @param history  历史消息（role/content 的 Map 列表）
     * @param question 本轮用户提问
     */
    public TurnResult runTurn(Long clientId, List<Map<String, Object>> history, String question) {
        return runTurn(clientId, history, question, false, false);
    }

    /**
     * @param webSearch 智能搜索：映射到 DashScope enable_search
     * @param thinking  深度思考：映射到 DashScope enable_thinking
     */
    public TurnResult runTurn(Long clientId, List<Map<String, Object>> history, String question,
                              boolean webSearch, boolean thinking) {
        CurrentUser.assertCanRead(clientId);
        if (!llm.enabled()) {
            throw new BizException(HttpStatus.SERVICE_UNAVAILABLE, "AI 未配置");
        }

        List<Map<String, Object>> messages = new ArrayList<>();
        messages.add(msg("system", buildSystemPrompt(clientId, webSearch, thinking)));

        if (history != null) {
            for (Map<String, Object> h : history) {
                Object role = h.get("role");
                Object content = h.get("content");
                if (role == null || content == null) continue;
                String r = String.valueOf(role);
                // 只接受 user/assistant，system 与 tool 由服务端生成
                if (!"user".equals(r) && !"assistant".equals(r)) continue;
                messages.add(msg(r, String.valueOf(content)));
            }
        }
        messages.add(msg("user", question));

        List<Map<String, Object>> toolSchemas = tools.schemas();
        List<String> used = new ArrayList<>();
        int rounds = 0;

        while (rounds < MAX_ROUNDS) {
            rounds++;
            JsonNode resp = llm.chat(messages, toolSchemas, webSearch, thinking);

            JsonNode choices = resp.path("choices");
            if (!choices.isArray() || choices.isEmpty()) {
                throw new BizException(HttpStatus.BAD_GATEWAY, "AI 返回内容为空");
            }
            JsonNode message = choices.get(0).path("message");
            JsonNode toolCalls = message.path("tool_calls");

            // 没有工具调用 = 收敛
            if (!toolCalls.isArray() || toolCalls.isEmpty()) {
                String content = message.path("content").asText("");
                return new TurnResult(content, rounds, used);
            }

            // 把 assistant 的 tool_calls 原样回填（缺这步模型会重复调用）
            Map<String, Object> assistantMsg = new LinkedHashMap<>();
            assistantMsg.put("role", "assistant");
            String content = message.path("content").asText("");
            assistantMsg.put("content", content.isEmpty() ? null : content);
            assistantMsg.put("tool_calls", json.convertValue(toolCalls, List.class));
            messages.add(assistantMsg);

            // 逐个执行工具，结果以 role=tool 回填
            for (JsonNode call : toolCalls) {
                String callId = call.path("id").asText();
                String fnName = call.path("function").path("name").asText();
                String rawArgs = call.path("function").path("arguments").asText("{}");

                Map<String, Object> args = new HashMap<>();
                try {
                    JsonNode argNode = json.readTree(rawArgs);
                    argNode.fields().forEachRemaining(e ->
                            args.put(e.getKey(), json.convertValue(e.getValue(), Object.class)));
                } catch (Exception e) {
                    log.warn("工具参数解析失败 {}: {}", fnName, rawArgs);
                }

                used.add(fnName);
                String result = tools.run(fnName, args, clientId);

                Map<String, Object> toolMsg = new LinkedHashMap<>();
                toolMsg.put("role", "tool");
                toolMsg.put("tool_call_id", callId);
                toolMsg.put("content", result);
                messages.add(toolMsg);
            }
        }

        // 轮数用完：让模型基于已有工具结果做最后总结
        messages.add(msg("system", "已达到最大工具调用轮数。请基于已获得的信息直接回答用户，不要再调用工具。"));
        JsonNode finalResp = llm.chat(messages, List.of(), webSearch, thinking);
        String text = finalResp.path("choices").path(0).path("message").path("content").asText("");
        return new TurnResult(text, rounds, used);
    }

    /**
     * 系统提示词按能力开关动态拼。
     * 之前写死「只回答当前客户数据」，导致开了智能搜索模型仍然拒绝外部问题。
     */
    private String buildSystemPrompt(Long clientId, boolean webSearch, boolean thinking) {
        StringBuilder sb = new StringBuilder(SYSTEM_PROMPT);
        sb.append("\n当前客户 ID：").append(clientId)
          .append("（工具会自动限定在这个客户范围内）");

        if (webSearch) {
            sb.append("\n\n【已开启智能搜索】")
              .append("除了客户数据，你还可以回答行业趋势、政策法规、外部资讯、技术方案等通用问题，")
              .append("必要时联网检索后再回答。客户数据仍只用工具查，不要编造。");
        } else {
            sb.append("\n\n【未开启智能搜索】")
              .append("如果用户问的是客户数据之外的实时信息或行业趋势，")
              .append("直接说明「请先打开输入框下方的智能搜索开关」，不要凭空作答。");
        }

        if (thinking) {
            sb.append("\n\n【已开启深度思考】先梳理思路再作答；")
              .append("涉及多步推理或比较时，分点展开，不要一句话带过。");
        }

        return sb.toString();
    }

    private Map<String, Object> msg(String role, String content) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("role", role);
        m.put("content", content);
        return m;
    }
}