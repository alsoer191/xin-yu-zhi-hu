package com.psy.xinyuzhihu.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;

/**
 * 修改基础配置的入参（任务12）。
 *
 * <p>⚠️ 每个字段都是**可空**的，null 表示"这次不改这一项"。
 * 用 null 而不是"全量覆盖"的理由：桌宠的设置面板是一块一块点出来的
 * （先关桌宠、再调大小），如果每次都要求前端把六项凑齐提交，
 * 漏传一项就会把那一项重置成默认 —— 用户会莫名其妙发现语音被打开、
 * 记忆变回了长期。所以走"部分更新"语义。
 *
 * <p>范围校验放在 DTO 上（@DecimalMin/@DecimalMax），Service 里不再重复判断：
 * 缩放在 0.6~1.6 之外会把桌宠缩成看不见或撑满屏，语速在 0.6~1.6 之外
 * 浏览器会直接忽略（听起来像没生效），两头都不该悄悄接受。
 */
@Data
public class UserSettingsDTO {

    /** 桌宠开关 */
    private Boolean petEnabled;

    /** 桌宠缩放比例 0.6 ~ 1.6 */
    @DecimalMin(value = "0.6", message = "桌宠缩放不能小于 0.6")
    @DecimalMax(value = "1.6", message = "桌宠缩放不能大于 1.6")
    private BigDecimal petScale;

    /** 朗读音色名（浏览器 voice.name）；空串=默认音色 */
    @Size(max = 128, message = "音色名过长")
    private String aiVoice;

    /** 朗读语速 0.6 ~ 1.6 */
    @DecimalMin(value = "0.6", message = "语速不能小于 0.6")
    @DecimalMax(value = "1.6", message = "语速不能大于 1.6")
    private BigDecimal aiVoiceRate;

    /** 上下文记忆：true=长期（默认），false=短期 */
    private Boolean contextLongTerm;

    /** 语音识别入口开关 */
    private Boolean speechEnabled;
}