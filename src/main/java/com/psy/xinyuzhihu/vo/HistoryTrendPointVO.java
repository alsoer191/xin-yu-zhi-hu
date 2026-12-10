package com.psy.xinyuzhihu.vo;

import lombok.Data;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 分级详情里「历史趋势」表的行 —— 该学生历次各维度的均分百分比。
 *
 * <p>老版本这里只有 {@code SDS} / {@code SAS} 两列（Zung 氏标准分，有中国常模、跨时点可比）。
 * 新体系不再使用 SDS/SAS 量表，但"跨时点可比"这个诉求没有消失，
 * 于是换成同样可比的东西：<strong>各维度的均分百分比</strong>。
 * 每个维度都是"本维度得分 / 本维度满分"，与题量无关，所以一级（10 题）
 * 和三级（20 题）的同一个维度可以直接放进同一列比较。
 *
 * <p>用 Map 而不是几十个具名字段，理由同 {@link TrendPointVO}：
 * 维度是数据驱动的，列由前端按轴序渲染。
 */
@Data
public class HistoryTrendPointVO {

    /** yyyy-MM-dd */
    private String date;

    /** 维度枚举名 → 均分百分比 0~100；该次未测的维度不出现 */
    private Map<String, Integer> dims = new LinkedHashMap<>();

    public void put(String dimensionCode, Integer percent) {
        if (dimensionCode != null && percent != null) {
            dims.put(dimensionCode, percent);
        }
    }
}