package com.psy.xinyuzhihu.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 测评记录 —— 粒度是「<b>一次会话 × 一张量表</b>一行」，不是一次会话一行。
 *
 * <p>这个粒度不是可选的，是被消费方钉死的：{@code /assessment/trend} 要按日期把
 * PHQ9/GAD7/SDS/SAS 画成四条折线，{@code /assessment/radar} 要一次取到 5 个轴，
 * 结果页的 {@code paperResults} 要列出本次做过的每张量表 —— 一次会话只存一行的话，
 * 这三处各自都只剩下一张量表的数据。
 *
 * <p>{@code session_no} 是业务主键，同一会话的 7 行共享它；
 * {@code id} 只是自增主键。结果页的 {@code recordId} 给的就是 {@code session_no}
 * （字符串），所以不存在 Long 精度问题。
 *
 * <p><b>level 是"这一行所属的筛查级别"</b>（1 级 PHQ-2/GAD-2、2 级 PHQ-9/GAD-7/SDS/SAS、
 * 3 级 C-SSRS），不是"会话到达的最高级"。会话的最终级别由 {@code max(level)} 现算。
 * 曾经这里写的是"最高级"，那会让一次 1→2→3 的会话里 PHQ-2 那行也标成 3 级，
 * 统计"一级普筛完成量"时全部落空。
 *
 * <p>college/grade/className 是从 sys_user 冗余下来的快照。用快照而非 join 的原因：
 * 学生转专业/换班会改动 sys_user，但历史测评记录必须保留**当时**的归属，
 * 否则去年的统计报表会因为学生今年换了学院而整体变化。
 */
@Data
@TableName("assessment_record")
public class AssessmentRecord {

    private Long id;

    private Long userId;

    /** 契约 id：1=PHQ2 … 7=CSSRS，与 scale_info.id 对应 */
    private Integer scaleId;

    /** 该量表的粗分（反向换算后），注意不是用户原始选择之和 */
    private Integer totalScore;

    /** 维度得分 JSON（雷达图） */
    private String dimensionScores;

    /** 该量表的风险等级：NONE / LOW / MEDIUM / HIGH / CRISIS */
    private String riskLevel;

    /** 库里有 DEFAULT (getdate())，但仍显式填充：造数时要能指定历史时间 */
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    /** 业务主键，形如 XZ20260922A1B2C3 */
    private String sessionNo;

    private String paperCode;

    /** 这一行所属的筛查级别 1~3（不是会话最高级，见类注释） */
    private Integer level;

    /** 标准分（SDS/SAS = 粗分 × 1.25 取整；PHQ/GAD 与粗分相同） */
    private Integer standardScore;

    private Boolean crisisFlag;

    /** 该量表的危机说明，非危机时为 null */
    private String crisisReason;

    /** 主要问题标签，会话收口时回写到该会话的全部行 */
    private String mainTag;

    private String college;

    private String grade;

    private String className;

    /**
     * ⚠️ 库里是 NOT NULL 且**没有默认值** —— 不填充则 insert 直接失败
     * （Cannot insert the value NULL into column 'update_time'）。
     */
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    @TableLogic
    private Boolean deleted;
}
