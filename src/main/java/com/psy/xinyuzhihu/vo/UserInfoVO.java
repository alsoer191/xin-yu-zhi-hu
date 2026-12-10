package com.psy.xinyuzhihu.vo;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.psy.xinyuzhihu.security.LoginUser;
import lombok.Data;

/**
 * 登录用户信息 —— 登录/注册/激活响应里的 userInfo，以及 GET /auth/me 的响应体。
 *
 * <p>⚠️ 前端 stores/user.js 从**这个对象**里读 role/college/grade：
 * <pre>
 *   const role = computed(() => userInfo.value?.role || '')
 *   const scope = computed(() => ({ college: userInfo.value?.college, grade: ... }))
 * </pre>
 * 注意 role 是在 userInfo 里、而不是与 token 平级。响应里 token 与 role 平级
 * 只是冗余（mock 也这么返回），**真正被读的是 userInfo.role**；
 * 漏掉这个字段不会报错，症状是登录后 role 为空 → 守卫判定"无角色"→ 停在登录页。
 *
 * <p>phone / title 标了 NON_NULL：学生没有 title；phone 现在**必定有值**
 * （它就是登录标识），保留 NON_NULL 是为了兼容早期没有手机号的存量账号 ——
 * 那种行里这个键会整个不出现，而不是给一个 null。
 * 前端的 `??` 兜底能处理 null，但"键不存在"和"键为 null"在抓包对比时是不同的，
 * 保持一致省去联调时的无谓怀疑。
 */
@Data
public class UserInfoVO {

    private Long id;

    private String username;

    private String realName;

    /** student / counselor */
    private String role;

    private String college;

    private String major;

    /** 辅导员可为 null（表示管辖全学院各年级） */
    private String grade;

    private String className;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String phone;

    /**
     * 展示用头衔，仅辅导员有。
     *
     * <p>sys_user 表**没有** title 列，这里是按 college 推导的展示串
     * （如"临床医学院心理辅导员"），与 mock 的 DEMO_COUNSELORS.title 取值完全一致。
     * 刻意不为它加一列：它不参与任何判定，只是页面上的一行字，
     * 为展示文案加列会让"改一句文案要动表结构"。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String title;

    public static UserInfoVO from(LoginUser user) {
        UserInfoVO vo = new UserInfoVO();
        vo.setId(user.getId());
        vo.setUsername(user.getUsername());
        vo.setRealName(user.getRealName());
        vo.setRole(user.getRole());
        vo.setCollege(user.getCollege());
        vo.setMajor(user.getMajor());
        vo.setGrade(user.getGrade());
        vo.setClassName(user.getClassName());
        vo.setPhone(user.getPhone());
        if (user.isCounselor() && user.getCollege() != null) {
            vo.setTitle(user.getCollege() + "心理辅导员");
        }
        return vo;
    }
}
