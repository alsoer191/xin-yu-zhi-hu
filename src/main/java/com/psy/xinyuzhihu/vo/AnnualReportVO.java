package com.psy.xinyuzhihu.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * 年度个人心理年报（任务6："年度个人心理年报"）。
 *
 * <p>── 为什么单独一份，而不是"把历史列表拼起来" ──
 * 历史列表回答的是"我做过几次、结果是什么"，
 * 年报要回答的是"这一年我发生了什么变化"。
 * 那需要聚合：测评了几次、风险怎么流动、哪个维度在变好、打卡有没有坚持。
 * 这些东西在原始记录里都不存在，必须算出。
 *
 * <p>── 一条设计红线 ──
 * 年报**不下结论、不给诊断**。它只陈述"这一年记录了什么"，
 * 变化的解读留给学生自己和老师。一个历史均值 55 的维度，
 * 既要能读成"一直困扰"，也要能读成"半年从 70 降到 40，已经在好转"——
 * 哪种是真相，机器不知道。
 */
@Data
public class AnnualReportVO {

    /** 年份，如 2026 */
    private int year;

    /** 这一年有记录吗；false 时前端整页换成"这一年还没有记录" */
    private boolean hasData;

    /** 一句话总览，如"这一年你做了 3 次测评，情绪打卡坚持了 47 天" */
    private String summary;

    /** 测评次数（按会话算，一次三级流程 = 1 次） */
    private int assessmentCount;

    /** 情绪打卡天数 */
    private int moodDays;

    /** 最长连续打卡天数 */
    private int moodStreak;

    /** 出现过的风险等级次数，按严重度从高到低，只列 count>0 的 */
    private List<RiskCount> riskFlow;

    /** 全年 12 个月的打卡均值；没打卡的月份是 null（不是 0——0 会拉低曲线） */
    private List<BigDecimal> moodByMonth;

    /** 维度变化：首测 vs 末测。困扰度越低越好，所以 delta<0 就是变好了 */
    private List<DimensionChange> changes;

    /** 值得说一句的观察，由后端按事实生成，不是 AI 编的 */
    private List<String> highlights;

    /** 可选：AI 写给这一年的几句话；AI 不可用时为空，前端不显示这一块 */
    private String aiNote;

    /** 全年最长连续打卡发生在哪个月（"3 月"），没有就 null */
    private String bestStreakMonth;

    @Data
    public static class RiskCount {
        private String level;
        private String label;
        private int count;
    }

    /**
     * 一个维度的年度变化。
     *
     * <p>first/last 都是**困扰度**（0~100，越高越困扰），与雷达图同一口径。
     */
    @Data
    public static class DimensionChange {
        private String code;
        private String label;

        /** 年初第一次测得的困扰度 */
        private Integer first;

        /** 年末最后一次测得的困扰度 */
        private Integer last;

        /** last - first：负数 = 变轻了；null 表示只测过一次，谈不上变化 */
        private Integer delta;

        /** 变化方向：better / worse / steady / unknown */
        private String trend;

        /** 这一年测到这个维度的次数 */
        private int samples;

        /** 全年最低 / 最高困扰度，用来说明起伏 */
        private Integer min;
        private Integer max;
    }

    /** 方便前端直接拿来当图例 */
    private Map<String, String> trendLabels;
}