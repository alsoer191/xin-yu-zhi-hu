package com.psy.xinyuzhihu.vo;

import com.psy.xinyuzhihu.entity.InterventionLog;
import com.psy.xinyuzhihu.entity.SysUser;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 一条干预记录（工作台时间轴的一节）。
 *
 * <h3>counselorName 为什么需要额外传一个 SysUser</h3>
 * <p>{@code intervention_log} 表上只有 {@code counselor_id}，**没有姓名列**。
 * 姓名不能从凭证里取：那条记录可能是别的辅导员（甚至已经调岗/删号的人）写的，
 * 追溯的价值恰恰在于如实显示"当时是谁写的"。所以这里按 counselor_id 批查 sys_user，
 * 取不到就留空 —— 不要用当前登录人的名字顶上，那会把历史记录写错人。
 *
 * <p>{@code fromStatus → toStatus} 是这条记录造成的状态流转，由服务端状态机写入，
 * 前端不可指定。时间轴靠它把"一串记录"读成"工单是怎么走过来的"。
 */
@Data
public class InterventionLogVO {

    private Long id;

    private Long warningId;

    private Long counselorId;

    /** 记录人姓名；账号已删时为 null */
    private String counselorName;

    /** TALK / FAMILY / REFERRAL / FOLLOWUP */
    private String logType;

    private String content;

    /** 沟通对象（家长 / 学生本人 / 校医院…），未填时为 null */
    private String target;

    /** 实际接触时间，可能早于录入时间 */
    private LocalDateTime contactTime;

    private String fromStatus;

    private String toStatus;

    private LocalDateTime createTime;

    public static InterventionLogVO of(InterventionLog log, SysUser counselor) {
        return of(log, counselor == null ? null : counselor.getRealName());
    }

    /**
     * 只给姓名的重载，给"刚写下这条记录的人"用。
     *
     * <p>那个场景里姓名本来就在手上（{@link com.psy.xinyuzhihu.security.LoginUser#getRealName()}），
     * 为了凑一个 SysUser 再查一次库是白花的往返 —— 而这个人此刻就在写记录，
     * 姓名不可能与库里不一致。
     */
    public static InterventionLogVO of(InterventionLog log, String counselorName) {
        InterventionLogVO vo = new InterventionLogVO();
        vo.setId(log.getId());
        vo.setWarningId(log.getWarningId());
        vo.setCounselorId(log.getCounselorId());
        vo.setLogType(log.getLogType());
        vo.setContent(log.getContent());
        vo.setTarget(log.getTarget());
        vo.setContactTime(log.getContactTime());
        vo.setFromStatus(log.getFromStatus());
        vo.setToStatus(log.getToStatus());
        vo.setCreateTime(log.getCreateTime());
        vo.setCounselorName(counselorName);
        return vo;
    }
}
