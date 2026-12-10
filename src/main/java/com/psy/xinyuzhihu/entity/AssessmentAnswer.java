package com.psy.xinyuzhihu.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 逐题作答。
 *
 * <p>⚠️ 这张表**没有 deleted 列**（既有表结构如此），所以**不要**加 @TableLogic，
 * 也不要设 deleted 字段。加了会在每个查询后拼上 `WHERE deleted=0`，
 * SQL Server 报 Invalid column name 'deleted' —— 这不是启动期错误，
 * 而是等到真正读答案明细时才炸。
 *
 * <p>同一行同时存 raw_score（原始选择）与 final_score（反向换算后）：
 * 这是"计分正确性"的可视化证据，答辩时可以现场跑
 * <pre>
 *   SELECT question_no, raw_score, final_score, is_reverse
 *     FROM assessment_answer WHERE record_id = ? AND is_reverse = 1
 * </pre>
 * 直接展示"SDS 第 2 题选了 1 分，反向计分后是 4 分"，比讲 PPT 有说服力。
 * 只存 final_score 的话这个证明就没了，而且反向计分算错时无法回溯。
 */
@Data
@TableName("assessment_answer")
public class AssessmentAnswer {

    private Long id;

    private Long recordId;

    /** = scaleId * 1000 + questionNo，与 scale_question.id 对应 */
    private Integer questionId;

    private Integer questionNo;

    private String dimension;

    /** 作答时的反向标记快照：题库日后改动不应改变历史记录的含义 */
    @TableField("is_reverse")
    private Boolean isReverse;

    private Integer rawScore;

    private Integer finalScore;

    @TableField("is_crisis_item")
    private Boolean isCrisisItem;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
