package com.psy.xinyuzhihu.vo;

import lombok.Data;

/**
 * 通用的「名称 + 数值」对，给大屏的四张分布图用。
 *
 * <p>形状就是 ECharts 的 {@code data} 项（{@code {name, value}}），后端不做任何
 * 前端专用的转换（比如把 value 换算成百分比）：饼图的 {d}% 由 ECharts 自己算，
 * 后端先算一遍会让"图上的百分比加起来不等于 100"这种小事变成两个真源。
 *
 * <p>{@code name} 的含义随接口而变 —— 学院名、年级、风险等级枚举、问题标签，
 * 四者都可能用它，所以这里不写枚举校验，由各自的 service 保证取值。
 */
@Data
public class NameValueVO {

    private String name;

    private long value;

    public static NameValueVO of(String name, long value) {
        NameValueVO vo = new NameValueVO();
        vo.setName(name);
        vo.setValue(value);
        return vo;
    }
}
