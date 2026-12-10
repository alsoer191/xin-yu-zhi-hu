package com.psy.xinyuzhihu.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 情绪打卡（任务8）。
 *
 * <p>对应 {@code mood_checkin} 表，见 {@code sql/mysql/112_mood_checkin.sql} 的表头注释。
 *
 * <p><b>一天一条</b>：唯一键是 {@code (user_id, checkin_date)}，重复提交走更新。
 * 允许一天多条的话，状态好的日子人更容易多点几次，周平均会被系统性抬高。
 *
 * <p><b>这里不做任何风险判定</b>：情绪打卡是自我觉察工具，不是筛查工具。
 * 一旦"连打几天低落就自动建工单"，学生会立刻停止打卡，数据也就全废了。
 * 辅导员端看到的是趋势，要不要跟进由人判断。
 */
@Data
@TableName("mood_checkin")
public class MoodCheckin {

    public static final int MIN_LEVEL = 1;
    public static final int MAX_LEVEL = 5;

    /** 五级情绪的固定文案。顺序即分数顺序，前后端与 FAQ 共用同一套说法 */
    public static final String[] LEVEL_LABELS = {
            "状态良好", "情绪平稳", "情绪烦躁", "情绪低落", "情绪严重不适",
    };

    /**
     * 每级的代表色（前端画折线/徽章用）。
     *
     * <p>刻意用"暖—中性—冷"的渐变而不是红黄绿：
     * 红黄绿会把"情绪低落"直接标成"错误"，学生看到红色会倾向于改选一个好听的答案，
     * 数据就失去意义了。这里冷色只是"需要被照顾"的视觉提示。
     */
    public static final String[] LEVEL_COLORS = {
            "#67c23a", "#a0cfff", "#e6a23c", "#8b9bd1", "#f56c6c",
    };

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    /** 打卡日期（只有日期）。同一天重复提交走更新 */
    private LocalDate checkinDate;

    /** 1 状态良好 … 5 严重不适。语义以它为准 */
    private Integer moodLevel;

    /** 有序分数，与 level 同值。画图时不用关心 level 的语义 */
    private Integer moodScore;

    /** 影响情绪的关键词，逗号分隔，可空 */
    private String tags;

    /** 一句话备注，可空 */
    private String note;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;

    /** level → 文案。越界返回空串而不是抛异常：历史脏数据不该让页面 500 */
    public static String labelOf(Integer level) {
        if (level == null || level < MIN_LEVEL || level > MAX_LEVEL) {
            return "";
        }
        return LEVEL_LABELS[level - 1];
    }

    /** level → 颜色。越界返回中性灰 */
    public static String colorOf(Integer level) {
        if (level == null || level < MIN_LEVEL || level > MAX_LEVEL) {
            return "#c0c4cc";
        }
        return LEVEL_COLORS[level - 1];
    }
}