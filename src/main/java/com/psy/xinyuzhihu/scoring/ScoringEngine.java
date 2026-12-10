package com.psy.xinyuzhihu.scoring;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 计分引擎 —— 新体系下只做三件事：<strong>按维度汇总、定档、给结论</strong>。
 *
 * <h3>与老版本的区别</h3>
 * <pre>
 *   老：scorePaper(paperCode) → 每张量表一个总分 + 阈值表定档
 *   新：evaluateDimensions(answers) → 13 个维度各自一个百分比 + 分档
 * </pre>
 * 量表不再是计分单位，只是题包（分组下发/展示）。这样做的直接原因：
 * 60/70/80 题的题库里同一维度分散在多个题包，
 * 按量表算总分会出现"抑郁分被拆进两个量表、各算各的档位"的结果。
 */
public final class ScoringEngine {

    private ScoringEngine() {
    }

    /** 每题满分（0~3 制，选项 score 由题库给出） */
    public static final int OPTION_MAX = 3;

    /**
     * 单个维度的累加器。
     *
     * <p>{@code evaluateDimensions} 的入参里可能同时有真实作答和"从库里的百分比还原出来的
     * 占位作答"（见 {@link ScoringAnswer#fromDimensionPercent}）。占位作答的 finalScore
     * 本身已经是百分数，而它的 questionCount 只是为了让 fullMark 凑到 100 量纲 ——
     * 两者混在同一个维度里时再除以 full，算出来的既不是真题得分率也不是库里的原值，
     * 提交与续接两个入口就会给出互相矛盾的档位。所以要记住"这一维度掺没掺占位作答"。
     */
    private static final class Cell {
        private int score;
        private int questions;
        private int placeholders;

        private boolean hasPlaceholder() {
            return placeholders > 0;
        }
    }

    /** 维度满分：题数 × 每题满分（题数 = 该维度在该级覆盖的题包数 × 每包题数） */
    public static int fullMarkOf(Dimension dim, int level) {
        DimensionDef def = ScaleDefs.dimensionOf(dim);
        if (def == null || level < 1 || level > 3) {
            return 0;
        }
        int questions = def.papersOfLevel(level).size() * ScaleDefs.QUESTIONS_PER_PAPER;
        return questions * OPTION_MAX;
    }

    /**
     * 按维度汇总评分。
     *
     * <p>入参是<strong>一次会话里全部已作答的计分题</strong>（跨级的也一起给），
     * 每个维度取"它最后一次出现的级别"的定义 —— 一级测过的维度和二级再测的维度
     * 用的是二级题包，分数按二级题包重算（题意更细、题量更多）。
     *
     * <p>维度在作答里没有任何一道题（例如一级的学生没有压力题），
     * 该维度不出结论，前端雷达图相应轴留空 —— 不补 0，补 0 会被误读成"一点压力都没有"。
     *
     * @param answers 已作答的计分题（不含防伪题）
     * @return 维度 → 得分，顺序为 {@link Dimension} 的声明顺序
     */
    public static Map<Dimension, DimensionScore> evaluateDimensions(List<ScoringAnswer> answers) {
        if (answers == null || answers.isEmpty()) {
            return Map.of();
        }
        // 维度 → 累加器（score, questions, 是否掺了占位作答），满分按"取用的那一级"现算
        Map<Dimension, Cell> acc = new HashMap<>();
        Map<Dimension, Integer> levels = new HashMap<>();
        for (ScoringAnswer a : answers) {
            Dimension dim = Dimension.ofLabel(a.dimension());
            if (dim == null) {
                continue;
            }
            int level = ScaleDefs.levelOfPaper(a.paperCode());
            if (level <= 0) {
                level = 1;
            }
            Integer seen = levels.get(dim);
            if (seen != null && seen != level) {
                // 同一维度跨级出现时，以更高级别的题为准：先把低级的累加清掉
                if (level > seen) {
                    acc.remove(dim);
                    levels.put(dim, level);
                } else {
                    continue;
                }
            } else {
                levels.putIfAbsent(dim, level);
            }
            Cell cell = acc.computeIfAbsent(dim, k -> new Cell());
            cell.score += a.finalScore();
            // 用 questionCount() 而不是固定 +1：由库里的维度百分比还原出来的占位作答
            // （ScoringAnswer#fromDimensionPercent）一次就要占满整个 100 量纲的满分，
            // 否则 percent=21 会被当成"一道 3 分制题拿了 21 分"再 round 回 33%。
            cell.questions += a.questionCount();
            // 占位作答自带的是"百分数"，不能再用 full() 除一遍（否则 100% 会溢出成 101%）
            if (a.questionNo() == ScoringAnswer.PLACEHOLDER_QUESTION_NO) {
                cell.placeholders++;
            }
        }

        Map<Dimension, DimensionScore> out = new LinkedHashMap<>();
        for (Dimension dim : Dimension.values()) {
            Cell cell = acc.get(dim);
            if (cell == null) {
                continue;
            }
            DimensionDef def = ScaleDefs.dimensionOf(dim);
            if (def == null) {
                continue;
            }
            int questions = cell.questions;
            // 满分以"实际作答的题数"为准：题库若临时缺题导致少答几道，
            // 百分比仍应反映相对程度，而不是被一个固定的满分稀释掉
            int full = questions * OPTION_MAX;
            out.put(dim, DimensionScore.of(dim, def, cell.score, full, questions,
                    levels.getOrDefault(dim, 1), cell.hasPlaceholder()));
        }
        return out;
    }

