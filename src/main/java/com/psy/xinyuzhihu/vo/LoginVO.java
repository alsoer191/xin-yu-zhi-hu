package com.psy.xinyuzhihu.vo;

import lombok.Data;

/**
 * 登录/注册/激活的响应体（信封里的 data）。
 *
 * <p>形状：`{ token, role, userInfo }`。
 *
 * <p>role 在这里与 token 平级出现，是 mock 契约的一部分（api/auth.js 的 JSDoc 写明
 * `login/register/activate → { token, role, userInfo }`）。但要注意
 * **前端实际读的是 userInfo.role**，不是这个平级的 role——
 * stores/user.js 的 setSession 只解构 token 与 userInfo 两个字段。
 * 保留平级的 role 是为了接口自解释（对着响应就能看出登录的是哪种角色），
 * 改它不会影响前端，改 userInfo.role 会让守卫把用户卡在登录页。
 */
@Data
public class LoginVO {

    private String token;

    private String role;

    private UserInfoVO userInfo;

    public static LoginVO of(String token, UserInfoVO userInfo) {
        LoginVO vo = new LoginVO();
        vo.setToken(token);
        vo.setRole(userInfo.getRole());
        vo.setUserInfo(userInfo);
        return vo;
    }
}
