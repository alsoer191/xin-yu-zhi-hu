package com.psy.xinyuzhihu.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDate;

/**
 * 提交情绪打卡（任务8）。
 *
 * <p>可选的 {@code date}：默认今天。允许补录**过去 7 天**（见 Service 的校验），
 * 但不允许记未来 —— 未来的情绪记录没有意义，却会污染折线。
 *
 * <p>这条记录**不参与**任何预警判定（理由见 {@code mood_checkin} 表的表头注释）。
 */
@Data
public class MoodCheckinDTO {

    @NotNull(message = "请选择今天的情绪状态")
    @Min(value = 1, message = "情绪等级需在 1~5 之间")
    @Max(value = 5, message = "情绪等级需在 1~5 之间")
    private Integer moodLevel;

    /** 关键词，逗号分隔，可空 */
    @Size(max = 200, message = "关键词太长了")
    private String tags;

    /** 一句话备注，可空 */
    @Size(max = 480, message = "备注最多 480 字")
    private String note;

    /** 打卡日期，可空 = 今天。补录只允许往回 7 天 */
    private LocalDate date;
}