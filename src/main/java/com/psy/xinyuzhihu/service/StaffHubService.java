package com.psy.xinyuzhihu.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.psy.xinyuzhihu.entity.SysUser;
import com.psy.xinyuzhihu.mapper.SysUserMapper;
import com.psy.xinyuzhihu.security.LoginUser;
import com.psy.xinyuzhihu.security.SecurityUtils;
import com.psy.xinyuzhihu.vo.AiCounselVO;
import com.psy.xinyuzhihu.vo.StaffHubReplyVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 总智能体助手（任务：用户 2026-11-16「做一个总智能体助手配合服务」）。
 *
 * <h2>它到底是不是"一个总助手"</h2>
 * <p>用户的原话是：<i>「智能体之间没有共享记忆……也就是说没有"一个总助手"，做一个总智能体助手配合服务」</i>。
 * 这句话里有两件事要同时做到：
 * <ul>
 *   <li><b>要有一处能问</b>：老师不该记住"人数问题问数据助手、某个学生问会诊、方案问学生端"；</li>
 *   <li><b>不能真的合并成一个大模型会话</b>：把三个人格的提示词拼在一起，症状是
 *       模型在同一个回答里既报统计又给个案建议，个案会诊的"只对这一个学生说话"
 *       和统计问答的"只看聚合"会互相污染；更糟的是个案会诊需要落审计日志，
 *       混进来之后就说不清哪一句话是对个案说的。</li>
 * </ul>
 *
 * <p>所以这里的做法是<b>路由器</b>而不是<b>合并器</b>：
 * <ol>
 *   <li>先读一句话，判断"这是在问谁"（班/届/校 → 聚合；某个学生 → 个案；</li>
 *   <li>把问题原样交给那个专业人员去答（各自保留自己的提示词、自己的数据范围和审计）；</li>
 *   <li>把回答连同"这是由谁回答的"一起返回。</li>
 * </ol>
 * 前端因此能在界面上写清楚"这个答案来自数据助手"，老师一眼知道这句话
 * 是在说全校的数字还是在说某个学生。
 *
 * <h2>为什么危机不在这里兜</h2>
 * <p>会诊链路里已经有危机处置（{@code CrisisBanner} 与 12356 话术），
 * 总助手只负责问路，不重复实现一遍安全逻辑 —— 两份安全逻辑迟早会不一致。
 */
@Service
public class StaffHubService {

    private static final Logger log = LoggerFactory.getLogger(StaffHubService.class);

    private static final ObjectMapper JSON = new ObjectMapper();

    /** 路由此人问答的最长历史轮数 */
    private static final int HISTORY_TURNS = 3;

    /**
     * 路由器提示词。
     *
     * <p>刻意<b>只让它输出 JSON、只让它选路由</b>，不让它自己回答 ——
     * 一个会自己回答的路由器迟早会把两个专业的边界踩掉。
     */
    private static final String ROUTER_PROMPT = """
            你是一个"总助手"的调度器。老师问了一句话，你要判断它该交给谁来回答。
            你<b>不负责回答</b>，只负责选人。

            可选的三种处理：
            - "stats"：问全校/本班/本年级的人数、风险分布、待办数量、维度排行、趋势、
              这类可以用聚合数字回答的问题。交给数据助手。
            - "counsel"：问的是<b>某一位具体的学生</b>（提到姓名、学号或"那个孩子"），
              需要看这个学生的风险等级、最近测评、打卡、预约等材料。交给个案会诊。
            - "smalltalk"：问候、问你能做什么、与数据无关的闲聊。

            输出只允许一个 JSON 对象，不要 markdown：
            {"route": "stats|counsel|smalltalk",
             "studentName": "如果 route 是 counsel，把学生姓名原样抄在这里，没有就给空字符串",
             "reply": "如果 route 是 smalltalk，写一句简短回答；否则留空"}

            判断时注意：
            - 名字只是看起来像名字但明显是班级/专业（如"计科2301"），走 stats；
            - 一句话里既有统计又有个别学生时，走 counsel —— 个案更具体，答完还能追问统计；
            - 拿不准就走 stats，数据助手会诚实说"看不到"。
            """;

