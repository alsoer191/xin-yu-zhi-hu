package com.psy.xinyuzhihu.scoring;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 一张题包的计分结果（对应 assessment_record 的一行）。
 *
 * <p>新体系里它<strong>不再携带风险等级</strong>：题包只是"这 10 道题的得分",
 * 风险等级属于 {@link DimensionScore} 与整个会话。保留 level 字段是为了让
 * 结果页仍能显示"本级表现"的概况（取该题包涉及维度的最差档位）。
 *
 * @param paperCode     题包编码
 * @param paperName     题包全称
 * @param rawScore      粗分（本题包全部计分题的最终分之和）
 * @param standardScore 标准分（新体系恒等于粗分，保留字段兼容老前端）
 * @param score         展示用得分（= rawScore）
 * @param level         该题包涉及维度的最差档位
 * @param crisisHit     是否命中危机条目
 * @param crisisReason  危机文案
 * @param reverseCount  反向计分题数
 * @param crisisItems   命中的危机题号
 * @param dimensionScores 维度 → 该维度在本题包内的**百分比**（0~100，分母是该维度在本题包里的题数 × 3）
 * @param details       逐题明细
 */
public record ScoreResult(
        String paperCode,
        String paperName,
        int rawScore,
        int standardScore,
        int score,
        RiskLevel level,
        boolean crisisHit,
        String crisisReason,
        int reverseCount,
        List<Integer> crisisItems,
        Map<String, Integer> dimensionScores,
        List<ScoringDetail> details) {

    public static ScoreResult empty(String paperCode, String paperName) {
        return new ScoreResult(paperCode, paperName, 0, 0, 0, RiskLevel.NONE, false, null, 0,
                List.of(), Map.of(), List.of());
    }

    /**
     * 由逐题明细算出题包级结果。
     *
     * <p>这是题包这一层的<strong>唯一</strong>算法入口：粗分、反向题数、危机条目、
     * 维度小计、最差档位都从同一份明细推出来，避免"总分和明细对不上"这一类问题
     * （老实现里 total_score 与 details 各算各的，修改一处漏改另一处时没人发现）。
     *
     * <p>题包级的 {@code level} 取"该题包涉及维度的最差档位"，只用于结果页的
     * 一句概况；真正的结论看会话级 13 维。
     *
     * @param paperCode 题包编码
     * @param paperName 题包全称
     * @param answers   本题包的计分作答（不含防伪题）
     */
    public static ScoreResult of(String paperCode, String paperName, List<ScoringAnswer> answers) {
        if (answers == null || answers.isEmpty()) {
            return empty(paperCode, paperName);
        }
        int total = 0;
        int reverseCount = 0;
        List<Integer> crisisItems = new java.util.ArrayList<>();
        Map<String, Integer> dimSum = new LinkedHashMap<>();
        Map<String, Integer> dimCount = new LinkedHashMap<>();
        List<ScoringDetail> details = new java.util.ArrayList<>(answers.size());
        for (ScoringAnswer a : answers) {
            total += a.finalScore();
            if (a.reverseScored()) {
                reverseCount++;
            }
            if (a.crisisHit()) {
                crisisItems.add(a.questionNo());
            }
            if (a.dimension() != null) {
                dimSum.merge(a.dimension(), a.finalScore(), Integer::sum);
                dimCount.merge(a.dimension(), 1, Integer::sum);
            }
            details.add(new ScoringDetail(a.questionNo(), a.rawScore(), a.finalScore(),
                    a.dimension(), a.reverseScored(), a.isCrisisItem(), a.effectiveCrisisThreshold()));
        }

        // ⚠️ dimension_scores 落库的是**百分比**，不是原始分之和。
        //
        // 这里曾经直接存 dimSum（"抑郁":21 意思是 7 道题全选 3 分、实得 21 分），
        // 而续接二级时 requirePreviousEscalated 会把这些值当成百分比重放，
        // 21 分被读成 21% → NONE，与一级提交时"抑郁 100%、需要升级"的结论
        // 正好相反，于是"一级说该升级、二级说不用"—— 二级永远进不去。
        //
        // 分母必须是**本题包里该维度的题数 × 每题满分**，而不是整张量表的题数：
        // 抑郁在 L1-A 里只有 7 道题，按 10 道算会被稀释成 70%。
        Map<String, Integer> dimPercent = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> e : dimSum.entrySet()) {
            int count = dimCount.getOrDefault(e.getKey(), 0);
            int full = count * ScoringEngine.OPTION_MAX;
            dimPercent.put(e.getKey(), full <= 0 ? 0 : clampPercent(Math.round(e.getValue() * 100f / full)));
        }

        // 危机优先、其余取最差档位：与会话级 sessionRiskLevel 的口径一致，
        // 否则会出现"题包说高危、整场说没事"的自相矛盾
        RiskLevel worst = RiskLevel.NONE;
        Map<Dimension, DimensionScore> local = ScoringEngine.evaluateDimensions(answers);
        for (DimensionScore s : local.values()) {
            worst = RiskLevel.worseOf(worst, s.level());
        }
        boolean crisis = !crisisItems.isEmpty();
        String crisisReason = crisis
                ? String.format("%s 第 %s 题阳性（自伤/自杀意念条目），已触发危机响应",
                paperName, joinQuestionNos(crisisItems))
                : null;
        return new ScoreResult(paperCode, paperName, total, total, total,
                crisis ? RiskLevel.CRISIS : worst, crisis, crisisReason,
                reverseCount, List.copyOf(crisisItems), Map.copyOf(dimPercent), List.copyOf(details));
    }

    /** 维度百分比夹到 0~100，避免题库临时缺题或异常分值把雷达图撑出范围 */
    private static int clampPercent(long v) {
        return (int) Math.max(0, Math.min(100, v));
    }

    /** 题号列表 → "3、9" 这种展示串（按题号升序，去掉重复） */
    private static String joinQuestionNos(List<Integer> questionNos) {
        return questionNos.stream().distinct().sorted()
                .map(String::valueOf)
                .collect(java.util.stream.Collectors.joining("、"));
    }

    /**
     * 由库里的行还原出的结果（没有明细），显式给出题包题数。
     *
     * <p>{@link #of} 从明细数题；行还原时明细是空的，题数只能由调用方按题包定义补，
     * 所以单独开一个入口，而不是让每个调用点都记得去改 {@code details}。
     */
    public static ScoreResult restored(String paperCode, String paperName, int rawScore, int standardScore,
                                       RiskLevel level, boolean crisisHit, String crisisReason,
                                       Map<String, Integer> dimensionScores) {
        return new ScoreResult(paperCode, paperName, rawScore, standardScore, rawScore,
                level == null ? RiskLevel.NONE : level, crisisHit, crisisReason,
                0, List.of(), dimensionScores == null ? Map.of() : dimensionScores, List.of());
    }

    /**
     * 本题包的计分题数（不含防伪题）。
     *
     * <p>明细为空时（库里重建的行只带维度百分比），按维度反推：
     * 题目总数 = Σ 维度题数，而维度题数由 {@link ScaleDefs} 的题包定义给出。
     * 推导不出来就退回 0，调用方据此判断"这一行没有明细可用"。
     */
    public int questionCount() {
        if (!details().isEmpty()) {
            return details().size();
        }
        List<Dimension> dims = new java.util.ArrayList<>();
        for (String key : dimensionScores().keySet()) {
            Dimension d = Dimension.ofLabel(key);
            if (d != null) {
                dims.add(d);
            }
        }
        if (dims.isEmpty()) {
            return 0;
        }
        int level = ScaleDefs.levelOfPaper(paperCode());
        if (level == 0) {
            return 0;
        }
        return dims.size() * ScaleDefs.QUESTIONS_PER_PAPER;
    }
}