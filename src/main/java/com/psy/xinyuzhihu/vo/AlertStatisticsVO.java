package com.psy.xinyuzhihu.vo;

import lombok.Data;

/**
 * 预警看板顶部的六个计数。
 *
 * <p>{@code total} 是工单总数（含已结案），其余按状态/等级分列。前端两处读它：
 * 看板读 crisis/high/pending/following/closed，工作台读 total/crisis/pending/closed，
 * 并集就是下面这七个字段 —— 一个都不能少，少了那个格子会显示「—」。
 *
 * <p>{@code referred} 目前没有消费者，但**保留**：它是状态机里的一个真实状态
 * （转介后回访归档），少一个计数会让"总数 = 各状态之和"这条心算在页面上对不上。
 */
@Data
public class AlertStatisticsVO {

    private long total;

    private long pending;

    private long following;

    private long referred;

    private long closed;

    /** 风险等级为 CRISIS 的工单数（与状态无关） */
    private long crisis;

    /** 风险等级为 HIGH 的工单数 */
    private long high;
}
