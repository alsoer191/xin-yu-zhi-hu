package com.psy.xinyuzhihu.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 辅导员注册入参。
 *
 * <p>与 {@link RegisterDTO} 的区别：**不需要班级**。辅导员的管辖范围是
 * "学院 + 年级"，该年级下的所有班级都归他看 —— 让他注册时挑一个班，
 * 反而会传达"只管这一个班"的错误心智模型。
 *
 * <p>⚠️ {@code inviteCode} **必填**，比对的是配置里的固定口令
 * （{@code app.counselor.register.invite-code}，全平台统一为一个值），
 * 与数据库的 {@code invite_code} 表无关 —— 那张表服务的是"预置账号激活"那条路径。
 *
 * <p>它曾经是**选填**的范围锚（填了就得与学院/年级一致），改成必填之后
 * 范围锚定的作用消失了：学院/年级就是提交值，只校验其在学籍库里真实存在。
 *
 * <p>要清楚它的分量：这是个**演示用的固定口令**（前端注册页也直接显示），
 * 挡的是随手填表的人，不是攻击者。"填对学院 + 年级就能看到该院该年级全部学生的
 * 心理风险数据（含高危工单）"这个代价并没有因为加了必填码而消失。
 * 留档见 docs/决策变更说明.md。
 */
@Data
public class CounselorRegisterDTO {

    @NotBlank(message = "请输入手机号")
    @Pattern(regexp = RegisterDTO.PHONE_REGEX, message = "手机号格式不正确")
    private String phone;

    @NotBlank(message = "请输入姓名")
    @Size(max = 50, message = "姓名长度不合法")
    private String realName;

    @NotBlank(message = "请选择学院")
    @Size(max = 64, message = "学院名称过长")
    private String college;

    @NotBlank(message = "请选择年级")
    @Size(max = 16, message = "年级不合法")
    private String grade;

    /** 必填。与配置里的固定口令比对，不符即拒绝（文案刻意只有"邀请码错误"四个字） */
    @NotBlank(message = "请输入邀请码")
    @Size(max = 32, message = "邀请码长度不合法")
    private String inviteCode;

    @NotBlank(message = "请输入密码")
    @Size(min = 6, max = 32, message = "密码长度需在 6~32 位之间")
    private String password;
}
