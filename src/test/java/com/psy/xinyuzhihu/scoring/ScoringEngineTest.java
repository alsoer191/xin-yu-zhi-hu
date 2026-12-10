package com.psy.xinyuzhihu.scoring;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 计分引擎测试 —— **纯 JUnit，不加 @SpringBootTest**。
 *
 * <p>不碰数据库、不起 Spring 上下文，任何机器上 {@code mvnw test} 都能跑、结果稳定。
 * 新体系里"容易错且错了不报错"的地方换了一批，这个文件就盯着它们：
 *
 * <ul>
 *   <li><b>反向题</b>：库里存的是原始选择，换算（3 - raw）必须只在引擎里做一次，
 *       做两次或一次不做，得到的分数都看不出异常</li>
 *   <li><b>正向维度</b>：自我效能/正念/乐观/适应这四个维度分越高越好，
 *       算困扰度时必须取 100 - pct，忘了这一步会把这批学生判成"高危"</li>
 *   <li><b>跨级取数</b>：同一个维度在二级、三级各测了一次，必须用高一级的，
 *       用低一级会让升级后的结论被一级的旧分数拖住</li>
 *   <li><b>升级门槛</b>：一级看"任一维度 ≥ 中度"，二级看"任一维度 ≥ 高危"，
 *       指标写反了会让学生多答 80 题或者漏掉真正该访谈的人</li>
 *   <li><b>效度闸</b>：时长、常识题、同源题、选项占比四条规则与它们的边界值</li>
 * </ul>
 */
class ScoringEngineTest {

    // ─────────────────────── 造作答数据的工具 ───────────────────────

    /** 每题都是同样的最终分（0~3），用于凑百分位。 */
    private static ScoringAnswer fixed(int no, int finalScore, String dim) {
        return new ScoringAnswer(no, finalScore, finalScore, false, dim, "L1-X", false, 0);
    }

