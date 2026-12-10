package com.psy.xinyuzhihu.vo;

import lombok.Data;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 趋势折线上的一个点（一天一个点，每个维度一条线）。
 *
 * <p>新体系下折线从"四张量表的原始分"改成了"13 个维度的均分百分比（0~100）"。
 * 这不只是为了好看，而是因为量纲问题在新题库里无解：
 * PHQ-9 满分 27、SDS 标准分满分 100、C-SSRS 满分 6 —— 三条线画在同一张图上，
 * 一份"27 分里的 18 分"和"100 分里的 53 分"谁更糟，看图的人没有判断依据。
 * 换成百分比之后所有轴都是 0~100，同一水平线可以横向比较。
 *
 * <p>取值用 Map 而不是 13 个具名字段：具名字段意味着每加一个维度都要改 VO、
 * 改前端、两次发版；而维度的权威定义在 {@code ScaleDefs.dimensions()}，
 * 前端拿 {@code /assessment/dimensions} 的轴序去取 key 就够了。
 *
 * <p>缺失的维度**不放进 Map**（而不是放 0）：某天只测了一级（6 个维度），
 * 其余 7 个维度若画成 0 分，折线会掉到底部，看起来像"那天完全没问题"。
 */
@Data
public class TrendPointVO {

    /** yyyy-MM-dd */
    private String date;

    /** 维度枚举名（DEPRESSION/ANXIETY…）→ 均分百分比 0~100 */
    private Map<String, Integer> dims = new LinkedHashMap<>();

    public void put(String dimensionCode, Integer percent) {
        if (dimensionCode != null && percent != null) {
            dims.put(dimensionCode, percent);
        }
    }
}