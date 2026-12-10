package com.psy.xinyuzhihu.entity;

import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 图文干预方案（12 条，人工撰写）。
 *
 * <p>匹配维度是 tag × college × grade × risk 的四元组，target_* 为 null 表示"通用"。
 * 匹配优先级（priority 越小越优先）由 Service 层控制：
 * 学院+年级+标签全中 &gt; 学院+标签 &gt; 标签 &gt; 通用。
 *
 * <p>cover_gradient 是**入库字段**，不是前端推导的：无封面图时 PlanCard 用它渲染
 * 渐变色封面。此前 plans.js 的注释声称"数据库无对应列"，与消费方 PlanCard.vue
 * 的注释互相矛盾；以消费方为准（缺了会退化成纯色块），故入库。
 * 逐条手配而非按哈希推导 —— 哈希会给"危机干预"配出与语义无关的颜色。
 */
@Data
@TableName("intervention_plan")
public class InterventionPlan {

    private Integer id;

    private String title;

    /** 封面图路径（/img/plan/xxx.jpg），可为空，为空时前端用 coverGradient 回退 */
    private String coverImage;

    private String summary;

    /** 正文，前端按段落渲染 */
    private String content;

    /** 目标年级，null = 通用 */
    private String targetGrade;

    /** 目标问题标签 */
    private String targetProblem;

    private String targetRisk;

    private String planCode;

    /** 目标学院，null = 通用 */
    private String targetCollege;

    /** 匹配优先级，越小越优先 */
    private Integer priority;

    private Integer readMinutes;

    private Integer status;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;

    @TableLogic
    private Boolean deleted;

    private String coverGradient;
}
