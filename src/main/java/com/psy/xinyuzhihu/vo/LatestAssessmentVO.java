package com.psy.xinyuzhihu.vo;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 首页"最近一次测评"摘要卡。
 *
 * <p>字段与前端 {@code StudentHome.vue} 逐字段对应：
 * {@code latest.riskLevel} / {@code latest.crisis} / {@code latest.mainTag} /
 * {@code latest.sessionId} / {@code latest.createTime}。
 * 少任何一个都不会报错 —— 卡片会静默少一行字，或"查看详情"按钮点了没反应
 * （sessionId 为 undefined 时路由进去查不到）。这类静默缺失是联调里最难发现的，
 * 所以此处字段名刻意与前端读取路径完全一致。
 */
@Data
public class LatestAssessmentVO {

    /** 即 session_no，结果页的路由参数 */
    private String sessionId;

    private LocalDateTime createTime;

    /** 会话级风险等级，与结果页/历史列表同一口径（见 AssessmentService.sessionRiskLevel） */
    private String riskLevel;

    /** 本会话（含历级）是否命中过危机条目 —— 一旦为 true 就不再回落 */
    private boolean crisis;

    /** 主要问题标签，用于首页那句"按主要问题标签「X」匹配方案" */
    private String mainTag;
}
