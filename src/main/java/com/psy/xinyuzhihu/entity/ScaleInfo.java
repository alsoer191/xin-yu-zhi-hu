package com.psy.xinyuzhihu.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 量表元信息（7 张）。
 *
 * <p>id 是前后端共享契约（1=PHQ2 … 7=CSSRS），由种子脚本用 IDENTITY_INSERT 显式指定，
 * 不是自增碰运气的结果。assessment_record.scale_id 依赖这 7 个值。
 *
 * <p>threshold_json / score_min / score_base / scoring_rule 做成**数据**而不是代码常量：
 * 分界值随常模更新而变，写进代码意味着每次调整都要重新发版。
 */
@Data
@TableName("scale_info")
public class ScaleInfo {

    private Integer id;

    private String scaleName;

    private String description;

    private Integer totalQuestions;

    private LocalDateTime createTime;

    /** PHQ2 / GAD2 / PHQ9 / GAD7 / SDS / SAS / CSSRS */
    private String paperCode;

    private String shortName;

    /** 筛查级别 1~3 */
    private Integer level;

    /** 分值域下限：SDS/SAS 为 1，PHQ/GAD 为 0 */
    private Integer scoreMin;

    /** 分值域上限：SDS/SAS 为 4，PHQ/GAD 为 3 */
    private Integer scoreBase;

    /** 计分规则，如 "1-4级评分" / "0-3级评分" */
    private String scoringRule;

    /** 分界值表 JSON，前端也读它 */
    private String thresholdJson;

    private Integer positiveCutoff;

    private Integer estimatedMinutes;

    /** 量表导语 */
    private String intro;

    private Integer status;

    private LocalDateTime updateTime;

    private Boolean deleted;
}
