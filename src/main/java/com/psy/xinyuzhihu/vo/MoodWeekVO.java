package com.psy.xinyuzhihu.vo;

import lombok.Data;

import java.time.LocalDate;
import java.util.List;

/**
 * 一周情绪单（任务8 的"周末自动生成情绪一周折线图 / 情绪单打包存记录"）。
 *
 * <p>按需实时组装，**不落表**：存成周报快照的话，学生事后改了某天打卡，
 * 周报就会和明细对不上。这里每次读的是同一份明细，天然一致。
 *
 * <p>{@code days} 恒为 7 条（周一到周日），没打卡的那天 {@code checked=false} ——
 * 前端直接按 7 个点画折线，不用处理"这一周只有 3 条"的稀疏情况。
 */
@Data
public class MoodWeekVO {

    /** 本周周一 */
    private LocalDate from;

    /** 本周周日 */
    private LocalDate to;

    /** ISO 周序号，如 "2026-W46"，给情绪单做标题用 */
    private String weekLabel;

    private List<MoodOverviewVO.Day> days;

    /** 本周平均分；一天都没打为 null */
    private Double average;

    /** 本周最高/最低等级（1 最好、5 最差）；没打为 null */
    private Integer bestLevel;
    private Integer worstLevel;

    /** 本周打得最多、也最需要被照顾的那一级的文案 */
    private String trendHint;
}