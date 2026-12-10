package com.psy.xinyuzhihu.vo;

import lombok.Data;

import java.util.List;

/**
 * 开始测评的响应：{@code {sessionId, level, papers, questions, strategy}}。
 *
 * <p>题目由服务端下发而非前端本地查表 —— 题序、选项、反向与危机标记都在服务端可控，
 * 修正题目或调整量表不需要前端发版。
 *
 * <p>{@code papers} 保留"按量表分组"的形状（结果页、进度、提交校验都按量表走），
 * 而 {@code questions} 是<b>最终卷面顺序</b>：同源题与常识题已经插进计分题中间
 * （优化10①）。前端按 {@code questions} 渲染、按 {@code papers} 提交，
 * 两者题目完全相同，只是排序不同。
 */
@Data
public class AssessmentStartVO {

    private String sessionId;

    private Integer level;

    private List<PaperVO> papers;

    /**
     * 卷面顺序的题目（含混入的防伪题），每道题的 {@code paperSeq} 是它的第几题。
     *
     * <p>老前端不读这个字段，会退化成"按 papers 顺序作答" —— 功能照常，
     * 只是防伪题又回到末尾，不会有安全问题。
     */
    private List<QuestionVO> questions;

    /**
     * 本卷是怎么选出来的（可读的策略说明）。
     *
     * <p>选题是确定性算法（{@code AssessmentService.pickQuestions}），但算法是隐形的：
     * 学生只看到"60 题"，不知道自己这轮为什么是这套题，也不知道系统读了他上一次的什么。
     * 这份说明把决策过程讲出来 —— 它不改变任何判定，只是让"因人出卷"这件事可见。
     */
    private Strategy strategy;

    public static AssessmentStartVO of(String sessionId, int level, List<PaperVO> papers) {
        return of(sessionId, level, papers, papers.stream()
                .flatMap(p -> p.getQuestions().stream())
                .toList());
    }

    public static AssessmentStartVO of(String sessionId, int level, List<PaperVO> papers,
                                       List<QuestionVO> questions) {
        AssessmentStartVO vo = new AssessmentStartVO();
        vo.setSessionId(sessionId);
        vo.setLevel(level);
        vo.setPapers(papers);
        vo.setQuestions(questions);
        return vo;
    }

    /**
     * 本轮选题策略的可读说明。
     *
     * <p>刻意只用字符串 + 数字，不下发算法类型或配置项：学生看到的是"为什么"，
     * 而不是"系统有哪些可调参数"。字段全部允许为 null（前端按需隐藏）。
     */
    @Data
    public static class Strategy {

        /** 第一行结论，例如"这一轮按你上次的测评结果重点问了焦虑、压力"。 */
        private String headline;

        /** 逐条说明，每条一句话，前端渲染成列表。 */
        private List<String> reasons;

        /** 本轮换入了几道备用题（首次测评为 0）。 */
        private Integer swapped;

        /** 本轮总题数（含混入的防伪题）。 */
        private Integer totalQuestions;

        /** 本轮用的是第几套防伪题（从 1 开始计数，给学生看的）。 */
        private Integer antiCheatSet;

        /** 是否启用了"按上次结果换题"。 */
        private Boolean personalized;

        public static Strategy of(String headline, List<String> reasons, int swapped,
                                  int totalQuestions, int antiCheatSet, boolean personalized) {
            Strategy s = new Strategy();
            s.setHeadline(headline);
            s.setReasons(reasons);
            s.setSwapped(swapped);
            s.setTotalQuestions(totalQuestions);
            s.setAntiCheatSet(antiCheatSet);
            s.setPersonalized(personalized);
            return s;
        }
    }
}