package com.psy.xinyuzhihu.scoring;

/**
 * 逐题明细（落 assessment_answer 一行）。
 *
 * @param questionNo      题号
 * @param rawScore        所选选项的原始分值
 * @param finalScore      换算后的计分分值
 * @param dimension       维度中文名
 * @param reverseScored   是否反向计分
 * @param isCrisisItem    是否危机条目
 * @param crisisThreshold 危机阈值
 */
public record ScoringDetail(
        int questionNo,
        int rawScore,
        int finalScore,
        String dimension,
        boolean reverseScored,
        boolean isCrisisItem,
        int crisisThreshold) {
}