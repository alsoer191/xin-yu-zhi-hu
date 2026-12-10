package com.psy.xinyuzhihu.vo;

import lombok.Data;

/**
 * 数据大屏顶部的五个总量指标。
 *
 * <p>五个数分属两类，页面上也是分开看的：
 * <ul>
 *   <li>{@code studentTotal} —— 管辖范围内的**在册学生账号数**（分母。它回答"我的盘子有多大"）</li>
 *   <li>其余四个 —— 工单口径（累计 / 危机 / 高风险 / 已结案）</li>
 * </ul>
 * 分母取 {@code sys_user} 的账号数而不是学籍库人数，是因为风险率只能拿
 * "有账号、可能被筛到的人"作分母；用学籍人数会让覆盖率低的时候风险率被稀释成
 * 一个很好看但没意义的数。班级卡片上那个「学籍 N / 已注册 M」才是展示口径差异的地方。
 */
@Data
public class StatsOverviewVO {

    private long studentTotal;

    private long warningTotal;

    private long crisisTotal;

    private long highTotal;

    private long closedTotal;
}
