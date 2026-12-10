package com.psy.xinyuzhihu.vo;

import com.psy.xinyuzhihu.entity.PsychBooking;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

/**
 * 预约单视图 —— 学生端"我的预约"与心理老师端"我的日程"共用。
 *
 * <p>字段分三类，前端按角色取舍：
 * <ul>
 *   <li>单本身：id / bookingNo / status / statusText / topic / createTime；</li>
 *   <li>时间：date / startTime / endTime / label（拼好的"周四 14:00-14:50"）；</li>
 *   <li>人：对**学生**只给 psychCode（匿名编号）；对**老师**给 studentName / 学院年级班级。</li>
 * </ul>
 *
 * <p>为什么不在同一个字段里装两种东西（比如 name 有时是老师有时是学生）：
 * 那种"看角色变含义"的字段会让前端 JSON 调试变得不可信 ——
 * 同一个 key 在两端抓包里语义不同，出错时没法直接对比。
 * 用独立字段、按角色留空，抓包里一眼能看出"这一条是给谁看的"。
 */
@Data
public class BookingVO {

    private Long id;

    private String bookingNo;

    /** 0 待确认 / 1 已确认 / 2 已完成 / 3 已取消 / 4 已爽约 */
    private Integer status;

    /** 状态中文：学生端看"待老师确认"，老师端看"待你确认"——文案由服务层按角色给 */
    private String statusText;

    private String topic;

    private LocalDate date;

    private LocalTime startTime;

    private LocalTime endTime;

    private String label;

    /** 对学生的视角：老师匿名编号 P1/P2… */
    private String psychCode;

    /** 对老师的视角：学生姓名 */
    private String studentName;

    /** 对老师的视角：学院 / 年级 / 班级 */
    private String studentCollege;

    private String studentGrade;

    private String studentClassName;

    /**
     * 学生的联系方式与学号（只给心理老师看）。
     *
     * <p>老师要在见面前认人：同名同班的情况在高校里一点都不罕见，
     * 只给姓名等于让老师到了门口再猜。学号和手机号是学校内部本就公开的信息，
     * 而辅导员端本来就有学生的完整档案，所以这里**不额外放宽**任何权限 ——
     * 只是把老师本来就要问辅导员的那句话提前答了。
     *
     * <p>对**学生自己的预约**这三个字段一律留空：学生不应该从预约单里
     * 反查到同学的手机号（{@code byStudents} 走辅导员端时也只填前三个字段）。
     */
    private String studentNo;

    private String studentPhone;

    private String studentGender;

    /** 来源预警工单（辅导员推过来的预约才有） */
    private Long warningId;

    private LocalDateTime createTime;

    /**
     * 服务端算好的"下一步能做什么"。
     *
     * <p>把按钮该不该亮放在后端，而不是前端各自判断状态码：
     * 状态机（0→1→2、3/4 为终态）只在一个地方维护，
     * 前端加一个按钮不会造成"点了才报错"，后端加一个状态也不会漏掉某个前端。
     * 这与预警工作台的 nextStatuses 是同一种做法。
     */
    private Boolean canConfirm;

    private Boolean canCancel;

    private Boolean canComplete;

    private Boolean canNoShow;

    public static BookingVO of(PsychBooking b) {
        BookingVO vo = new BookingVO();
        vo.setId(b.getId());
        vo.setBookingNo(b.getBookingNo());
        vo.setStatus(b.getStatus());
        vo.setStatusText(statusTextOf(b.getStatus()));
        vo.setTopic(b.getTopic());
        vo.setDate(b.getSlotDate());
        vo.setStartTime(b.getStartTime());
        vo.setEndTime(b.getEndTime());
        vo.setLabel(SlotVO.labelOf(b.getSlotDate(), b.getStartTime(), b.getEndTime()));
        vo.setWarningId(b.getWarningId());
        vo.setCreateTime(b.getCreateTime());

        // 可执行动作完全由状态决定（时间维度由服务层再收紧：过期不能确认）
        vo.setCanConfirm(b.getStatus() != null && b.getStatus() == PsychBooking.STATUS_PENDING);
        vo.setCanCancel(b.getStatus() != null
                && (b.getStatus() == PsychBooking.STATUS_PENDING || b.getStatus() == PsychBooking.STATUS_CONFIRMED));
        vo.setCanComplete(b.getStatus() != null && b.getStatus() == PsychBooking.STATUS_CONFIRMED);
        vo.setCanNoShow(b.getStatus() != null && b.getStatus() == PsychBooking.STATUS_CONFIRMED);
        return vo;
    }

    /** 中性文案：不预设"谁该做什么"，两端的差异化措辞由前端按角色微调 */
    public static String statusTextOf(Integer status) {
        if (status == null) {
            return "";
        }
        return switch (status) {
            case PsychBooking.STATUS_PENDING -> "待确认";
            case PsychBooking.STATUS_CONFIRMED -> "已确认";
            case PsychBooking.STATUS_DONE -> "已完成";
            case PsychBooking.STATUS_CANCELLED -> "已取消";
            case PsychBooking.STATUS_NO_SHOW -> "未到场";
            default -> "";
        };
    }
}