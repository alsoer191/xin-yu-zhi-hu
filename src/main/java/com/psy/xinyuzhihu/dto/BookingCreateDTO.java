package com.psy.xinyuzhihu.dto;

import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 学生下单。
 *
 * <p>只提交 {@code slotId} 与一段 {@code topic} —— **日期、时间、老师全部由服务端从时段行取**。
 * 若让前端把时间也传上来，就会出现"我约的是周四 14:00，系统里记成了周五 09:00"
 * 这种对不上的记录，而两边抓包都"看起来对"。
 *
 * <p>{@code warningId} 可空：辅导员代为预约（高危推送给心理老师）时会带上；
 * 学生自己约不传。服务端会校验这张工单确实属于当前辅导员管辖范围。
 */
@Data
public class BookingCreateDTO {

    private Long slotId;

    /** 想聊什么。可不填 —— 逼着人先想清楚要说什么，会让一部分人直接放弃预约 */
    @Size(max = 480, message = "想聊的内容太长了，简单说两句就行")
    private String topic;

    private Long warningId;
}