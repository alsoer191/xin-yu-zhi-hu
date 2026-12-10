package com.psy.xinyuzhihu.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 预警工单。
 *
 * <p>只有 MEDIUM 及以上才生成工单（NONE/LOW 不入库，否则辅导员的工作台会被
 * 大量无害记录淹掉，真正需要跟进的少数反而找不着）。
 * 注意 mock 的**实时提交**路径是"仅危机才建单"，而它的种子数据又给全部等级都建了单 ——
 * 两处自相矛盾。这里取 MEDIUM 以上：既不让看板空着，也不让它变成噪声列表。
 *
 * <p>disclose_tier 是**分级信息披露的层级**，在生成工单时就固化下来，
 * 而不是每次查看时按 riskLevel 现算。理由：披露层级是"这次事件被定为多重"的
 * 历史属性，事后如果风险等级被人工调整，已经看过的内容不该因此变得可再查看，
 * 也不该让原本可看的记录突然不可看。
 */
@Data
@TableName("warning_record")
public class WarningRecord {

    private Long id;

    private Long userId;

    private Long recordId;

    private String riskLevel;

    /** pending / following / referred / closed */
    private String status;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    private String warningNo;

    private String college;

    private String grade;

    private String className;

    /** 触发类型，如 CRISIS_ITEM / SCALE_THRESHOLD */
    private String triggerType;

    private String triggerDetail;

    /** 当前处理人（辅导员） */
    private Long handlerId;

    /** 1 仅总分 / 2 +维度与趋势 / 3 +关键条目与转介建议 */
    private Integer discloseTier;

    /** 处理时限，逾期在大屏上高亮 */
    private LocalDateTime deadline;

    private LocalDateTime closeTime;

    private String closeRemark;

    @TableLogic
    private Boolean deleted;
}
