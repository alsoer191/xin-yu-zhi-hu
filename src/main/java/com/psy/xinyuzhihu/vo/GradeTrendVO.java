package com.psy.xinyuzhihu.vo;

import lombok.Data;

import java.util.List;

/**
 * 近 12 个月各年级的预警趋势（折线）。
 *
 * <p>{@code months} 是**固定的 12 个自然月**（含本月），即使某个月一条工单都没有也保留 ——
 * 折线的 x 轴必须等距，按"有数据的月份"生成会让时间轴忽长忽短，
 * 看图的人会把"那个月没数据"误读成"那个月没预警"。
 *
 * <p>{@code data} 与 {@code months} **按位置一一对应**（不是 map）。少一个月会让整条线左移一格，
 * 而这种错位在图上看起来完全合理 —— 所以宁可填 0，也不要跳过没有数据的月份。
 */
@Data
public class GradeTrendVO {

    private List<String> months;

    private List<Series> series;

    @Data
    public static class Series {

        /** 年级，如 "2023" */
        private String grade;

        /** 与 months 等长，缺失的月份填 0 */
        private List<Long> data;

        public static Series of(String grade, List<Long> data) {
            Series s = new Series();
            s.setGrade(grade);
            s.setData(data);
            return s;
        }
    }
}
