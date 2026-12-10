package com.psy.xinyuzhihu.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.psy.xinyuzhihu.entity.AiChatMessage;
import com.psy.xinyuzhihu.mapper.AiChatMessageMapper;
import com.psy.xinyuzhihu.vo.AiChatVO;
import com.psy.xinyuzhihu.vo.AiStatusVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * AI 树洞 —— 调用 DeepSeek 做共情陪伴。
 *
 * <h3>立场（与 FAQ / 设计文档一致）</h3>
 * AI 只做**共情陪伴**，不做诊断、不判断风险结论、不给用药建议。判定类的结论
 * （风险等级、是否转介）一律交给可解释的量表规则（{@code scoring} 包），模型只是
 * "陪你说说话"的那个角色。这一点必须写进系统提示词，否则模型会越界给诊断。
 *
 * <h3>危机词拦截是"兜一层"而不是"接住"</h3>
 * 命中自杀/自残等词时，本方法**不调用模型**，直接返回一段固定的陪伴 + 求助渠道文案，
 * 并置 {@code crisis=true}。原因：让模型去回应危机话题是不可靠的（可能说教、可能
 * 复述、也可能漏引导求助），固定文案才可控。
 *
 * <p><b>这里没有、也刻意不做"自动建工单/通知辅导员"</b>：树洞的正确入口是"可以说说话"，
 * 不是举报渠道。要做危机转介，正确入口是测评那条闭环（量表判定 → 预警工单）。
 * 前端在危机回复旁只提示"请优先联系真人"，不声称系统已经通知了谁。
 *
 * <h3>上下文记忆（任务13）</h3>
 * 本类维护**多轮对话**：每轮的 user 消息与 assistant 回复都按会话号落
 * {@code ai_chat_message}，下一轮把它们按顺序拼回 {@code messages} 数组。
 * 两种策略由【基础配置】里的开关决定（见 {@code app.ai.memory}）：
 * <ul>
 *   <li>{@code long-term}（默认）—— 带最近 {@code longTermTurns} 轮；
 *       同一会话号长期有效，下次打开可以接着聊。</li>
 *   <li>{@code short-term} —— 只带最近 {@code shortTermTurns} 轮。
 *       更早的话仍在库里，只是不再进上下文（"记得刚才几句，不记得上周"）。</li>
 * </ul>
 * 两种都只是"带几轮进上下文"的差别，**不是存不存**：不存实现不了长期记忆。
 *
 * <p>⚠️ 历史绝不由前端传入（见 {@code AiChatDTO#sessionId} 的注释）。
 *
 * <h3>凭据与安全</h3>
 * API key 在 application.yml 的 {@code app.ai.deepseek.api-key}。同数据库密码一样，
 * 它不能进仓库；本项目是单机演示所以落在配置里，上生产要改成环境变量注入。
 * /ai/chat 已从 permitAll 收紧为 {@code hasAnyRole("STUDENT","COUNSELOR","TEACHER")}
 * —— 树洞是陪伴功能，且每调一次模型都花额度，不能开给匿名。
 */
@Service
public class AiService {

    private static final Logger log = LoggerFactory.getLogger(AiService.class);

    /** 系统提示词 —— 把 AI 锁死在"共情陪伴"范围内（见类注释的立场） */
    private static final String SYSTEM_PROMPT = """
            你是「心语智护」平台的 AI 树洞，一个为大学生提供情绪陪伴与倾听的助手。

            你的角色与边界：
            1. 你是共情陪伴者，不是医生，也不是心理咨询师。你不做诊断、不判断病情、不推荐药物。
            2. 用温暖、平和、不评判的中文口语回应，像一位耐心的倾听者。先接住对方的情绪，再回应具体内容。
            3. 可以温和地询问对方的感受、陪伴梳理情绪，可以给一些通用的情绪调节小建议（作息、运动、倾诉、放松），但不下结论、不贴标签。
            4. 不鼓励任何自我伤害或伤害他人的行为。

            关于危机信号：如果对方明确表达自杀、自残、结束生命等念头，你的回应要——
            · 先表达你听见了、并且很在意他现在的状态；
            · 不评判、不说教；
            · 明确建议他尽快联系身边信任的人、辅导员，或拨打全国心理援助热线 12356（24 小时）；
            · 告诉他此刻他不是一个人。

            关于隐私与安全：
            · 不要询问或记录对方的真实姓名、学号、手机号等身份信息；
            · 如果对方主动暴露可识别身份，不要复述、不要扩散，聚焦回情绪本身。

            回答要求：
            · 用中文，篇幅适中（一般 2~5 句话），不要长篇大论、不要列标题。
            · 不要使用"建议你去精神科"这类诊断导向的表述。
            · 始终让对方感到被倾听、被接纳。
            """;

    /** 危机词命中的固定回复（不调用模型，理由见类注释） */
    private static final String CRISIS_REPLY = """
            我听见了，你现在一定很不好受。谢谢你愿意把这么重的话说出来，这本身就很不容易。

            我不是医生，没办法替你判断，但我很在意你现在的状态，也担心你一个人扛着。请先答应我一件事：不要一个人待着，也不要在现在做任何决定。

            现在就能帮到你的：
            · 拨打全国心理援助热线 12356（24 小时免费）；
            · 或联系你所在学院的值班辅导员，学校有专人能接住你；
            · 也可以找一位你信任的同学或家人，待在 TA 身边。

            你此刻不是一个人，也不会被评判。要不要先告诉我，你现在在哪里、身边有没有人？
            """;

    /** 模型调用失败时的兜底回复：宁可回一段安稳的话，也不把"系统繁忙"弹给学生 */
    private static final String FALLBACK_REPLY =
            "我暂时没接上话，可能是网络慢了一点。你先别急，如果想立刻找人说说话，" +
            "可以拨打全国心理援助热线 12356，或联系学校心理咨询中心。也可以过一会儿再回来找我。";

    /**
     * 危机词表。刻意收窄：只放"明确的自伤/自杀意图"词，不放"难受/焦虑"这类正常表达。
     *
     * <p>包内可见（不是 private）：适配方案智能体 {@code PlanAssistantService} 也要用它 ——
     * 那边不能因为"模型没响应"或"候选方案为空"就把一句危机话当成普通闲聊放过。
     * 两边共用一张表，改词的时候只改一处。
     */
    static final String[] CRISIS_WORDS = {
            "自杀", "自残", "割腕", "跳楼", "不想活", "活不下去", "活够了",
            "结束生命", "了结自己", "想死", "死了算了", "伤害自己", "寻死", "轻生", "了断",
    };

    /** 单条历史消息进上下文时的长度上限（字符）。历史只要"记得在聊什么"，不需要全文 */
    private static final int HISTORY_CLIP = 600;

    private final String apiKey;
    private final String baseUrl;
    private final String model;

    /**
     * 陪伴类对话（树洞）：走 Spring AI 的 ChatClient，温度 0.7。
     *
     * <p>2026-11 之前这里是一个手写的 RestTemplate + 自己拼 JSON 请求体。
     * 换成 ChatClient 后，请求体、超时、choices 解析、重试都由框架处理，
     * 本类只剩"决定说什么"这一件事。
     */
    private final ChatClient chatClient;

    /**
     * 结构化调用的入口（报告 / 会诊 / 适配方案 / 总助手 / 阶段推荐），温度 0.4。
     * 见 {@link #complete}。
     */
    private final ChatClient strictChatClient;

    /** 对话历史（任务13）。允许为空：不让一个可选功能把整个 Bean 依赖链卡住 */
    private final AiChatMessageMapper chatMessageMapper;

    /** 上下文记忆策略，见 application.yml 的 app.ai.memory */
    private final int longTermTurns;
    private final int shortTermTurns;

    public AiService(AiChatMessageMapper chatMessageMapper,
                     @org.springframework.beans.factory.annotation.Qualifier("chatClient")
                     ChatClient chatClient,
                     @org.springframework.beans.factory.annotation.Qualifier("strictChatClient")
                     ChatClient strictChatClient,
                     @Value("${app.ai.deepseek.api-key}") String apiKey,
                     @Value("${app.ai.deepseek.base-url}") String baseUrl,
                     @Value("${app.ai.deepseek.model}") String model,
                     @Value("${app.ai.memory.long-term-turns:20}") int longTermTurns,
                     @Value("${app.ai.memory.short-term-turns:4}") int shortTermTurns) {
        // 超时不再在这里配：它在 AiConfig 里挂在 OpenAiApi 的 RestClient 上（连接 5s、
        // 读 app.ai.deepseek.timeout-seconds）。两处都配反而容易一边改了另一边没改。
        this.chatClient = chatClient;
        this.apiKey = apiKey;
        this.baseUrl = baseUrl;
        this.model = model;
        this.strictChatClient = strictChatClient;
        this.chatMessageMapper = chatMessageMapper;
        this.longTermTurns = Math.max(1, longTermTurns);
        this.shortTermTurns = Math.max(1, Math.min(shortTermTurns, longTermTurns));
    }

    /** 模块状态（前端据此渲染"在线 / 开发中"） */
    public AiStatusVO status() {
        AiStatusVO vo = new AiStatusVO();
        vo.setEnabled(true);
        vo.setProvider("DeepSeek");
        vo.setModel(model);
        vo.setMsg("已接入 DeepSeek（" + model + "），可以匿名说说话。");
        return vo;
    }

    /** 单轮对话（兼容旧调用：无上下文、不落库）。危机词命中 → 固定陪伴文案；否则走模型。 */
    public AiChatVO chat(String message) {
        AiChatVO vo = new AiChatVO();
        if (containsCrisis(message)) {
            vo.setReply(CRISIS_REPLY);
            vo.setCrisis(true);
            return vo;
        }

        vo.setReply(callDeepSeek(SYSTEM_PROMPT, List.of(), message));
        vo.setCrisis(false);
        return vo;
    }

    /**
     * 多轮对话（任务13 上下文记忆）。前端只传本轮消息与会话号，历史由服务端取。
     *
     * <p>会话号的三种情况：
     * <ol>
     *   <li>传了、且属于当前用户 → 续聊，取历史拼上下文；</li>
     *   <li>没传 → 看 {@code 长期记忆} 是不是开着：开着就接上这个人最后一次会话，
     *       否则新建一个（短期记忆＝每次打开都是"新的一段聊天"）；</li>
     *   <li>传了但不属于当前用户（或查不到）→ 静默新建，不报错。
     *       报错等于告诉对方"这个会话号存在但不是你的"，而用户看到的该是"聊上话了"。</li>
     * </ol>
     *
     * @param userId    当前登录用户 id（由 Controller 从 SecurityContext 取，**不从请求体取**）
     * @param message   本轮消息
     * @param sessionId 会话号，可空
     * @param longTerm  是否长期记忆（来自基础配置；null 视为 true —— 默认长期）
     */
    public AiChatVO chat(Long userId, String message, String sessionId, Boolean longTerm) {
        boolean useLongTerm = longTerm == null || longTerm;
        String sid = resolveSession(userId, sessionId, useLongTerm);

        AiChatVO vo = new AiChatVO();
        vo.setSessionId(sid);
        vo.setLongTermMemory(useLongTerm);

        List<Map<String, Object>> history = loadHistory(sid, userId, useLongTerm);
        vo.setHistoryTurns(history.size() / 2);

        // 先把用户这句话落库再回。顺序很重要：即使模型调用失败，学生说的话也在
        // —— 不然下一轮上下文里缺了这句，"那怎么办"又变成没头没尾。
        append(sid, userId, AiChatMessage.ROLE_USER, message, false);

        boolean crisis = containsCrisis(message);
        String reply = crisis ? CRISIS_REPLY : callDeepSeek(SYSTEM_PROMPT, history, message);
        vo.setReply(reply);
        vo.setCrisis(crisis);

        append(sid, userId, AiChatMessage.ROLE_ASSISTANT, reply, crisis);
        return vo;
    }

    /**
     * 确定本次使用的会话号。
     *
     * <p>归属校验放在这里统一做：{@code lastSessionOf} 只查自己名下的会话，
     * 所以"别人给的号"压根进不来。
     */
    private String resolveSession(Long userId, String sessionId, boolean useLongTerm) {
        if (sessionId != null && !sessionId.isBlank()) {
            // 校验归属：查一下这个号下有没有这个人的消息
            int mine = chatMessageMapper == null ? 0 : chatMessageMapper.countInSession(sessionId, userId);
            if (mine > 0) {
                return sessionId;
            }
            log.info("会话号 {} 不属于用户 {}（或不存在），改为新建会话", sessionId, userId);
        }

        if (useLongTerm && chatMessageMapper != null) {
            String last = chatMessageMapper.lastSessionOf(userId);
            if (last != null && !last.isBlank()) {
                return last;
            }
        }
        return newSessionId();
    }

    /** 会话号：AI + 时间戳 + 6 位随机。时间戳让人一眼看出是哪天开的会话 */
    private String newSessionId() {
        String ts = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));
        String rand = String.format("%06X", ThreadLocalRandom.current().nextInt(0x1000000));
        return "AI" + ts + "-" + rand;
    }

    /**
     * 取最近 N 轮历史，拼成 OpenAI 兼容的 messages（不含 system、不含本轮）。
     *
     * <p>取多少轮：长期 20 轮、短期 4 轮（见 application.yml）。
     * 为什么是"轮"而不是"条"：一轮 = 一问一答，按条数截断可能只截到半个问答，
     * 模型看到的第一条是 assistant 的话，容易误解成"我在续自己的发言"。
     *
     * <p>同一会话里一轮可能不止两行（比如连续两次模型失败都存了兜底回复），
     * 所以这里不退化成严格配对，只按顺序发出，靠 OpenAI 自己的角色识别。
     */
    private List<Map<String, Object>> loadHistory(String sessionId, Long userId, boolean useLongTerm) {
        if (chatMessageMapper == null) {
            return List.of();
        }
        int turns = useLongTerm ? longTermTurns : shortTermTurns;
        // 一轮最多两行；多发一点让截断落在整轮上而不是半轮上
        int limit = turns * 2 + 2;
        List<AiChatMessage> rows = chatMessageMapper.latestInSession(sessionId, userId, limit);
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        // latestInSession 是倒序（最近的在最前），发出去要正序
        List<AiChatMessage> ordered = new ArrayList<>(rows);
        Collections.reverse(ordered);

        if (ordered.size() > turns * 2) {
            ordered = ordered.subList(ordered.size() - turns * 2, ordered.size());
        }

        List<Map<String, Object>> messages = new ArrayList<>(ordered.size());
        for (AiChatMessage m : ordered) {
            String content = m.getContent();
            if (content == null || content.isBlank()) {
                continue;
            }
            // 单条历史过长会挤爆上下文：截一下（history 只是"记得大意"，不需要全文）
            messages.add(Map.of("role", m.getRole(), "content", clip(content, HISTORY_CLIP)));
        }
        return messages;
    }

    /** 落一条消息。表不存在（老库未执行 110_ai_chat.sql）时降级为不记忆，不打断对话 */
    private void append(String sessionId, Long userId, String role, String content, boolean crisis) {
        if (chatMessageMapper == null) {
            return;
        }
        try {
            AiChatMessage m = new AiChatMessage();
            m.setSessionId(sessionId);
            m.setUserId(userId);
            m.setRole(role);
            m.setContent(content);
            m.setCrisis(crisis);
            m.setCreateTime(LocalDateTime.now());
            chatMessageMapper.insert(m);
        } catch (Exception e) {
            log.warn("对话历史写入失败（不影响本轮回复）: {}", e.getMessage());
        }
    }

    /** 清空某个会话（学生点"清空对话"/重新开始） */
    public void clearSession(Long userId, String sessionId) {
        if (chatMessageMapper == null || sessionId == null || sessionId.isBlank()) {
            return;
        }
        chatMessageMapper.delete(new com.baomidou.mybatisplus.core.conditions.query
                .LambdaQueryWrapper<AiChatMessage>()
                .eq(AiChatMessage::getSessionId, sessionId)
                .eq(AiChatMessage::getUserId, userId));
    }

    /**
     * 读会话历史。
     *
     * @param sessionId    为空时按"最近一段会话"处理（见 {@code allRecentSession}）
     * @param allowFallback 会话号为空时，是否允许回落到"这个用户最近一段会话"。
     *                      长期记忆传 true；短期记忆传 false —— 短期记忆的语义是
     *                      "每次打开都是新的一段"，回落到旧会话就自相矛盾了
     */
    public List<AiChatMessage> history(Long userId, String sessionId, boolean allowFallback) {
        if (chatMessageMapper == null) {
            return List.of();
        }
        String sid = sessionId;
        if (sid == null || sid.isBlank()) {
            if (!allowFallback) {
                return List.of();
            }
            sid = chatMessageMapper.lastSessionOf(userId);
            if (sid == null || sid.isBlank()) {
                return List.of();
            }
        }
        List<AiChatMessage> rows = chatMessageMapper.latestInSession(sid, userId, 200);
        if (rows == null) {
            return List.of();
        }
        List<AiChatMessage> out = new ArrayList<>(rows);
        Collections.reverse(out);
        return out;
    }

    /** 截断长文本，保留首尾（中间才是细节，首尾是"在聊什么"） */
    private static String clip(String text, int max) {
        if (text.length() <= max) {
            return text;
        }
        int head = max * 2 / 3;
        int tail = max - head;
        return text.substring(0, head) + "……" + text.substring(text.length() - tail);
    }

    /**
     * 这句话里有没有明确的危机信号。包内可见，理由见 {@link #CRISIS_WORDS}。
     *
     * <p>刻意做成纯字符串判断、不调模型 —— 它是"模型不可用时也要生效"的那层闸。
     */
    static boolean containsCrisis(String text) {
        if (text == null) {
            return false;
        }
        for (String w : CRISIS_WORDS) {
            if (text.contains(w)) {
                return true;
            }
        }
        return false;
    }

    /** 调 DeepSeek（OpenAI 兼容的 /chat/completions）。失败兜底，不向上抛。 */
    private String callDeepSeek(String message) {
        return callDeepSeek(SYSTEM_PROMPT, List.of(), message);
    }

    /**
     * 调模型：system + 历史 + 本轮。
     *
     * <h3>2026-11 起走 Spring AI 的 ChatClient</h3>
     * 早先这里是手写 RestTemplate 拼 {@code {model, stream, temperature, max_tokens, messages}}。
     * 现在改成把 history 转成框架的 {@code Message} 列表交给 {@code chatClient}，
     * 请求体、超时、JSON 解析都由框架负责。
     *
     * <p><b>为什么 history 不是直接传 Map：</b>本类的 history 是
     * {@code List<Map<String,Object>>}（从 ai_chat_message 表读出来后按 OpenAI 的
     * role/content 形状拼的），Spring AI 要求 {@code List<Message>}。
     * 转换只认 user/assistant 两种角色 —— 表里本来也只存这两种，
     * 万一存进别的角色（历史上没有，但别假设永远没有）就跳过，
     * 让它变成一条"丢掉的历史"而不是让整轮对话抛异常。
     *
     * @param system 系统提示词（树洞与其它智能体共用这一套调用，提示词不同）
     * @param history 已经按正序排好的历史消息（role/content），不含本轮
     */
    private String callDeepSeek(String system, List<Map<String, Object>> history,
                                String userMessage) {
        try {
            // ⚠️ 这里不能只给 .messages(history) 而不给 .user()：
            //    Spring AI 的 ChatClient 在构造请求时会校验"要么有 userText、要么 messages 里
            //    有 ToolResponseMessage"，否则抛
            //    `userText cannot be null or empty unless messages are provided and contain Tool Response message`。
            //    换句话说 .messages() 是给"带工具调用的多轮"用的，不是给"纯历史对话"用的。
            //
            //    所以历史对话必须自己拼：把 history 转成 Message 列表，**末尾挂上本轮这句话**，
            //    再交给 .messages()。注意此时不能同时调 .user()，否则本轮会发两遍。
            List<org.springframework.ai.chat.messages.Message> messages = new ArrayList<>();
            if (history != null) {
                for (Map<String, Object> h : history) {
                    Object role = h.get("role");
                    Object content = h.get("content");
                    if (content == null || content.toString().isBlank()) {
                        continue;
                    }
                    String text = content.toString();
                    if ("user".equals(role)) {
                        messages.add(new org.springframework.ai.chat.messages.UserMessage(text));
                    } else if ("assistant".equals(role)) {
                        messages.add(new org.springframework.ai.chat.messages.AssistantMessage(text));
                    }
                    // 其它角色（含 system）一律跳过：system 由 .system() 单独给，
                    // 混进 messages 里会让提示词出现两份
                }
            }
            messages.add(new org.springframework.ai.chat.messages.UserMessage(userMessage));

            String reply = chatClient.prompt()
                    .system(system)
                    .messages(messages)
                    .call()
                    .content();
            return (reply == null || reply.isBlank()) ? FALLBACK_REPLY : reply.trim();
        } catch (Exception e) {
            // 模型侧的任何故障（超时/额度/网络）都落兜底文案，而不是 500 弹给前端
            log.warn("树洞模型调用失败，返回兜底文案: {}", e.getMessage());
            return FALLBACK_REPLY;
        }
    }

    /**
     * 供其它智能体（适配方案文案、评测解读等）复用的通用调用入口。
     *
     * <p>与树洞共用同一套凭据（application.yml 的 app.ai.deepseek.*）——
     * 任务要求"所有智能体都用代码里的 API"，所以这里不开放 base-url/key 的传参，
     * 调用方只能给提示词，改不了后端地址。
     *
     * <h3>2026-11 起走 Spring AI 的 ChatClient</h3>
     * 早先这里是手写 RestTemplate 拼 OpenAI 的请求体（headers + body + 解析 choices[0]）。
     * 换成 {@code ChatClient} 之后：请求体、重试、流式与非流式的差异都由框架处理，
     * 本项目只关心"给系统提示词 + 用户内容，拿一段文本回来"。
     *
     * <p>用 {@code strictChatClient}（温度 0.4）而不是陪伴用的那个：
     * 本方法的六个调用方要么要解析 JSON（适配方案、总助手路由），要么要复述
     * "抑郁 62%"这类具体数字（报告、会诊、阶段推荐）。温度一高，前者会解析失败，
     * 后者会改写数字 —— 这两种错都很安静，接口照样 200，只是内容不对。
     *
     * @param systemPrompt 系统提示词
     * @param userContent  本轮用户内容
     * @param jsonMode     是否要求模型输出 JSON。<b>注意</b>：它现在不再往请求体塞
     *                     {@code response_format}，而是在系统提示词末尾追加一句硬要求。
     *                     理由见方法体里的注释。
     * @return 模型文本；任何失败返回 null，由调用方自行兜底
     */
    public String complete(String systemPrompt, String userContent, boolean jsonMode) {
        // ⚠️ jsonMode 为什么不再用 response_format：
        //    DeepSeek 在 M6 对应的 Spring AI 里没有专门的 options 字段，硬塞要靠
        //    OpenAiChatOptions#extraBody（M6 里不存在这个方法）。而六个调用方里只有两个
        //    真的要 JSON（适配方案的 parse、总助手的 route），它们本来就带容错解析
        //    （StripFence 之类），加一句提示词足够。少一个依赖，就少一处升级时会断的地方。
        String system = jsonMode
                ? systemPrompt + "\n\n只输出一个 JSON 对象，不要有任何解释、前缀或 Markdown 代码块标记。"
                : systemPrompt;
        try {
            String text = strictChatClient.prompt()
                    .system(system)
                    .user(userContent)
                    .call()
                    .content();
            if (text == null || text.isBlank()) {
                log.warn("模型返回空内容，按失败处理（调用方会走自己的兜底）");
                return null;
            }
            return text.trim();
        } catch (Exception e) {
            // 这里和树洞不同：不返回"我暂时没接上话"那句陪伴文案 —— 调用方要的是
            // 一段可解析的结构化内容，一句安抚的话塞进 JSON 解析器只会更难排查。
            log.warn("模型调用失败: {}", e.getMessage());
            return null;
        }
    }

    // 2026-11 迁移到 Spring AI 后，原来那个私有的 callDeepSeekRaw(手写 RestTemplate 版)
    // 已经删除：它的职责并入了上面的 complete()。这里特意留一行说明去向 ——
    // 否则从 git 记录看是一个方法凭空消失，会被误判成误删。
}