    private final AiService aiService;
    private final StaffAssistantService dataAssistant;
    private final AiCounselService counselService;
    private final SysUserMapper userMapper;

    public StaffHubService(AiService aiService,
                           StaffAssistantService dataAssistant,
                           AiCounselService counselService,
                           SysUserMapper userMapper) {
        this.aiService = aiService;
        this.dataAssistant = dataAssistant;
        this.counselService = counselService;
        this.userMapper = userMapper;
    }

    /**
     * 老师问一句话，总助手决定交给谁。
     *
     * @param question 原话
     * @param history  最近几轮（role/content），可为空
     */
    public StaffHubReplyVO ask(String question, List<Map<String, String>> history) {
        LoginUser user = SecurityUtils.getLoginUser();
        if (question == null || question.isBlank()) {
            return StaffHubReplyVO.smalltalk(
                    "你可以问我人数、风险分布、维度排行，或者问某一位学生最近的情况。");
        }

        Route route = decideRoute(question, history);
        switch (route.route) {
            case "counsel" -> {
                SysUser student = findStudent(route.studentName);
                if (student == null) {
                    // 找不到人不要让老师以为"这个学生没事"：明确说找不到，
                    // 并给出下一步（用姓名去学生状态页搜），而不是悄悄退回统计
                    String name = route.studentName == null || route.studentName.isBlank()
                            ? "你说的这位同学" : "「" + route.studentName + "」";
                    return StaffHubReplyVO.smalltalk(
                            "我没在这份名单里找到" + name + "。可以在「学生状态」里按姓名或学号搜一下，"
                            + "或者告诉我学号，我再看。");
                }
                AiCounselVO vo = counselService.counsel(student.getId(), question);
                return StaffHubReplyVO.counsel(vo);
            }
            case "smalltalk" -> {
                String reply = route.reply;
                if (reply == null || reply.isBlank()) {
                    reply = "我可以回答全校的数字，也能就某一位学生给出会诊材料。你想先从哪边看？";
                }
                return StaffHubReplyVO.smalltalk(reply);
            }
            default -> {
                String answer = dataAssistant.ask(question, history);
                return StaffHubReplyVO.stats(answer);
            }
        }
    }

    // ═══════════════════════════ 路由 ═══════════════════════════

    /** 路由结果 */
    private record Route(String route, String studentName, String reply) {}

    private Route decideRoute(String question, List<Map<String, String>> history) {
        // 先做一次纯规则的"明显是个案"判断：这是最常用的路径，
        // 不该为了一个显而易见的意图去等一次模型往返（老师提问后会等 3~5 秒）
        String guess = guessStudentName(question);
        if (guess != null) {
            return new Route("counsel", guess, null);
        }

        String content = buildRouterContent(question, history);
        String raw = aiService.complete(ROUTER_PROMPT, content, true);
        if (raw == null || raw.isBlank()) {
            log.debug("路由器无响应，默认走数据助手");
            return new Route("stats", null, null);
        }
        try {
            JsonNode node = JSON.readTree(stripFence(raw));
            String route = node.path("route").asText("stats").trim();
            if (!"counsel".equals(route) && !"smalltalk".equals(route)) {
                route = "stats";
            }
            return new Route(route,
                    node.path("studentName").asText("").trim(),
                    node.path("reply").asText(""));
        } catch (Exception e) {
            log.warn("路由器返回不是 JSON：{}", raw.length() > 120 ? raw.substring(0, 120) : raw);
            return new Route("stats", null, null);
        }
    }

