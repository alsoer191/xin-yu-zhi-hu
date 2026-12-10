package com.psy.xinyuzhihu.service;

import com.psy.xinyuzhihu.scoring.Dimension;
import com.psy.xinyuzhihu.security.LoginUser;
import com.psy.xinyuzhihu.security.SecurityUtils;
import com.psy.xinyuzhihu.vo.AlertStatisticsVO;
import com.psy.xinyuzhihu.vo.NameValueVO;
import com.psy.xinyuzhihu.vo.StatsOverviewVO;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 老师端的"可对话 AI 助手"（优化7 后半）。
 *
 * <h2>为什么不是再写一个聊天框</h2>
 *
 * <p>树洞是给学生共情的，会诊是给老师做单个学生的研判的 —— 两者都不回答
 * "我这届有几个高危""哪个维度问题最集中"这类**管理层面**的问题。
 * 老师真正想省的是"翻三个页面、数一遍数字"的时间。
 *
 * <h2>怎么保证它说的是真话</h2>
 *
 * <p>模型不知道我们的数据库。让它凭空回答"有几个高危"，它一定会编一个
 * 看起来很合理的数。所以这里的做法是：
 * <ol>
 *   <li><b>先把这个老师权限范围内的真实数字查出来</b>，拼成一段事实清单；</li>
 *   <li>把事实清单和问题一起交给模型，要求它<b>只能</b>基于清单回答；</li>
 *   <li>清单里没有的（比如"张明最近怎么样"），明确让它说"这个我这边看不到，
 *       请到学生状态页查" —— 而不是猜。</li>
 * </ol>
 *
 * <p>另一条硬边界：助手<b>不做诊断、不给建议性结论</b>。它负责把数字读出来、
 * 指出值得注意的地方，处置决定权始终在老师手上。
 */
@Service
public class StaffAssistantService {

    /** 一次最多带多少行"维度排行"进提示词 —— 13 个维度全给也不会太长，但仍然设个上限 */
    private static final int RANK_ROWS = 13;

    /** 问答历史最多保留几轮（模型上下文有限，老师也更关心最近在问什么） */
    private static final int HISTORY_TURNS = 6;

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy年M月d日");

    /**
     * 系统提示词。
     *
     * <p>⚠️ 里面每一条都是踩过的坑：
     * <ul>
     *   <li>"只用给定的事实" —— 不加这条，模型会把百分位当人数说；</li>
     *   <li>"不要写数据里没有的学生名字" —— 它会把材料里的示例名字当成真的写出来；</li>
     *   <li>"不做诊断" —— 老师端出现"这个学生是抑郁症"是要担责的；</li>
     *   <li>"1~4 句" —— 老师没空读长文，长文反而显得像没在读数据。</li>
     * </ul>
     */
    private static final String SYSTEM_PROMPT = """
            你是一名高校心理健康工作的数据助手，服务对象是心理老师与辅导员。

            回答规则（必须全部遵守）：
            1. 只能使用【当前数据】里出现的事实。数字不要估算、不要换算、不要「大约」。
            2. 数据里没有的，直接说「这个我这边看不到」，并告诉他们去哪个页面能看到。
               绝对不要编造学生姓名、人数或分数。
            3. 不做诊断、不下结论。不说「这个学生有抑郁症」这类话，可以说「该维度分数偏高」。
            4. 回答用 1~4 句中文，先给数字结论，再给一句值得注意的地方。
            5. 不要 Markdown、不要列表符号、不要表情。
            6. 如果问题超出你的数据范围，就说清楚范围，不要硬答。
            """;

    private final StatsService statsService;
    private final AlertService alertService;
    private final AiService aiService;

    public StaffAssistantService(StatsService statsService,
                                 AlertService alertService,
                                 AiService aiService) {
        this.statsService = statsService;
        this.alertService = alertService;
        this.aiService = aiService;
    }

