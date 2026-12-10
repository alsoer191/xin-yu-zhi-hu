package com.psy.xinyuzhihu.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 修改密码（任务12 的"密码重置"）。
 *
 * <p>两个字段缺一不可：基础配置页改密码和"忘记密码"是两件事 ——
 * <b>这里必须先验旧密码</b>。理由很直接：学生把笔记本借给同学、或者在网吧登录后忘退，
 * 如果改密码不要旧密码，拿到一次会话就等于永久接管账号。
 *
 * <p>真正"忘记密码"的路径是管理员重置 / 手机验证码，那是另一条链路，这里不做。
 *
 * <p><b>为什么校验全放在 Service 而不放注解：</b>预置账号（1851 个学籍导入的账号）的
 * 初始密码是纯数字 {@code 123456}。如果这里用 {@code @Pattern} 强制"字母+数字"，
 * 用户在配置页把密码"改回原值"或改成另一个纯数字串时会被参数绑定阶段直接拒掉 ——
 * 报错既不通顺，也断了事务。所以长度/强度规则统一在 {@code AuthService#changePassword}
 * 里显式判，注解只留 {@code @NotBlank} 保证不为空。
 */
@Data
public class ChangePasswordDTO {

    @NotBlank(message = "请输入原密码")
    private String oldPassword;

    @NotBlank(message = "请输入新密码")
    private String newPassword;
}