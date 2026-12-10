package com.psy.xinyuzhihu.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 登录入参。
 *
 * <p>对应前端 LoginView：`userStore.login({ ...form, role: role.value })`，
 * 即 `{ username, password, role }`。
 *
 * <p>⚠️ {@code username} 这个字段名是**通用账号位**，不代表学号：现在填的是手机号
 * （新建账号的 username 就是手机号），存量账号填学号也能登进去。
 * 保留字段名是为了不动 mock、e2e 与既有契约。
 *
 * <p>role 不参与身份判定，只影响**错误文案**（"该学号尚未注册" vs
 * "辅导员账号不存在或未激活"）与登录后返回的角色。真正的角色取自数据库 ——
 * 前端在登录页选的 Tab 不是权限依据，学生 Tab 填辅导员账号也登不进去，
 * 因为查询条件里带了 role。
 */
@Data
public class LoginDTO {

    /** 手机号（存量账号也可填学号） */
    @NotBlank(message = "请输入手机号")
    private String username;

    @NotBlank(message = "请输入密码")
    private String password;

    /** student / counselor，缺省按 student 处理 */
    private String role;
}
