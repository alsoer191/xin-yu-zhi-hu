package com.psy.xinyuzhihu.entity;

import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

/**
 * 学生预约单（任务9）。
 *
 * <p>状态机（{@link #STATUS_*}）：
 * <pre>
 *   0 待确认 ──老师确认──> 1 已确认 ──到点后──> 2 已完成
 *      │                     │
 *      └──任一方取消──> 3 已取消   └──学生没来──> 4 已爽约
 * </pre>
 * 0/1 是**活跃**状态（占着时段）；2/3/4 是终态（时段被释放，可以被别人再约）。
 *
 * <p>⚠️ {@link #activeSlot} 是并发占位的实现细节，业务代码不要直接读写它 ——
 * 用 {@link com.psy.xinyuzhihu.service.BookingService} 里的状态迁移方法，
 * 那里集中维护"改状态时同步改占位列"这条不变量。
 * 手动 setStatus(3) 而不清 activeSlot，会让这个时段永远约不出去，且不会报错。
 */
@Data
@TableName("psych_booking")
public class PsychBooking {

    public static final int STATUS_PENDING = 0;
    public static final int STATUS_CONFIRMED = 1;
    public static final int STATUS_DONE = 2;
    public static final int STATUS_CANCELLED = 3;
    public static final int STATUS_NO_SHOW = 4;

    /** 活跃状态：占着时段，不能被第二个人约 */
    public static final java.util.Set<Integer> ACTIVE = java.util.Set.of(STATUS_PENDING, STATUS_CONFIRMED);

    private Long id;

    private String bookingNo;

    private Long slotId;

    private Long studentId;

    private Long psychId;

    private LocalDate slotDate;

    private LocalTime startTime;

    private LocalTime endTime;

    private Integer status;

    private String topic;

    private Long warningId;

    /** 活跃占位：活跃单 = slotId，终态 = null。唯一键 (slot_id, active_slot) 靠它生效 */
    private Long activeSlot;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;

    @TableLogic
    private Boolean deleted;

    public boolean isActive() {
        return status != null && ACTIVE.contains(status);
    }
}