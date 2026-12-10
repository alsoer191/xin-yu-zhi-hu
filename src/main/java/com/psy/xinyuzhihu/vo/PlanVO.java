package com.psy.xinyuzhihu.vo;

import com.psy.xinyuzhihu.entity.InterventionPlan;
import lombok.Data;

/**
 * 图文干预方案（对应前端 mock 的 plan 对象字段名，全部 camelCase）。
 *
 * <p>⚠️ 库里真实列名是 {@code target_problem} / {@code target_risk} / {@code cover_image} /
 * {@code read_minutes} —— 与计划文档里写的 {@code main_tag} / {@code risk_level} /
 * {@code cover_img} 不同。以库为准：{@code plans.js} 的表头注释也是这么对齐的。
 *
 * <p>字段集合与 mock 返回的对象一致。其中 targetProblem / targetRisk / priority
 * 前端不用来渲染，但 mock 也把它们下发了；保持一致的目的是让"逐页比对 mock 与真实响应"
 * 这一步没有无意义的差异。
 */
@Data
public class PlanVO {

    private String planCode;

    private String title;

    /** 封面图路径，为空时前端用 coverGradient 回退 */
    private String coverImage;

    private String coverGradient;

    private String summary;

    /** 正文，前端按空行切段渲染 */
    private String content;

    private String targetGrade;

    private String targetCollege;

    private String targetProblem;

    private String targetRisk;

    private Integer priority;

    private Integer readMinutes;

    public static PlanVO from(InterventionPlan plan) {
        PlanVO vo = new PlanVO();
        vo.setPlanCode(plan.getPlanCode());
        vo.setTitle(plan.getTitle());
        vo.setCoverImage(plan.getCoverImage());
        vo.setCoverGradient(plan.getCoverGradient());
        vo.setSummary(plan.getSummary());
        vo.setContent(plan.getContent());
        vo.setTargetGrade(plan.getTargetGrade());
        vo.setTargetCollege(plan.getTargetCollege());
        vo.setTargetProblem(plan.getTargetProblem());
        vo.setTargetRisk(plan.getTargetRisk());
        vo.setPriority(plan.getPriority());
        vo.setReadMinutes(plan.getReadMinutes());
        return vo;
    }
}
