package com.psy.xinyuzhihu.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 心理老师注册入参（任务10）。
 *
 * <p>与 {@link CounselorRegisterDTO} 的**唯一区别是范围**：辅导员要填学院 + 年级
 * （他的权限边界就是"我管的学院年级"），心理老师**不填** ——
 * 他面对的是全校被推送过来的高危学生，不是一个年级的名单。
 * 强迫他选一个学院会造出"这个老师只管文学院"的错觉，
 * 而实际数据权限是全校，两者不一致比没有这个字段更糟。
 *
 * <p>因此这里的 {@code college} / {@code grade} 一律落 NULL，后端不放行任何人往这两个字段写。
 *
 * <p>⚠️ {@code inviteCode} **必填**，比对的是 {@code app.psych.register.invite-code}
 * （任务书要求固定为 ADMIN）。与辅导员那条路一样，这是**演示用的准入口令**，
 * 前端注册页会直接显示，挡的是误入注册页的人，不是攻击者。
 */
@Data
public class PsychRegisterDTO {

    @NotBlank(message = "请输入手机号")
    @Pattern(regexp = RegisterDTO.PHONE_REGEX, message = "手机号格式不正确")
    private String phone;

    @NotBlank(message = "请输入姓名")
    @Size(max = 50, message = "姓名长度不合法")
    private String realName;

    /** 可选：所属科室 / 咨询中心，仅用于展示，不参与任何数据权限判定 */
    @Size(max = 64, message = "所属科室名称过长")
    private String department;

    /** 必填。与配置里的固定口令比对，不符即拒绝 */
    @NotBlank(message = "请输入邀请码")
    @Size(max = 32, message = "邀请码长度不合法")
    private String inviteCode;

    @NotBlank(message = "请输入密码")
    @Size(min = 6, max = 32, message = "密码长度需在 6~32 位之间")
    private String password;
}