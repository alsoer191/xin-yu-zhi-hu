package com.psy.xinyuzhihu.scoring;

/**
 * 分界值区间：{@code value <= max} 命中该档。
 *
 * @param max   该档的上界（含）
 * @param level 命中的风险等级
 */
public record ThresholdBand(int max, RiskLevel level) {
}
