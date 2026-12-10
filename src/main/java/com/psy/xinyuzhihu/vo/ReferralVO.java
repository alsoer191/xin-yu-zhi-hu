package com.psy.xinyuzhihu.vo;

import com.psy.xinyuzhihu.entity.PsychReferral;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 推送单视图（心理老师端 / 辅导员端共用）。
 *
 * <p>同一个对象两边看到的内容**不一样**，由 {@code of(referral, student, viewer)}
 * 里的 stat 决定：辅导员的视角是"我推了谁、他那边处理到哪一步"，
 * 心理老师的视角是"谁被推给我、他是什么情况"。
 * 拆成两个 VO 会让前端在两页之间搬字段，而差异其实只有两三行。
 */
@Data
public class ReferralVO {

    private Long id;
    private String referralNo;
    private Long warningId;
    private Long studentId;
    private String studentName;
    private String studentNo;
    private String college;
    private String grade;
    private String className;

    private Long counselorId;
    private String counselorName;

    /**
     * 推送人（辅导员）的电话与所属学院。
     *
     * <p>用户 2026-11-19：「心理老师看推荐过来的学生能看到推荐过来学生的老师信息」。
     * 只给姓名时，心理老师想问一句"这孩子是您班上的吗""您跟他聊过几次"，
     * 还得回辅导员列表里搜人 —— 一条推送单本来就该自带"该找谁问"。
     *
     * <p>⚠️ 这两个字段只对心理老师视角有意义；辅导员看自己的名字与电话
     * 不构成新的信息暴露（他本来就知道）。学生端拿不到 ReferralVO
     * （{@code /referral/**} 只给 COUNSELOR / PSYCH），所以不涉及学生隐私。
     */
    private String counselorPhone;
    private String counselorCollege;

    private Long psychId;
    private String psychName;

    private String riskLevel;
    private String reason;
    private String status;
    private String statusText;
    private String progress;
    private String handleNote;
    private LocalDateTime handleTime;
    private LocalDateTime createTime;

    /** 已经等了多久（天）。待处理时用，让"这条放了一周"这件事在列表上看得见 */
    private long waitingDays;

    private Long bookingId;
    /** 学生那笔预约的时间文案；没有预约时为空 */
    private String bookingLabel;
    /** 学生那笔预约的状态文案 */
    private String bookingStatusText;

    /** 当前查看者能不能动这条（心理老师才有） */
    private boolean canHandle;

    public static String statusTextOf(String status) {
        if (status == null) {
            return "";
        }
        return switch (status) {
            case PsychReferral.STATUS_PENDING -> "待处理";
            case PsychReferral.STATUS_FOLLOWING -> "跟进中";
            case PsychReferral.STATUS_RESOLVED -> "已结案";
            case PsychReferral.STATUS_REJECTED -> "已退回";
            default -> status;
        };
    }
}