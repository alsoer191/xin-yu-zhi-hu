package com.psy.xinyuzhihu.scoring;

/**
 * 计分输入：单题的作答。
 *
 * <p>题目侧的反向/危机标记由 <b>题库</b> 提供，不由客户端传入 ——
 * 前端提交的只有 `{scaleId, questionNo, rawScore}`，服务端回库补全
 * reverseScored / dimension / isCrisisItem / crisisThreshold。
 *
 * <p>这一点是刻意的：反向标记若由客户端传，改一个请求体就能把反向题当正向题算，
 * 总分立刻偏低。题目属性属于服务端数据。
 *
 * @param questionNo      题号（题包内序号，1 起）
 * @param rawScore        用户所选项的原始分值
 * @param finalScore      反向换算后的计分分值（0~3 制下为 {@code OPTION_MAX - rawScore}）
 * @param reverseScored   是否反向计分（来自题库）
 * @param dimension       维度中文名（来自题库，对应 {@link Dimension#label()}）
 * @param paperCode       题包编码（含级别前缀，用于跨级取最高级别定义）
 * @param isCrisisItem    是否危机条目（来自题库）
 * @param crisisThreshold 危机阈值，null 视作 0（得 1 分即触发）
 */
public record ScoringAnswer(
        int questionNo,
        int rawScore,
        int finalScore,
        boolean reverseScored,
        String dimension,
        String paperCode,
        boolean isCrisisItem,
        Integer crisisThreshold) {

    /**
     * 占位作答的题号。
     *
     * <p>真实题号从 1 起，0 号永远不是一道真题，所以它只能用来标记
     * "这条不是学生答的，是从库里百分之几还原出来的"。
     */
    public static final int PLACEHOLDER_QUESTION_NO = 0;

    /** 只关心反向计分的简写（维度/危机标记缺省） */
    public static ScoringAnswer of(int questionNo, int rawScore, boolean reverseScored) {
        int finalScore = reverseScored ? ScoringEngine.OPTION_MAX - rawScore : rawScore;
        return new ScoringAnswer(questionNo, rawScore, finalScore, reverseScored,
                null, ScaleDefs.L1_F, false, 0);
    }

    /** 危机条目的简写 */
    public static ScoringAnswer crisisItem(int questionNo, int rawScore, int threshold) {
        return new ScoringAnswer(questionNo, rawScore, rawScore, false,
                Dimension.CRISIS.label(), ScaleDefs.L1_F, true, threshold);
    }

    /** 常规计分题 */
    public static ScoringAnswer scored(int questionNo, int score, String dimension, String paperCode) {
        return new ScoringAnswer(questionNo, score, score, false, dimension, paperCode, false, 0);
    }

    /**
     * 由已落库的<strong>维度总分</strong>反推的"等效作答"。
     *
     * <p>跨级聚合要用到之前各级的作答，但库里只存了维度百分比（dimension_scores）。
     * 这里把百分比按该级的满额换算回一分"假答案"塞回计分流程，
     * 让"高一级覆盖低一级"的规则照常生效 —— 否则二级再测抑郁时，
     * 一级的抑郁分会混进来把二级的结果稀释。
     *
     * <p>它只承担"跨级覆盖"这一个作用，<strong>不参与算分</strong>：
     * 调用方（{@code AssessmentService#allAnswersOf}）会把它标记成独立的一级，
     * 一旦本轮真有同一维度的作答，这条历史记录就整条被丢弃。所以分值取多少都不影响
     * 学生的实际分数，这里只求"不是 null、不是负数"。
     *
     * <p>⚠️ 这里踩过两次坑，都是"百分比被当成真题分值再除一遍"造成的：
     * <ul>
     *   <li>{@code raw=percent, fullMark=1 题×3 分} → 48% 算成 1600%，历史维度一律判"需要关注"；</li>
     *   <li>改成"一道 0~3 分的占位题" → 21% 与 30% 都被 round 成 1 分，回读一律 33%/NONE，
     *       于是"提交时判升级、紧接着进二级却说无需继续"。</li>
     * </ul>
     * 现在干脆不让它参与百分比换算：<b>finalScore 就是 percent 本身</b>，
     * {@link ScoringEngine#evaluateDimensions} 见到占位题号就直接把它当百分比定档。
     */
    public static ScoringAnswer fromDimensionPercent(int percent, String dimension, int level) {
        int clamped = Math.max(0, Math.min(100, percent));
        int safeLevel = level < 1 || level > 3 ? 1 : level;
        // finalScore 直接就是百分数本身：{@link ScoringEngine#evaluateDimensions} 见到
        // 占位题号（questionNo=0）时不再除 fullMark，原样拿去定档。
        return new ScoringAnswer(PLACEHOLDER_QUESTION_NO, clamped, clamped, false,
                dimension, "L" + safeLevel, false, 0);
    }

    /**
     * 这条作答占几道题的份额（只影响"满分"而不是分值本身）。
     *
     * <p>真实作答恒为 1；占位记录按 {@code ceil(100 / OPTION_MAX) = 34} 道算，
     * 让"题数 × OPTION_MAX ≥ 100"。这个数只在校验量与调试输出里出现 ——
     * 真正定档时 {@link ScoringEngine#evaluateDimensions} 见到占位题号会直接按百分比处理，
     * 不再除 fullMark。
     *
     * <p>为什么不直接给 record 加一个 questionCount 字段：那会让所有构造点都要多传一个
     * 只会被一处分支读取的参数。反过来用"题目编号 0 表示占位"这一条约定来判断，
     * 构造点一个都不用改，语义也只有在这里解释一次。
     */
    public int questionCount() {
        // 占位记录的 questionNo 固定为 0（真实题号从 1 起）
        if (questionNo != PLACEHOLDER_QUESTION_NO) {
            return 1;
        }
        // 向上取整到"乘 OPTION_MAX 后不小于 100"的题数：100/3=33 道只有 99 分满分，
        // 34 道才是 102，percent 才能在 evaluateDimensions 里被原样还原
        int questions = 100 / ScoringEngine.OPTION_MAX;
        return questions * ScoringEngine.OPTION_MAX < 100 ? questions + 1 : questions;
    }

    public int effectiveCrisisThreshold() {
        return crisisThreshold == null ? 0 : crisisThreshold;
    }

    /** 危机条目是否阳性（得分严格大于阈值；阈值 0 = 得 1 分即阳性） */
    public boolean crisisHit() {
        return isCrisisItem && rawScore > effectiveCrisisThreshold();
    }
}