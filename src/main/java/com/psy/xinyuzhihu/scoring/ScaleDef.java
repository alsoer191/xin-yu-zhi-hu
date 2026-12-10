package com.psy.xinyuzhihu.scoring;

/**
 * 一张<strong>题包</strong>的定义（对应 scale_info 的一行）。
 *
 * <p>新体系下"量表"这个概念被弱化了：三级题库各由若干题包组成，
 * <strong>真正计分的主体是 {@link Dimension}（13 个心理维度）</strong>，题包只是分组下发与展示的单位。
 * 因此这里的阈值表 thresholds 在库里恒为空数组、也不参与任何判定 ——
 * 保留字段是为了向后兼容 ScaleService / JSON 序列化的既有结构。
 *
 * <p>为什么阈值不再按题包定：老体系里"PHQ-9 ≥15 算高危"是按量表算的，
 * 现在 60/70/80 题里同一维度拆成多个题包、不同级别还会换题，
 * 按题包定档会让"同一维度在不同级别给出不同分档"的边界在级别切换时跳变。
 * 判定统一上移到维度层（{@link DimensionDef#levelOf(int)}），一处定义、三级复用。
 *
 * @param paperCode        题包编码（含级别前缀，如 L2-A 抑郁与情绪）
 * @param paperName        题包全称
 * @param shortName        简称
 * @param level            所属筛查级别 1~3
 * @param scoreMin         分值域下限（本题包统一 0，选项自带分值）
 * @param scoreBase        分值域上限（本题包统一 3）
 * @param questionCount    计分题数（不含防伪题）
 * @param positiveCutoff   历史字段，新体系不再使用（恒 0）
 * @param estimatedMinutes 预计用时（展示用）
 * @param scoringRule      计分规则：新体系统一 SUM
 * @param thresholds       历史字段，新体系恒为空
 */
public record ScaleDef(
        String paperCode,
        String paperName,
        String shortName,
        int level,
        int scoreMin,
        int scoreBase,
        int questionCount,
        int positiveCutoff,
        int estimatedMinutes,
        ScoringRule scoringRule,
        java.util.List<ThresholdBand> thresholds) {

    /**
     * 反向计分换算。
     *
     * <p>⚠️ 公式是 {@code scoreMin + scoreBase - raw}，**需要两个端点**：
     * <pre>
     *   1~4 制 → scoreMin=1, scoreBase=4 → 5 - raw
     *   0~3 制 → scoreMin=0, scoreBase=3 → 3 - raw
     * </pre>
     *
     * <p>常见的写法 {@code (scoreBase + 1) - raw} **只在 1 起始的分值域成立**：
     * 0~3 制代入得 4，超出该题包的分值域上限（3），是一个**不报错的静默错值**。
     */
    public int applyReverse(int rawScore, boolean reverseScored) {
        if (!reverseScored) {
            return rawScore;
        }
        return scoreMin + scoreBase - rawScore;
    }

    /**
     * 按分界值表定档。
     *
     * <p>新体系的题包没有阈值表，恒返回 NONE —— 真正的定档在
     * {@link ScoringEngine#evaluateDimensions} 里按维度做。
     * 保留方法是为了让老调用点（若有）仍能编译通过。
     */
    public RiskLevel levelFromThresholds(int value) {
        if (thresholds == null || thresholds.isEmpty()) {
            return RiskLevel.NONE;
        }
        for (ThresholdBand band : thresholds) {
            if (value <= band.max()) {
                return band.level();
            }
        }
        return thresholds.get(thresholds.size() - 1).level();
    }
}