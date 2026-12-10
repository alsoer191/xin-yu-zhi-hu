package com.psy.xinyuzhihu.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalTime;

/**
 * 心理老师开放一段可约时间。
 *
 * <p>刻意**不做"批量开放整周"**：那种写法通常带一键"每天 9-17 点全部开放"，
 * 于是老师开完就不再管，学生约到的是理论时间而不是老师真的空着的时间。
 * 一段一段开，是在逼老师对着真实日程做承诺。
 */
@Data
public class SlotCreateDTO {

    @NotNull(message = "请选择日期")
    private LocalDate date;

    @NotNull(message = "请选择开始时间")
    private LocalTime startTime;

    @NotNull(message = "请选择结束时间")
    private LocalTime endTime;
}