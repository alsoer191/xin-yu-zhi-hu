package com.psy.xinyuzhihu.scoring;

/**
 * 计分规则。
 *
 * <p>取值字符串与 scale_info.scoring_rule 列、前端 SCALE_DEFS 的 scoringRule 一致。
 */
public enum ScoringRule {

    /** 粗分即得分（PHQ-2/GAD-2/PHQ-9/GAD-7） */
    SUM,

    /** 标准分 = 粗分 × 1.25 取整数部分，得分取标准分（SDS/SAS） */
    SUM_X125,

    /** 不按总分分层，任一条目阳性即危机（C-SSRS） */
    CRISIS
}
