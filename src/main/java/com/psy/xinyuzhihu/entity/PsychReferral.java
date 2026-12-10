package com.psy.xinyuzhihu.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.Set;

/**
 * 心理老师：辅导员推送来的高危学生（任务11）。
 *
 * <p>这张表是心理老师端"我的学生"的**唯一来源**。它不是按学院年级切出来的，
 * 而是一条条指派 —— 与辅导员的 Scope 体系刻意分开，理由见
 * {@code sql/mysql/114_psych_referral.sql} 的表头注释。
 */
@Data
@TableName("psych_referral")
public class PsychReferral {

    /** 已推送，老师还没开始处理 */
    public static final String STATUS_PENDING = "pending";
    /** 老师在跟进 */
    public static final String STATUS_FOLLOWING = "following";
    /** 已结案 */
    public static final String STATUS_RESOLVED = "resolved";
    /** 退回（不是需要中心介入的情况） */
    public static final String STATUS_REJECTED = "rejected";

    /** 还在老师手上、需要继续花时间的两个状态 */
    public static final Set<String> ACTIVE = Set.of(STATUS_PENDING, STATUS_FOLLOWING);

    @TableId(type = IdType.AUTO)
    private Long id;

    private String referralNo;

    /** 来源工单。推送必须挂在一条工单上 —— "孤立的推送"没有风险依据，回看时无法解释 */
    private Long warningId;

    private Long studentId;

    /** 发起推送的辅导员 */
    private Long counselorId;

    /** 指派给哪位心理老师；NULL 表示"全体心理老师都能接走" */
    private Long psychId;

    /** 推送那一刻的风险等级快照 */
    private String riskLevel;

    private String reason;

    private String status;

    /** 学生为此建立的预约（可空） */
    private Long bookingId;

    private String progress;

    private String handleNote;

    private LocalDateTime handleTime;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;

    @TableLogic
    private Boolean deleted;

    /** 是否还在这位老师手上 */
    public boolean isActive() {
        return status != null && ACTIVE.contains(status);
    }
}