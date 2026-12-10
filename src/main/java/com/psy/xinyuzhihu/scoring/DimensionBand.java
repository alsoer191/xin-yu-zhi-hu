package com.psy.xinyuzhihu.scoring;

/**
 * 维度分档：pct 不超过 max 即落入该档。
 *
 * <p>与 {@link ThresholdBand} 的区别：那个是按量表的<strong>原始分</strong>分档（PHQ-9 ≥15），
 * 这个是按<strong>均分百分比</strong>分档（抑郁 ≥55%）。
 *
 * @param max   本档上限（含），最后一档恒为 100
 * @param level 档位
 * @param state 状态词（"状态良好"/"轻度困扰"/"明显困扰"/"需要关注"），进 AI 提示词与报告页
 */
public record DimensionBand(int max, RiskLevel level, String state) {
}