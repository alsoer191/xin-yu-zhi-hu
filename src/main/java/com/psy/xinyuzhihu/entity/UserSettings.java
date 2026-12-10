package com.psy.xinyuzhihu.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 用户基础配置（任务12）。
 *
 * <p>六项差异很大，但都属于"这个人这台设备怎么用"，所以一张表一行：
 * <ul>
 *   <li>{@code petEnabled} / {@code petScale} —— 桌宠开关与缩放；</li>
 *   <li>{@code aiVoice} / {@code aiVoiceRate} —— 朗读音色与语速；</li>
 *   <li>{@code contextLongTerm} —— 上下文记忆策略（默认长期）；</li>
 *   <li>{@code speechEnabled} —— 语音识别入口开关（默认开）。</li>
 * </ul>
 * 第六项"密码重置"不是偏好而是一个**操作**，走 {@code POST /auth/password}
 * （要验旧密码），不落这张表 —— 见 AuthService。
 *
 * <h3>为什么缺省值写在数据库 DDL 里而不是 Java 里</h3>
 * 新用户第一次登录时并不预先写行：Service 读不到就 new 一个用字段默认值，
 * 前端拿到的永远是"完整的一份配置"。DDL 里的 DEFAULT 是给直接插数据的
 * SQL 脚本用的（比如批量造学生账号），两处对齐即可，不必写两层兜底。
 */
@Data
@TableName("user_settings")
public class UserSettings {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    /** 桌宠开关 */
    private Boolean petEnabled;

    /** 桌宠缩放：0.6 ~ 1.6 */
    private BigDecimal petScale;

    /** 朗读音色（浏览器 speechSynthesis 的 voice.name；空串=默认音色） */
    private String aiVoice;

    /** 朗读语速 0.6 ~ 1.6 */
    private BigDecimal aiVoiceRate;

    /** 上下文记忆：true=长期（默认），false=短期 */
    private Boolean contextLongTerm;

    /** 语音识别入口开关 */
    private Boolean speechEnabled;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    /** 新用户的默认配置（不落库，直接给前端） */
    public static UserSettings defaults(Long userId) {
        UserSettings s = new UserSettings();
        s.setUserId(userId);
        s.setPetEnabled(true);
        s.setPetScale(new BigDecimal("1.00"));
        s.setAiVoice("");
        s.setAiVoiceRate(new BigDecimal("1.00"));
        s.setContextLongTerm(true);
        s.setSpeechEnabled(true);
        return s;
    }

    /** 把库里可能存在的 null 补成默认值（老数据 / 手工插的行） */
    public UserSettings normalize() {
        if (petEnabled == null) {
            petEnabled = true;
        }
        if (petScale == null) {
            petScale = new BigDecimal("1.00");
        }
        if (aiVoice == null) {
            aiVoice = "";
        }
        if (aiVoiceRate == null) {
            aiVoiceRate = new BigDecimal("1.00");
        }
        if (contextLongTerm == null) {
            contextLongTerm = true;
        }
        if (speechEnabled == null) {
            speechEnabled = true;
        }
        return this;
    }
}