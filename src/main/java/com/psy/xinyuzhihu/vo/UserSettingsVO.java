package com.psy.xinyuzhihu.vo;

import lombok.Data;

import java.math.BigDecimal;

/**
 * 基础配置（任务12），也是"每次登录先拉一次"的那份数据。
 *
 * <p>字段与 {@code user_settings} 表一一对应；{@code hasPassword} 与
 * {@code canChangePassword} 不是表字段，是由账号状态推出来的：
 * 预置但未激活的账号（password 为 null）不能走"改密码"，只能走激活流程。
 */
@Data
public class UserSettingsVO {

    /** 桌宠开关 */
    private boolean petEnabled;

    /** 桌宠缩放 */
    private BigDecimal petScale;

    /** 朗读音色（空串=浏览器默认） */
    private String aiVoice;

    /** 朗读语速 */
    private BigDecimal aiVoiceRate;

    /** 上下文记忆：true=长期 */
    private boolean contextLongTerm;

    /** 语音识别入口开关 */
    private boolean speechEnabled;

    /**
     * 系统允许的长期记忆上限（轮）。
     *
     * <p>下发给前端是为了在设置页写清楚"长期＝最多记得 N 轮"，
     * 而不是让用户以为"长期"就是无限 —— 模型上下文有上限，
     * 说清楚比含糊更有信任感。
     */
    private int longTermTurns;

    /** 短期记忆轮数 */
    private int shortTermTurns;

    /** 账号是否已设置密码（未激活账号为 false） */
    private boolean hasPassword;
}