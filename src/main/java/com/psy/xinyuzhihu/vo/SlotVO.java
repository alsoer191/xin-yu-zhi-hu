package com.psy.xinyuzhihu.vo;

import com.psy.xinyuzhihu.entity.PsychBooking;
import com.psy.xinyuzhihu.entity.PsychSlot;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalTime;

/**
 * 学生端看到的"可约空档"。
 *
 * <p>设计要点：**不暴露老师的真实姓名**，只给一个"某老师"与一个稳定的心理老师编号。
 *
 * <p>为什么不给姓名 —— 学生的顾虑不是抽象的"隐私"，而是具体的：
 * "万一约到的老师是我室友的家长""万一是给我们上过课的人"。
 * 一旦能看到名字，学生会在预约前先搜一遍这个人，于是"约了再说"变成"先判断值不值得约"，
 * 而这恰好是需要被打断的那一步。学校心理中心的通行做法也是先排班、见面才知道是谁。
 *
 * <p>但也不做完全的匿名：同一个老师在一周里编号一致（P1/P2…），
 * 连续约同一个人时学生能知道自己约的是同一位 —— 这是建立信任需要的连续性。
 */
@Data
public class SlotVO {

    private Long id;

    private LocalDate date;

    private LocalTime startTime;

    private LocalTime endTime;

    /** 时段文案，如 "周四 14:00-14:50"（后端拼好，前端不再做时间格式化） */
    private String label;

    /** 稳定的匿名编号：P1、P2…。按 psychId 排序生成，同一周内一致 */
    private String psychCode;

    /** 老师开放时的一句话介绍（可空） */
    private String psychIntro;

    /** 这个时段已被约掉（学生端仍显示，只是不可点 —— 让学生知道"这里真的有人约"） */
    private boolean taken;

    /** 该时段下我自己的活跃预约 id（可空）。有值时显示"你已预约"而不是让他再点一次 */
    private Long myBookingId;

    public static SlotVO of(PsychSlot slot, String code, boolean taken, Long myBookingId) {
        SlotVO vo = new SlotVO();
        vo.setId(slot.getId());
        vo.setDate(slot.getSlotDate());
        vo.setStartTime(slot.getStartTime());
        vo.setEndTime(slot.getEndTime());
        vo.setLabel(labelOf(slot.getSlotDate(), slot.getStartTime(), slot.getEndTime()));
        vo.setPsychCode(code);
        vo.setTaken(taken);
        vo.setMyBookingId(myBookingId);
        return vo;
    }

    /** "周四 14:00-14:50" */
    public static String labelOf(LocalDate date, LocalTime start, LocalTime end) {
        if (date == null || start == null || end == null) {
            return "";
        }
        String[] week = {"一", "二", "三", "四", "五", "六", "日"};
        return "周" + week[date.getDayOfWeek().getValue() - 1] + " "
                + start.toString().substring(0, 5) + "-" + end.toString().substring(0, 5);
    }

    /** 给"我的预约"用的工厂：字段含义换成"我约的这个空档" */
    public static SlotVO ofBooking(PsychBooking booking, String code) {
        SlotVO vo = new SlotVO();
        vo.setId(booking.getSlotId());
        vo.setDate(booking.getSlotDate());
        vo.setStartTime(booking.getStartTime());
        vo.setEndTime(booking.getEndTime());
        vo.setLabel(labelOf(booking.getSlotDate(), booking.getStartTime(), booking.getEndTime()));
        vo.setPsychCode(code);
        vo.setTaken(booking.isActive());
        vo.setMyBookingId(booking.getId());
        return vo;
    }
}