package com.psy.xinyuzhihu.vo;

import com.psy.xinyuzhihu.scoring.RadarItem;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 一次测评的完整结果（结果页 / 历史回看）。
 *
 * <p>{@code sessionId} 同时是前端路由参数 {@code recordId}。
 *
 * <p>{@code createTime} 序列化成 {@code "2026-09-22T10:30:00"}（本地时区无后缀）。
 * 与 mock 的 {@code toISOString()}（带 Z 的 UTC）在显示上是等价的 ——
 * 两者经前端 {@code new Date(x)} 之后都是同一个本地时刻，不会差 8 小时。
 */
@Data
public class AssessmentResultVO {

    private String sessionId;

    /** 会话到达的最高级别 1~3 */
    private Integer level;

    private String riskLevel;

    private boolean crisis;

    private String crisisReason;

    private String mainTag;

    private LocalDateTime createTime;

    private List<RadarItem> radar;

    private List<PaperResultVO> paperResults;

    /** 按 mainTag 匹配的图文方案；未定标签时为空数组 */
    private List<PlanVO> plans;

    /**
     * 按年级 + 评分差异匹配的科普内容。
     *
     * <p>与 {@code plans} 是两件事，放在同一个响应里是因为它们都只在"这次测评收口后"
     * 才有意义：plans 是"要做什么"（干预方案），knowledge 是"为什么会这样、可以怎么想"
     * （科普内容）。前端在报告页把它们放在相邻的两个区块。
     */
    private KnowledgeRecommendVO knowledge;
}