    /**
     * 13 维雷达图数据。
     *
     * <p>只输出<strong>本次会话测到的</strong>维度；没测的维度不出现，
     * 前端据 {@link ScaleDefs#dimensions()} 的完整轴序决定是否显示空轴。
     */
    public static List<RadarItem> buildRadar(Map<Dimension, DimensionScore> scores) {
        List<RadarItem> items = new ArrayList<>();
        if (scores == null) {
            return items;
        }
        for (Dimension dim : Dimension.values()) {
            DimensionScore s = scores.get(dim);
            if (s != null) {
                items.add(RadarItem.of(s));
            }
        }
        return items;
    }

    /**
     * 会话级风险等级 = 各维度档位的最大值，但<strong>危机态只看条目</strong>。
     *
     * @param scores    维度结论
     * @param crisisHit 是否有危机条目阳性（自杀意念/自伤）
     */
    public static RiskLevel sessionRiskLevel(Map<Dimension, DimensionScore> scores, boolean crisisHit) {
        if (crisisHit) {
            return RiskLevel.CRISIS;
        }
        RiskLevel worst = RiskLevel.NONE;
        if (scores != null) {
            for (DimensionScore s : scores.values()) {
                worst = RiskLevel.worseOf(worst, s.level());
            }
        }
        return worst;
    }

    /**
     * 会话主标签：取<strong>最需要关注</strong>的维度作为"主要问题"。
     *
     * <p>优先级：危机 > 抑郁 > 焦虑 > 就业（大四/大三）> 压力 > 适应。
     * 这个顺序不是随口排的 —— 危机要立刻响应，抑郁/焦虑是校内最常见且干预路径最成熟的，
     * 就业只对临近毕业的学生有意义（否则会给大一新生推"秋招焦虑"方案），适应是兜底。
     */
    public static String deriveMainTag(Map<Dimension, DimensionScore> scores, boolean crisisHit, String grade) {
        if (crisisHit || riskOf(scores, Dimension.CRISIS).isHighOrAbove()) {
            return "危机";
        }
        if (riskOf(scores, Dimension.DEPRESSION).atLeast(RiskLevel.MEDIUM)) {
            return "抑郁";
        }
        if (riskOf(scores, Dimension.ANXIETY).atLeast(RiskLevel.MEDIUM)) {
            return "焦虑";
        }
        if (isSenior(grade) && riskOf(scores, Dimension.EMPLOYMENT).atLeast(RiskLevel.MEDIUM)) {
            return "就业";
        }
        if (riskOf(scores, Dimension.STRESS).atLeast(RiskLevel.MEDIUM)) {
            return "压力";
        }
        if (riskOf(scores, Dimension.ADAPTATION).atLeast(RiskLevel.MEDIUM)) {
            return "适应";
        }
        // 没有任何维度达到"明显困扰"：仍然按最差的负向维度给个轻标签，方便推荐方案
        Dimension worst = null;
        int worstPct = -1;
        if (scores != null) {
            for (DimensionScore s : scores.values()) {
                if (s.dimension().negative() && s.percent() > worstPct) {
                    worstPct = s.percent();
                    worst = s.dimension();
                }
            }
        }
        if (worst == null) {
            return "适应";
        }
        return switch (worst) {
            case DEPRESSION -> "抑郁";
            case ANXIETY, STRESS -> "焦虑";
            case EMPLOYMENT -> isSenior(grade) ? "就业" : "适应";
            default -> "适应";
        };
    }

    private static RiskLevel riskOf(Map<Dimension, DimensionScore> scores, Dimension dim) {
        DimensionScore s = scores == null ? null : scores.get(dim);
        return s == null ? RiskLevel.NONE : s.level();
    }

    /** 大三、大四算临近毕业（年级存的是入学年） */
    public static boolean isSenior(String grade) {
        return GRADE_SENIOR.equals(grade) || GRADE_JUNIOR.equals(grade);
    }

    /** 入学年 2023 = 大四（2026 学年度） */
    public static final String GRADE_SENIOR = "2023";
    /** 入学年 2024 = 大三 */
    public static final String GRADE_JUNIOR = "2024";
    /** 入学年 2026 = 大一 */
    public static final String GRADE_FRESHMAN = "2026";

    /** HIGH 及以上算"高危"（要通知辅导员） */
    public static boolean isHighRisk(RiskLevel level) {
        return level != null && level.isHighOrAbove();
    }

    /**
     * 一级阳性判定：一级结论里出现"明显困扰"及以上（或有危机条目）。
     *
     * <p>与老体系"PHQ-2 ≥3 或 GAD-2 ≥3"的差别：老体系只看两个抑郁/焦虑指标，
     * 新体系看 13 维里的任何一个 —— 一个自卑到想退学但抑郁分不高的人，
     * 老体系会让他"一级阴性、直接结束"，新体系会把他送进二级。
     */
    public static boolean level1Positive(Map<Dimension, DimensionScore> scores, boolean crisisHit) {
        if (crisisHit) {
            return true;
        }
        if (scores != null) {
            for (DimensionScore s : scores.values()) {
                if (s.level().atLeast(RiskLevel.MEDIUM)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 二级是否需要进三级：出现高危，或有危机条目。
     *
     * <p>老体系是"中度及以上就进三级"，新体系收紧到"高危" ——
     * 三级是 80 题 + 危机评估，对"中度"的人做全套危机访谈既耗人力也容易让人产生病耻感；
     * 中度留在二级由辅导员跟进更合适。危机条目则一律进三级，不受分数影响。
     */
    public static boolean level2NeedsLevel3(Map<Dimension, DimensionScore> scores, boolean crisisHit) {
        if (crisisHit) {
            return true;
        }
        if (scores != null) {
            for (DimensionScore s : scores.values()) {
                if (s.level().isHighOrAbove()) {
                    return true;
                }
            }
        }
        return false;
    }
}