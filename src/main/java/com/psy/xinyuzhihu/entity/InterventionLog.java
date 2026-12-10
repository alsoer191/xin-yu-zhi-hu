package com.psy.xinyuzhihu.entity;

import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 干预记录（谈心谈话 / 家校沟通 / 转介 / 回访）。
 *
 * <p>from_status → to_status 记录了**这次操作造成的状态流转**。
 * 存下来而不是从工单当前状态反推，是因为工单可能被多次操作，
 * 反推只能得到最终值，而"谁在什么时候把它从待处理推到干预中"是追责与复盘的关键。
 */
@Data
@TableName("intervention_log")
public class InterventionLog {

    private Long id;

    private Long warningId;

    private Long counselorId;

    /** TALK / FAMILY / REFERRAL / FOLLOWUP */
    private String logType;

    private String content;

    private LocalDateTime createTime;

    /** 干预对象，如"学生本人"、"家长"、"校医院" */
    private String target;

    private LocalDateTime contactTime;

    private String fromStatus;

    private String toStatus;

    @TableLogic
    private Boolean deleted;
}