    /** 造一个维度在某一级的作答：count 题，每题最终分 finalScore。 */
    private static List<ScoringAnswer> dimAnswers(String dim, int count, int finalScore) {
        List<ScoringAnswer> list = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            list.add(fixed(i, finalScore, dim));
        }
        return list;
    }

    /** 反向题：1131 未反向（raw=final），反向题 raw 与 final 的关系必须满足 3 - raw。 */
    @Test
    @DisplayName("反向题换算：只做一次 3 - raw")
    void reverseMustBeAppliedOnce() {
        // 原始选 3（完全符合一个正向表述），反向计分后应得 0
        ScoringAnswer a = new ScoringAnswer(1, 3, ScoringEngine.OPTION_MAX - 3, true, "抑郁", "L1-A", false, 0);
        assertEquals(0, a.finalScore(), "反向题最终分应为 3 - 3 = 0");
        assertEquals(3, a.rawScore(), "原始分必须原样保留，落库要给干预端看");

        Map<Dimension, DimensionScore> dims = ScoringEngine.evaluateDimensions(List.of(a));
        DimensionScore depression = dims.get(Dimension.DEPRESSION);
        assertNotNull(depression);
        assertEquals(0, depression.raw(), "反向题不该把 3 分算进抑郁");
    }

    @Nested
    @DisplayName("正向维度取反")
    class PositiveDimensions {

        @Test
        @DisplayName("自我效能感全选 3（正向题已反向）=> 困扰度 0")
        void highSelfEfficacyIsZeroTrouble() {
            // 新口径：正向维度在题库里是 is_reverse=1，选 3 后引擎换算成 finalScore=0，
            // 所以"答得好"在计分侧就是低分。DimensionScore 不再二次翻转。
            Map<Dimension, DimensionScore> dims =
                    ScoringEngine.evaluateDimensions(dimAnswers("自我效能感", 10, 0));
            DimensionScore s = dims.get(Dimension.SELF_EFFICACY);
            assertEquals(0, s.percent(), "答得好的正向维度困扰度应为 0");
            assertEquals(RiskLevel.NONE, s.level(), "10 题全答得最好，自我效能感不应该有困扰");
            assertFalse(s.needsAttention());
        }

        @Test
        @DisplayName("自我效能感全选 0（正向题已反向）=> 高危")
        void lowSelfEfficacyIsHighRisk() {
            // 全选"完全不符合" → finalScore 全是 3 → 困扰度 100
            Map<Dimension, DimensionScore> dims =
                    ScoringEngine.evaluateDimensions(dimAnswers("自我效能感", 10, 3));
            DimensionScore s = dims.get(Dimension.SELF_EFFICACY);
            assertEquals(100, s.percent());
            assertEquals(RiskLevel.HIGH, s.level(), "自我效能感全选最低档必须判为需要关注");
            assertTrue(s.needsAttention());
        }

        @Test
        @DisplayName("正向题的反向换算 + 定档是一条链：答 3 → finalScore 0 → NONE")
        void positiveReverseChainIsSingleFlip() {
            List<ScoringAnswer> answers = new ArrayList<>();
            for (int i = 1; i <= 5; i++) {
                // raw=3（完全符合），反向题 → finalScore=0
                answers.add(new ScoringAnswer(i, 3, ScoringEngine.OPTION_MAX - 3, true,
                        "乐观性", ScaleDefs.L1_D, false, 0));
            }
            DimensionScore s = ScoringEngine.evaluateDimensions(answers).get(Dimension.OPTIMISM);
            assertEquals(0, s.percent(), "反向换算后应当是低困扰");
            assertEquals(RiskLevel.NONE, s.level(), "不能再被 DimensionDef 翻转一次");
        }

        @Test
        @DisplayName("负向维度：分越高越严重")
        void negativeDimensionGrowsWithScore() {
            Map<Dimension, DimensionScore> none =
                    ScoringEngine.evaluateDimensions(dimAnswers("抑郁", 10, 0));
            Map<Dimension, DimensionScore> high =
                    ScoringEngine.evaluateDimensions(dimAnswers("抑郁", 10, 3));
            assertEquals(RiskLevel.NONE, none.get(Dimension.DEPRESSION).level());
            assertEquals(RiskLevel.HIGH, high.get(Dimension.DEPRESSION).level());
        }
    }

    @Nested
    @DisplayName("跨级取数")
    class LevelPreference {

        @Test
        @DisplayName("同一维度测了两次，用高一级的")
        void higherLevelWins() {
            List<ScoringAnswer> answers = new ArrayList<>();
            // 二级：抑郁很低
            for (int i = 1; i <= 10; i++) {
                answers.add(new ScoringAnswer(i, 0, 0, false, "抑郁", "L2-A", false, 0));
            }
            // 三级：抑郁很高，题号从 1 重新开始
            for (int i = 1; i <= 10; i++) {
                answers.add(new ScoringAnswer(i, 3, 3, false, "抑郁", "L3-A", false, 0));
            }
            DimensionScore d = ScoringEngine.evaluateDimensions(answers).get(Dimension.DEPRESSION);
            assertEquals(100, d.percent(), "三级结果必须覆盖二级，不能被先来的二级结果占住");
            assertEquals(3, d.sourceLevel());
        }

        @Test
        @DisplayName("低一级晚到也不会覆盖高一级")
        void lowerLevelIgnored() {
            List<ScoringAnswer> answers = new ArrayList<>();
            for (int i = 1; i <= 10; i++) {
                answers.add(new ScoringAnswer(i, 3, 3, false, "抑郁", "L3-A", false, 0));
            }
            for (int i = 1; i <= 10; i++) {
                answers.add(new ScoringAnswer(i, 0, 0, false, "抑郁", "L2-A", false, 0));
            }
            DimensionScore d = ScoringEngine.evaluateDimensions(answers).get(Dimension.DEPRESSION);
            assertEquals(3, d.sourceLevel());
            assertEquals(100, d.percent());
        }
    }

    @Nested
    @DisplayName("升级门槛")
    class Escalation {

        private Map<Dimension, DimensionScore> dimsWith(String dim, int finalScore) {
            return ScoringEngine.evaluateDimensions(dimAnswers(dim, 10, finalScore));
        }

        @Test
        @DisplayName("一级：见到中度就该进二级")
        void level1EscalatesAtMedium() {
            assertTrue(ScoringEngine.level1Positive(dimsWith("抑郁", 2), false),
                    "10 题得 20 分 = 67%，属于中度，一级应当升级");
            assertFalse(ScoringEngine.level1Positive(dimsWith("抑郁", 1), false),
                    "33% 是轻度，一级不升级");
        }

        @Test
        @DisplayName("一级：危机条目直接升级")
        void level1EscalatesOnCrisis() {
            assertTrue(ScoringEngine.level1Positive(Map.of(), true));
        }

        @Test
        @DisplayName("二级：中度不升级，高危才进三级")
        void level2EscalatesAtHigh() {
            assertFalse(ScoringEngine.level2NeedsLevel3(dimsWith("抑郁", 2), false),
                    "中度的学生不进三级 —— 三级是 80 题 + 危机访谈，对中度既耗人力又增病耻感");
            assertTrue(ScoringEngine.level2NeedsLevel3(dimsWith("抑郁", 3), false));
            assertTrue(ScoringEngine.level2NeedsLevel3(Map.of(), true));
        }
    }

    @Nested
    @DisplayName("会话等级与主要标签")
    class Session {

        @Test
        @DisplayName("危机优先于一切维度")
        void crisisWins() {
            Map<Dimension, DimensionScore> dims = ScoringEngine.evaluateDimensions(dimAnswers("抑郁", 10, 0));
            assertSame(RiskLevel.CRISIS, ScoringEngine.sessionRiskLevel(dims, true));
        }

        @Test
        @DisplayName("没有危机时取最差的维度")
        void worstDimension() {
            Map<Dimension, DimensionScore> dims = ScoringEngine.evaluateDimensions(dimAnswers("抑郁", 10, 3));
            assertSame(RiskLevel.HIGH, ScoringEngine.sessionRiskLevel(dims, false));
        }

        @Test
        @DisplayName("主要标签按优先级：危机 > 抑郁 > 焦虑 > 就业 > 压力 > 适应")
        void mainTagPriority() {
            Map<Dimension, DimensionScore> both = new java.util.LinkedHashMap<>();
            both.putAll(ScoringEngine.evaluateDimensions(dimAnswers("焦虑", 10, 3)));
            both.putAll(ScoringEngine.evaluateDimensions(dimAnswers("抑郁", 10, 3)));
            assertEquals("抑郁", ScoringEngine.deriveMainTag(both, false, "2024"),
                    "抑郁的优先级高于焦虑");
            assertEquals("危机", ScoringEngine.deriveMainTag(both, true, "2024"));
        }

        @Test
        @DisplayName("就业只在应届年级出现")
        void employmentOnlyForSeniors() {
            Map<Dimension, DimensionScore> dims = ScoringEngine.evaluateDimensions(dimAnswers("就业", 10, 3));
            assertEquals("就业", ScoringEngine.deriveMainTag(dims, false, ScoringEngine.GRADE_SENIOR));
            // 大二（2025）没有就业压力维度，主标签回落到兜底
            assertTrue(!"就业".equals(ScoringEngine.deriveMainTag(dims, false, "2025")));
        }
    }

    @Nested
    @DisplayName("效度闸")
    class AntiCheat {

        private final List<Boolean> senseAllRight = List.of(true, true, true);
        private final List<Integer> consistent = List.of(2, 2, 1);

        /** 66 题四个选项各占约 1/4 —— 不触发任何占比规则。 */
        private static List<Integer> balanced() {
            List<Integer> list = new ArrayList<>();
            for (int i = 0; i < 66; i++) {
                list.add(i % 4);
            }
            return list;
        }

        @Test
        @DisplayName("正常作答通过")
        void normalPasses() {
            // 一级窗口 4~14 分钟；66 题选项均衡
            ValidityCheck v = AntiCheatEngine.check(1, 7 * 60, senseAllRight, consistent, balanced());
            assertTrue(v.valid(), v.detail());
            assertEquals(ValidityCheck.CODE_VALID, v.code());
        }

        @Test
        @DisplayName("太快：一级 3 分钟")
        void tooFast() {
            ValidityCheck v = AntiCheatEngine.check(1, 3 * 60, senseAllRight, consistent, balanced());
            assertFalse(v.valid());
            assertEquals(ValidityCheck.CODE_TOO_FAST, v.code());
        }

        @Test
        @DisplayName("太慢：一级 15 分钟")
        void tooSlow() {
            ValidityCheck v = AntiCheatEngine.check(1, 15 * 60, senseAllRight, consistent, balanced());
            assertFalse(v.valid());
            assertEquals(ValidityCheck.CODE_TOO_SLOW, v.code());
        }

        @Test
        @DisplayName("常识题允许错一道，错两道拦截")
        void commonSense() {
            assertTrue(AntiCheatEngine.check(1, 7 * 60, List.of(true, true, false), consistent, balanced()).valid(),
                    "错一道可能是手滑，不该拦");
            ValidityCheck v = AntiCheatEngine.check(1, 7 * 60, List.of(true, false, false), consistent, balanced());
            assertEquals(ValidityCheck.CODE_COMMON_SENSE, v.code());
        }

        @Test
        @DisplayName("同源题：三次全同判前后不一致，允许一次不同")
        void consistency() {
            // 三题是同一个意思的不同问法，三次都选同一个选项 = 根本没读题
            assertEquals(ValidityCheck.CODE_CONSISTENCY,
                    AntiCheatEngine.check(1, 7 * 60, senseAllRight, List.of(3, 3, 3), balanced()).code());
            assertEquals(ValidityCheck.CODE_CONSISTENCY,
                    AntiCheatEngine.check(1, 7 * 60, senseAllRight, List.of(0, 0, 0), balanced()).code());
            // 允许一次不同（相邻档位微调是正常的）
            assertTrue(AntiCheatEngine.check(1, 7 * 60, senseAllRight, List.of(1, 2, 1), balanced()).valid(),
                    "2/3 一致应当放行");
            assertTrue(AntiCheatEngine.check(1, 7 * 60, senseAllRight, List.of(0, 1, 1), balanced()).valid());
            // 三题答案两两不同也视为认真读过题，不拦
            assertTrue(AntiCheatEngine.check(1, 7 * 60, senseAllRight, List.of(0, 1, 2), balanced()).valid(),
                    "三题各不相同说明考生在逐题判断，不是连点");
        }

        @Test
        @DisplayName("选项占比超过 65% 拦截，63.6% 放行")
        void optionBias() {
            // 66 题选 A 44 次 = 66.7% —— 任务书里的例子
            List<Integer> biased = new ArrayList<>();
            for (int i = 0; i < 66; i++) {
                biased.add(i < 44 ? 0 : 1 + i % 3);
            }
            assertEquals(ValidityCheck.CODE_OPTION_BIAS,
                    AntiCheatEngine.check(1, 7 * 60, senseAllRight, consistent, biased).code());

            // 42/66 = 63.6%，未超过 65%：其余 24 题在 1/2/3 之间均摊
            List<Integer> atLimit = new ArrayList<>();
            for (int i = 0; i < 66; i++) {
                atLimit.add(i < 42 ? 0 : 1 + i % 3);
            }
            assertTrue(AntiCheatEngine.check(1, 7 * 60, senseAllRight, consistent, atLimit).valid(),
                    "63.6% 未超过 65%");
        }

        @Test
        @DisplayName("时长缺失（null / 负数）不判超时")
        void unknownDuration() {
            assertTrue(AntiCheatEngine.check(1, null, senseAllRight, consistent, balanced()).valid(),
                    "拿不到时长时只做其余三项判定");
            assertTrue(AntiCheatEngine.check(1, -1, senseAllRight, consistent, balanced()).valid());
        }

        /**
         * 三级时长窗口必须是 4~14 / 5~16 / 6~18，且"多数人用时"要落在窗口内。
         *
         * <p>这三组数字是对外承诺（学生页、答题页顶栏、失败提示都会显示），
         * 曾经三级写成"9~14 分钟"、题库写成"1 分钟"，和 6~18 的判定窗口对不上，
         * 学生看到的时间和被拦的原因根本对不上号。这条用例把它们钉在一起。
         */
        @Test
        @DisplayName("时长窗口 4~14 / 5~16 / 6~18，且多数人用时落在窗口内")
        void durationWindows() {
            assertEquals("4~14 分钟", AntiCheatEngine.windowText(1));
            assertEquals("5~16 分钟", AntiCheatEngine.windowText(2));
            assertEquals("6~18 分钟", AntiCheatEngine.windowText(3));
            assertEquals(4, AntiCheatEngine.DURATION_WINDOW.get(1)[0]);
            assertEquals(14, AntiCheatEngine.DURATION_WINDOW.get(1)[1]);
            assertEquals(5, AntiCheatEngine.DURATION_WINDOW.get(2)[0]);
            assertEquals(16, AntiCheatEngine.DURATION_WINDOW.get(2)[1]);

            for (int level = 1; level <= 3; level++) {
                String typical = AntiCheatEngine.typicalText(level);
                int[] window = AntiCheatEngine.DURATION_WINDOW.get(level);
                java.util.regex.Matcher m = java.util.regex.Pattern
                        .compile("(\\d+)~(\\d+) 分钟").matcher(typical);
                assertTrue(m.find(), "多数人用时文案里必须有区间：" + typical);
                int lo = Integer.parseInt(m.group(1));
                int hi = Integer.parseInt(m.group(2));
                assertTrue(lo >= window[0] && hi <= window[1],
                        "第 " + level + " 级的'多数人用时' " + typical + " 超出了 " + AntiCheatEngine.windowText(level));
                assertTrue(AntiCheatEngine.timeHint(level).contains(AntiCheatEngine.windowText(level)),
                        "timeHint 必须带上窗口：" + AntiCheatEngine.timeHint(level));
            }
        }

        /**
         * 边界值：恰好等于下限/上限时**通过**，超出才拦。
         *
         * <p>学生最容易踩的就是"刚好 14 分整被拦"这种体验 —— 界面上写的是
         * "4~14 分钟"，用户理解就是 14 分钟也可以。所以边界必须是闭区间。
         */
        @Test
        @DisplayName("时长边界：恰好 4 分钟和恰好 14 分钟都算通过")
        void durationBoundaries() {
            assertTrue(AntiCheatEngine.check(1, 4 * 60, senseAllRight, consistent, balanced()).valid(),
                    "恰好 4 分钟不应判秒答");
            assertTrue(AntiCheatEngine.check(1, 14 * 60, senseAllRight, consistent, balanced()).valid(),
                    "恰好 14 分钟不应判超时");
            assertEquals(ValidityCheck.CODE_TOO_FAST,
                    AntiCheatEngine.check(1, 4 * 60 - 1, senseAllRight, consistent, balanced()).code());
            assertEquals(ValidityCheck.CODE_TOO_SLOW,
                    AntiCheatEngine.check(1, 14 * 60 + 1, senseAllRight, consistent, balanced()).code());
            assertTrue(AntiCheatEngine.check(2, 5 * 60, senseAllRight, consistent, balanced()).valid(),
                    "二级恰好 5 分钟不应判秒答");
            assertTrue(AntiCheatEngine.check(2, 16 * 60, senseAllRight, consistent, balanced()).valid(),
                    "二级恰好 16 分钟不应判超时");
        }

        @Test
        @DisplayName("学生文案不出现作弊、无效这类字眼")
        void studentMessageIsKind() {
            ValidityCheck v = AntiCheatEngine.check(1, 60, senseAllRight, consistent, balanced());
            String msg = v.userMessage();
            assertFalse(msg.contains("作弊"), msg);
            assertFalse(msg.contains("无效"), msg);
            assertTrue(msg.contains("重测"), "必须明确告诉学生下一步做什么");
        }

        /**
         * 五条失败原因必须各不相同。
         *
         * <p>早先五种情况共用一句"作答节奏或作答模式与常规不符"，学生根本看不出是哪一条没过，
         * 只能反复重测再撞一次。这条用例就是把"不许退回共用文案"钉死 ——
         * 将来谁再图省事把几个分支合并，这里会先红。
         */
        @Test
        @DisplayName("五种失败原因各自给出具体说明，不共用一句泛泛之谈")
        void eachFailureExplainsItself() {
            List<String> all = new ArrayList<>();
            all.add(AntiCheatEngine.check(1, 60, senseAllRight, consistent, balanced()).userMessage());
            all.add(AntiCheatEngine.check(1, 1200, senseAllRight, consistent, balanced()).userMessage());
            all.add(AntiCheatEngine.check(1, 420, List.of(false, false, true), consistent, balanced()).userMessage());
            all.add(AntiCheatEngine.check(1, 420, senseAllRight, List.of(1, 1, 1), balanced()).userMessage());
            all.add(AntiCheatEngine.check(1, 420, senseAllRight, consistent, List.of(2, 2, 2, 2)).userMessage());
            assertEquals(5, new java.util.HashSet<>(all).size(), "五条文案不能有重复：" + all);
            for (String m : all) {
                assertFalse(m.isBlank());
                assertFalse(m.contains("作弊"), m);
                assertTrue(m.contains("重测"), "每条都要给出下一步：" + m);
                // 时长类文案必须把本级窗口写出来 —— 用户明确要求"一级 4~14 分钟、二级 5~16 分钟"
                assertTrue(m.contains("4~14 分钟") || m.contains("3 道") || m.contains("65%"),
                        "文案要给出可核对的具体数字：" + m);
            }
            // 二级的下限 5 分钟也要跟着级别走，不能写死一级的 4~14
            String l2 = AntiCheatEngine.check(2, 60, senseAllRight, consistent, balanced()).userMessage();
            assertTrue(l2.contains("5~16 分钟"), "二级窗口应为 5~16 分钟：" + l2);
        }
    }

    @Nested
    @DisplayName("题包定义")
    class Definitions {

        @Test
        @DisplayName("三级题量：60 / 70 / 80")
        void totals() {
            assertEquals(60, ScaleDefs.papersOfLevel(1).size() * ScaleDefs.QUESTIONS_PER_PAPER);
            assertEquals(70, ScaleDefs.papersOfLevel(2).size() * ScaleDefs.QUESTIONS_PER_PAPER);
            assertEquals(80, ScaleDefs.papersOfLevel(3).size() * ScaleDefs.QUESTIONS_PER_PAPER);
        }

        @Test
        @DisplayName("无效级别抛异常而不是静默返回空")
        void invalidLevel() {
            assertThrows(IllegalArgumentException.class, () -> ScaleDefs.papersOfLevel(4));
            assertThrows(IllegalArgumentException.class, () -> ScaleDefs.papersOfLevel(0));
        }

        @Test
        @DisplayName("防伪题包识别")
        void antiCheatCodes() {
            assertTrue(ScaleDefs.isAntiCheatPaper("L1-SENSE-常识"));
            assertTrue(ScaleDefs.isAntiCheatPaper("L3-CONS-同源"));
            assertFalse(ScaleDefs.isAntiCheatPaper("L1-A 抑郁与情绪"));
        }

        @Test
        @DisplayName("题包编码能推回级别")
        void levelOfPaper() {
            assertEquals(2, ScaleDefs.levelOfPaper("L2-A 抑郁与情绪"));
            assertEquals(3, ScaleDefs.levelOfPaper("L3-G 危机评估"));
            assertEquals(0, ScaleDefs.levelOfPaper("PHQ9"));
            assertNull(ScaleDefs.get("PHQ9"), "老量表编码在新体系里必须是未知");
            assertNotNull(ScaleDefs.get("L1-A 抑郁与情绪"));
        }

        @Test
        @DisplayName("13 个维度都有定义，且与枚举顺序一致")
        void thirteenDimensions() {
            assertEquals(13, Dimension.values().length);
            for (Dimension dim : Dimension.values()) {
                assertNotNull(ScaleDefs.dimensionOf(dim), dim + " 缺少 DimensionDef");
            }
            assertEquals(13, ScaleDefs.dimensionDefs().size());
        }
    }
}