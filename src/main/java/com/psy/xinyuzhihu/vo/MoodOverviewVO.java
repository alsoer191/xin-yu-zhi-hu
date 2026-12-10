package com.psy.xinyuzhihu.vo;

import lombok.Data;

import java.time.LocalDate;
import java.util.List;

/**
 * 情绪打卡页的首屏数据（任务8）。
 *
 * <p>一次请求给全页面要的东西，而不是让学生端连发四个请求：
 * 首页加载时任何一个请求慢都会拖出"半屏空白"，而这几项反正都来自同一张表。
 */
@Data
public class MoodOverviewVO {

    /** 最近一次打卡；从未打卡为 null */
    private Day today;

    /** 连续打卡天数（今天没打、昨天打了，仍然算连续 —— 不能一早起来就归零） */
    private int streakDays;

    /** 本周（周一到今天）已打卡天数 */
    private int weekDays;

    /** 本周应打卡天数（今天星期几就是几天，周一 = 1） */
    private int weekTarget;

    /** 本周平均分（1~5，保留一位小数）；本周还没打卡为 null */
    private Double weekAverage;

    /** 最近 14 天（含周末）的打卡，按日期正序。没打卡的日子不在列表里，由前端补空 */
    private List<Day> recent;

    /** 五级情绪的固定文案，前端直接用，避免两边各写一份 */
    private List<String> levelLabels;

    /** 与 levelLabels 一一对应的颜色 */
    private List<String> levelColors;

    /**
     * 一条打卡。
     *
     * <p>{@code moodLevel} 是语义（1=状态良好 … 5=严重不适），{@code moodScore} 是画折线用的有序分数。
     * 两者目前同值，分开只是因为以后"五级改四级"时不能让历史曲线乱掉。
     */
    @Data
    public static class Day {
        private LocalDate date;
        private Integer moodLevel;
        private Integer moodScore;
        private String label;
        private String color;
        private String tags;
        private String note;

        /** 星期几（1=周一 … 7=周日），前端排周视图用 */
        private int dayOfWeek;
    }
}