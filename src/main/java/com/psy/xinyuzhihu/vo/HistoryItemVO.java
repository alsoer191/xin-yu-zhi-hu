package com.psy.xinyuzhihu.vo;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 历史列表的一条 = **一次测评**（不是一行记录）。
 *
 * <p>这个粒度是刻意的：assessment_record 一行一量表，一次二级筛查要落 6 行。
 * 按行铺出来，学生会以为自己做过了 6 次测评。前端 AssessmentHistory.vue
 * 的注释也写着同样的话 —— 两侧对"一次测评"的理解必须一致。
 */
@Data
public class HistoryItemVO {

    /** 即 session_no，也是结果页的路由参数 */
    private String sessionId;

    /** 这次测评**开始**的时间（会话第一行），不是最后一行的落库时间 */
    private LocalDateTime createTime;

    /** 本次做过的量表编码，按级别与作答顺序（前端用 shortName 拼成 "PHQ-9 · GAD-7"） */
    private List<String> scales;

    /** 会话级风险等级（与结果页、首页同一个口径，见 AssessmentService.sessionRiskLevel） */
    private String riskLevel;
}
