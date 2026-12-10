package com.psy.xinyuzhihu.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 辅导员激活入参。
 *
 * <p>预置辅导员账号在库里 password 为 NULL、status = 0，必须凭邀请码自设密码才能登录。
 * 这样 SQL 种子脚本里不出现任何明文密码，也不存在"所有辅导员初始密码都是 123456"
 * 这种演示时说不出口的设定。
 */
@Data
public class CounselorActivateDTO {

    @NotBlank(message = "请输入激活码")
    private String code;

    @NotBlank(message = "请输入辅导员账号")
    private String username;

    @NotBlank(message = "请设置登录密码")
    @Size(min = 6, max = 32, message = "密码长度需在 6~32 位之间")
    private String password;
}