    /**
     * 一问一答。
     *
     * @param question 老师的问题
     * @param history  之前的对话（"role"/"content"），可为空
     * @return 回答；AI 不可用时返回一句可操作的提示而不是 null
     */
    public String ask(String question, List<Map<String, String>> history) {
        if (question == null || question.isBlank()) {
            return "想问点什么？可以问人数、风险分布、维度排行，或者某类学生的情况。";
        }
        LoginUser user = SecurityUtils.getLoginUser();
        String facts = factsOf(user);

        // 把历史压成"问：… / 答：…"的纯文本附在事实后面。
        // 不走 callDeepSeek 的 messages 数组，是因为那个入口是给树洞用的、
        // 有自己的危机检测逻辑；这里只是要一段上下文，越简单越不容易出错。
        StringBuilder userContent = new StringBuilder();
        userContent.append("【当前数据】\n").append(facts).append("\n\n");
        if (history != null && !history.isEmpty()) {
            userContent.append("【之前的对话】\n");
            int from = Math.max(0, history.size() - HISTORY_TURNS * 2);
            for (Map<String, String> turn : history.subList(from, history.size())) {
                String role = "user".equals(turn.get("role")) ? "老师" : "你";
                String content = turn.get("content");
                if (content != null && !content.isBlank()) {
                    userContent.append(role).append("：").append(content.trim()).append('\n');
                }
            }
            userContent.append('\n');
        }
        userContent.append("【老师的问题】\n").append(question.trim());

        String answer = aiService.complete(SYSTEM_PROMPT, userContent.toString(), false);
        if (answer == null || answer.isBlank()) {
            return "AI 助手暂时没有响应（可能是网络或额度问题）。这段时间可以直接看数据大屏，"
                    + "或者用「学生状态」逐人查看。";
        }
        return answer.trim();
    }

    /**
     * 这个老师权限范围内的数据摘要。
     *
     * <p>⚠️ 所有查询都走 StatsService / AlertService 的公开方法，它们内部已经做了
     * {@code ScopeHelper} 的数据范围校验 —— 在这里自己写 SQL 会绕过那层校验，
     * 辅导员就能通过助手问到全校的数字。
     */
    private String factsOf(LoginUser user) {
        List<String> lines = new ArrayList<>();

        lines.add("今天是 " + LocalDate.now().format(DAY) + "。");
        lines.add("提问者：" + safe(user.getRealName(), "老师")
                + "（" + safe(user.getRole(), "未知角色") + "）"
                + "，管辖范围：" + safe(user.getCollege(), "全校")
                + (user.getGrade() != null && !user.getGrade().isBlank() ? " " + user.getGrade() + " 级" : "") + "。");

        try {
            StatsOverviewVO ov = statsService.overview();
            lines.add("在册学生数：" + ov.getStudentTotal() + " 人。");
            lines.add("工单总数：" + ov.getWarningTotal()
                    + "，其中危机 " + ov.getCrisisTotal()
                    + "、高风险 " + ov.getHighTotal()
                    + "、已结案 " + ov.getClosedTotal() + "。");
        } catch (RuntimeException e) {
            lines.add("总览数字暂时取不到（" + e.getClass().getSimpleName() + "）。");
        }

        try {
            AlertStatisticsVO as = alertService.statistics();
            lines.add("工单状态：待处理 " + as.getPending()
                    + "、跟进中 " + as.getFollowing()
                    + "、已转介 " + as.getReferred()
                    + "、已结案 " + as.getClosed() + "。");
        } catch (RuntimeException e) {
            lines.add("工单状态暂时取不到。");
        }

        try {
            List<NameValueVO> ranks = statsService.dimensionRanking(null, null);
            if (ranks == null || ranks.isEmpty()) {
                lines.add("还没有任何维度数据（可能还没人做过测评）。");
            } else {
                List<String> parts = new ArrayList<>();
                for (int i = 0; i < Math.min(RANK_ROWS, ranks.size()); i++) {
                    NameValueVO nv = ranks.get(i);
                    parts.add(nv.getName() + " " + nv.getValue() + " 人");
                }
                lines.add("13 维度中偏高人数（每人取最近一次测评）：" + String.join("、", parts) + "。");
                lines.add("注意：各维度人数之和可能大于学生数，因为一个人可以同时在多个维度上偏高。");
            }
        } catch (RuntimeException e) {
            lines.add("维度排行暂时取不到。");
        }

        try {
            List<NameValueVO> pie = statsService.riskPie(null, null);
            if (pie != null && !pie.isEmpty()) {
                List<String> parts = new ArrayList<>();
                for (NameValueVO nv : pie) {
                    parts.add(nv.getName() + " " + nv.getValue() + " 人");
                }
                lines.add("风险分布：" + String.join("、", parts) + "。");
            }
        } catch (RuntimeException e) {
            lines.add("风险分布暂时取不到。");
        }

        lines.add("可用的 13 个维度名：" + String.join("、",
                java.util.Arrays.stream(Dimension.values()).map(Dimension::label).toList()) + "。");
        lines.add("你无法通过这个助手查到单个学生的姓名、分数与聊天记录 —— 那需要到「学生状态」逐人查看，"
                + "这也是刻意的：数据助手只回答面上的问题。");
        return String.join("\n", lines);
    }

    private static String safe(String s, String fallback) {
        return s == null || s.isBlank() ? fallback : s;
    }
}