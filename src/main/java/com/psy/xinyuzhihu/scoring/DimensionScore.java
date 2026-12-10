package com.psy.xinyuzhihu.scoring;

/**
 * 单个维度的得分与状态 —— 13 维体系的原子结论。
 *
 * <p>任务书要求"后端先算每维均分 + 固定判定规则，一起交智能体，智能体不得自改阈值"，
 * 这个 record 就是那份"固定结论"的载体：AI 只负责把这些数字翻译成人话，
 * 不允许自己重新算风险等级。
 *
 * @param dimension  维度
 * @param raw        粗分（该维度实际计分分值之和，反向题已换算）
 * @param fullMark   满分（题数 × 选项最高分）
 * @param percent    得分率 = round(raw / fullMark × 100)
 *                   <strong>正向维度越高越好、负向维度越高越差</strong>，
 *                   前端配色要先看 {@link Dimension#negative()} 再解释这个数
 * @param level      档位（由 {@link DimensionDef#levelOf} 判定，正向维度已翻转）
 * @param state      状态词
 * @param count      该维度实际计分题数
 * @param sourceLevel 这份结论取自哪一级的题库（1~3；由库里重建时为 0）
 */
public record DimensionScore(
        Dimension dimension,
        int raw,
        int fullMark,
        int percent,
        RiskLevel level,
        String state,
        int count,
        int sourceLevel) {

    public static DimensionScore of(Dimension dim, DimensionDef def, int raw, int fullMark, int count, int sourceLevel) {
        return of(dim, def, raw, fullMark, count, sourceLevel, false);
    }

    /**
     * 同上，但显式声明 {@code raw} 是不是"原始得分"。
     *
     * <p>⚠️ {@link #fromDimensionPercent} 造出来的占位作答必须传 {@code rawIsPercent = true}：
     * 它的 {@code finalScore} 已经是百分数（0~100），而 {@code fullMark} 按
     * "34 道题 × 3 分 = 102" 算。若照常除以 fullMark，20% 会被算成 19.6%、
     * 100% 会溢出成 101%，同一份作答在"提交"和"续接"两个入口读出来的档位不一样。
     */
    public static DimensionScore of(Dimension dim, DimensionDef def, int raw, int fullMark, int count,
                                    int sourceLevel, boolean rawIsPercent) {
        int rawPct = rawIsPercent
                ? Math.max(0, Math.min(100, raw))
                : (fullMark <= 0 ? 0 : (int) Math.round(raw * 100.0 / fullMark));
        // 正向维度的题在题库里已经是 is_reverse=1（答得好 → finalScore 低），
        // 所以 rawPct 本身就是"困扰度"，这里直接定档，不能再 troubleOf 翻一次。
        // 之前翻两次：健康作答（全答 3）算出 rawPct=0 → 翻成 100 → 判 HIGH，
        // 一级阴性永远升级。
        RiskLevel level = levelOf(def, rawPct);
        String state = stateOf(def, rawPct);
        // 对外展示的 percent 统一成"越高越差"的困扰度口径，正负维度一致
        return new DimensionScore(dim, raw, fullMark, rawPct, level, state, count, sourceLevel);
    }

    /**
     * 档位判定 —— 原型作答与还原作答共用这一处。
     *
     * <p>定档看的是<b>判定分</b>：负向维度就是 rawPct；正向维度（自我效能感/正念/乐观性/适应）
     * 题库里已经把题目标成 is_reverse=1，rawPct 本身就是"困扰度"，
     * 所以两者都不需要再翻一次（翻两次 = 健康作答被判成高危）。
     *
     * <p>⚠️ 这里曾经有第二个分支：正向维度走 {@code def.troubleOf(rawPct)} 再取 {100-}，
     * 而 {@link DimensionDef#levelOf} 内部又翻了一次 → 100 - (100 - 100) = 100，
     * "一道正向题全选最健康"被判成 HIGH。线上表现就是：
     * 一级提交 escalate=true，紧接着 /start 二级却报"第 1 级的结论无需继续"。
     */
    private static RiskLevel levelOf(DimensionDef def, int judged) {
        return def == null ? RiskLevel.NONE : def.levelOf(judged);
    }

    /**
     * 从库里存的维度百分比重建。
     *
     * <p>百分比在写入时已经按当时的题库算好了，重建时不能再用现在的题数
     * 去除一次 —— 题库一旦加题，历史记录的百分比会被算出第二个值。
     * 所以这里不做任何换算，原样拿去定档。</p>
     */
    public static DimensionScore fromPercent(Dimension dim, DimensionDef def, int percent) {
        int clamped = Math.max(0, Math.min(100, percent));
        RiskLevel level = levelOf(def, clamped);
        String state = stateOf(def, clamped);
        return new DimensionScore(dim, clamped, 100, clamped, level, state, 0, 0);
    }

    private static String stateOf(DimensionDef def, int judged) {
        for (DimensionBand band : def.bands()) {
            if (judged <= band.max()) {
                return band.state();
            }
        }
        return "需要关注";
    }

    /**
     * 负向维度直接看 level；正向维度 level 已经翻转判定过，
     * 所以这里对两者口径一致：level 越差说明状态越需要关注。
     */
    public boolean needsAttention() {
        return level.isHighOrAbove() || level == RiskLevel.MEDIUM;
    }
}