    private static String buildRouterContent(String question, List<Map<String, String>> history) {
        StringBuilder sb = new StringBuilder();
        if (history != null && !history.isEmpty()) {
            int from = Math.max(0, history.size() - HISTORY_TURNS * 2);
            sb.append("【之前的对话】\n");
            for (Map<String, String> turn : history.subList(from, history.size())) {
                String who = "user".equals(turn.get("role")) ? "老师" : "你";
                String c = turn.get("content");
                if (c != null && !c.isBlank()) {
                    sb.append(who).append("：").append(clip(c, 200)).append('\n');
                }
            }
            sb.append('\n');
        }
        sb.append("【老师这次问的】\n").append(question.trim());
        return sb.toString();
    }

    /**
     * 纯规则的"像是在问某个学生"判断。
     *
     * <p>命中条件：句子里出现"学生/同学/孩子/这个人/他/她"这类指代，
     * <b>并且</b>带有一个 2~4 字的中文姓名片段。只认"某某最近怎么样""某某的测评"这种句式，
     * 不做通用 NER —— 这里宁可漏判（漏判会走数据助手，它会说自己看不到）
     * 也不要错判（错判会把一条统计问题当成个案，返回一堆材料）。
     */
    private String guessStudentName(String question) {
        if (question == null) {
            return null;
        }
        boolean personal = question.contains("学生") || question.contains("同学")
                || question.contains("孩子") || question.contains("这个人")
                || question.contains("这位") || question.contains("他") || question.contains("她");
        if (!personal) {
            return null;
        }
        // 从"这个学生叫X""X同学""X最近"等句式里抠 2~4 个连续汉字
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("([\\u4e00-\\u9fa5]{2,4})(?:同学|的|最近|这个|怎么样|情况)")
                .matcher(question);
        List<String> candidates = new ArrayList<>();
        while (m.find()) {
            String name = m.group(1);
            if (looksLikeName(name)) {
                candidates.add(name);
            }
        }
        for (String name : candidates) {
            // 只有真的能在库里对上号才算"明显是个案"，否则交给模型判断：
            // 否则"学生的最近情况"里的"学生"会被当成一个人的名字
            if (existsStudent(name)) {
                return name;
            }
        }
        return null;
    }

    /** 排除"学生""同学""年级""班级"这类会被误当成名字的词 */
    private static boolean looksLikeName(String s) {
        List<String> stop = List.of("学生", "同学", "孩子", "年级", "班级", "学院", "专业",
                "这个", "那个", "最近", "情况", "他们", "她们", "同学", "老师", "全班");
        for (String w : stop) {
            if (s.contains(w)) {
                return false;
            }
        }
        return true;
    }

    private boolean existsStudent(String name) {
        return findStudent(name) != null;
    }

    /**
     * 按姓名找学生。
     *
     * <p>⚠️ 这里必须带上数据范围：总助手不能用"搜到谁就给谁"的方式绕开
     * 会诊原有的越权校验 —— 那个校验在 {@link AiCounselService#counsel} 里，
     * 找不到人时它会抛 BizException，前端会看到一句明确的话。
     * 本方法只负责把姓名变成 id。
     */
    private SysUser findStudent(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        List<SysUser> list = userMapper.selectList(Wrappers.<SysUser>lambdaQuery()
                .eq(SysUser::getRole, "student")
                .eq(SysUser::getRealName, name.trim())
                .eq(SysUser::getDeleted, 0)
                .last("LIMIT 1"));
        return list.isEmpty() ? null : list.get(0);
    }

    private static String stripFence(String s) {
        String t = s.trim();
        if (t.startsWith("```")) {
            int nl = t.indexOf('\n');
            if (nl > 0) {
                t = t.substring(nl + 1);
            }
            int end = t.lastIndexOf("```");
            if (end >= 0) {
                t = t.substring(0, end);
            }
        }
        return t.trim();
    }

    private static String clip(String s, int max) {
        if (s == null) {
            return "";
        }
        String t = s.trim().replace('\n', ' ');
        return t.length() <= max ? t : t.substring(0, max) + "…";
    }
}