package com.psy.xinyuzhihu.common;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * 服务端"现在几点"的唯一出口。
 *
 * <p>存在的理由只有一个：{@code LocalDateTime.now()} 会用 **JVM 默认时区**，
 * 而这个时区是部署环境决定的，不是我们决定的。JVM 跑在 UTC 时，所有"今天"都会
 * 差 8 小时 —— 症状是复测冷却"有时提前一天、有时延后一天"地飘，
 * 会话号里的日期段在晚上 8 点后集体跳到第二天，工单的 24 小时时限也会偏。
 * 这几处分散在多个 service 里，各写各的 {@code LocalDateTime.now()} 时
 * 只有其中一处忘了带时区是看不出来的。
 *
 * <p>⚠️ {@code spring.jackson.time-zone} **管不到这里** —— 它只影响 JSON 的
 * 序列化与反序列化，不影响 {@code LocalDateTime.now()}。两者容易混为一谈。
 *
 * <p>固定 GMT+8（而非依赖服务器配置）符合本项目的实际使用场景：
 * 全部用户、全部演示数据都在东八区，时间语义按东八区解释才与人对得上。
 */
public final class AppTime {

    private AppTime() {
    }

    public static final ZoneId ZONE = ZoneId.of("GMT+8");

    /** 东八区的当前时刻 */
    public static LocalDateTime now() {
        return LocalDateTime.now(ZONE);
    }

    /** 东八区的今天 */
    public static LocalDate today() {
        return LocalDate.now(ZONE);
    }
}
