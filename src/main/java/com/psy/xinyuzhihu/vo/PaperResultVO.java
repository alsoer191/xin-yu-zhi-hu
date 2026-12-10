package com.psy.xinyuzhihu.vo;

import com.psy.xinyuzhihu.scoring.ScoreResult;
import lombok.Data;

/**
 * 单个题包的计分结果投影（结果页与提交收口响应用）。
 *
 * <p>⚠️ 这是**裁剪后的投影**，不是整个 {@link ScoreResult}：
 * 逐题明细、维度明细、危机条目题号都不下发。危机条目题号尤其不能下发 ——
 * 它是分级披露里 tier 3 才可见的内容，混在结果页会绕开 {@code /alert/{id}/detail}
 * 的披露控制。
 *
 * <p><b>为什么还要下发 {@code percent} 与 {@code questionCount}</b>：
 * 13 维体系下报告页要把**题包行**摊平回维度（一个题包覆盖多个维度，如 L2-B 同时
 * 给焦虑与压力），摊平只靠 {@code scaleCode} 就能做，但每个维度要显示"原始百分比"
 * 就必须知道这一包满分是多少。{@code rawScore / percent} 是**包级**的量，不含任何
 * 逐题信息，也不会泄露危机条目题号，因此在披露口径上是安全的。
 */
@Data
public class PaperResultVO {

    private String scaleCode;

    private String scaleName;

    /** 反向换算后的粗分（危机条目照样计入） */
    private Integer rawScore;

    /**
     * 兼容字段：13 维体系下已没有 Zung 标准分，这里与 {@link #rawScore} 同值。
     *
     * <p>保留它是因为前端若干处按"标准分优先"读（历史趋势、旧报告），
     * 让它们继续有值比删字段再逐个改要安全。
     */
    private Integer standardScore;

    /** 用于与分界值比较的分，同样等于粗分 */
    private Integer score;

    /** NONE / LOW / MEDIUM / HIGH / CRISIS —— 该题包内最差的一个维度档位 */
    private String level;

    private Boolean crisisHit;

    /**
     * 该题包命中的反向计分题数。
     *
     * <p>这个字段是"反向计分确实生效了"的可视化证据，不是装饰：
     * 它由 assessment_answer 里 {@code is_reverse=1} 的行数统计得来，而不是常量。
     */
    private Integer reverseCount;

    /** 该题包的计分题数（不含防伪题） */
    private Integer questionCount;

    /** 粗分占满分的百分比，报告页显示"原始 64%" */
    private Integer percent;

    public static PaperResultVO of(ScoreResult result, int reverseCount) {
        return of(result, reverseCount, result.questionCount());
    }

    /**
     * @param questionCount 该题包的计分题数。库里重建的行拿不到作答明细，
     *                      由调用方按题包定义补上，避免页面上出现"0 题"。
     */
    public static PaperResultVO of(ScoreResult result, int reverseCount, int questionCount) {
        int fullMark = questionCount * com.psy.xinyuzhihu.scoring.ScoringEngine.OPTION_MAX;
        PaperResultVO vo = new PaperResultVO();
        vo.setScaleCode(result.paperCode());
        vo.setScaleName(result.paperName());
        vo.setRawScore(result.rawScore());
        vo.setStandardScore(result.rawScore());
        vo.setScore(result.rawScore());
        vo.setLevel(result.level().name());
        vo.setCrisisHit(result.crisisHit());
        vo.setReverseCount(reverseCount);
        vo.setQuestionCount(Math.max(questionCount, 0));
        vo.setPercent(fullMark <= 0 ? 0 : (int) Math.round(result.rawScore() * 100.0 / fullMark));
        return vo;
    }
}
