package com.psy.xinyuzhihu.datascope;

import com.psy.xinyuzhihu.security.LoginUser;

/**
 * 辅导员的数据范围：学院 + 年级。
 *
 * <p>{@code grade == null} 表示"该学院全部年级" —— 这是库里的既定语义
 * （预置辅导员的 grade 列就是 NULL），**不是**"没有权限"。
 * 把 null 当成无权限，会让一个本该看全院的账号看到空列表，而且不报错 ——
 * 使用者只会以为"系统里没数据"。
 *
 * <p>反过来，{@code college} 为空说明凭证本身有问题（辅导员注册时学院必填）。
 * 那种情况下应当返回**空集**而不是全表，见 {@link ScopeHelper} 的 fail-closed 处理。
 */
public record Scope(String college, String grade) {

    /**
     * 这个角色是不是"全校视角"（目前只有心理老师 {@code psych}）。
     *
     * <p>判据刻意用角色而不是"学院是否为空"：辅导员那边学院为空意味着凭证损坏，
     * 必须 fail-closed；而心理老师注册时不填学院，那是**正常状态**。
     * 用同一个现象做两种判断，迟早会把一次凭证损坏当成全校视角放行。
     *
     * <p>⚠️ 这里是**唯一**的判据。早先 StatsService 自己写了一份 private isWholeSchool，
     * 而 AlertService.statistics() 忘了判断就直接 {@code Scope.of(user)} ——
     * 心理老师（college='学生心理健康教育中心'）拿到的是"只统计这个中心"的范围，
     * 于是看板顶部永远是 0。同一个概念有两处实现，漏一处就是这种静默归零。
     */
    public static boolean isWholeSchool(LoginUser user) {
        return user != null && "psych".equalsIgnoreCase(user.getRole());
    }

    /**
     * 从**登录凭证**取范围。
     *
     * <p>刻意只认凭证：任何请求参数都不参与范围的构造，
     * 请求参数只能在其中做"收窄"。这是这个类存在的全部理由 ——
     * 范围一旦能从请求里来，改一下 F12 里的 URL 就能看别的学院的数据。
     *
     * <p>⚠️ 心理老师不要用这个方法直接套 ScopeHelper —— 它的 college 是
     * "学生心理健康教育中心"这类非教学单位，套上去会过滤成 0 条。
     * 需要全校视角的查询先判 {@link #isWholeSchool} 再决定要不要调用。
     */
    public static Scope of(LoginUser user) {
        return new Scope(user.getCollege(), user.getGrade());
    }

    /**
     * 明细接口的范围复核：某一行是否落在这个范围内。
     *
     * <p>只比 college 与 grade。className 不参与：辅导员的管辖范围定义就是
     * "学院 + 年级"，班级只是浏览时的下钻维度，不是一个权限维度。
     * 把班级也当成权限维度会让"班里转来一个学生"变成需要重新授权的事。
     */
    public boolean covers(String college, String grade) {
        if (this.college == null || !this.college.equals(college)) {
            return false;
        }
        return this.grade == null || this.grade.equals(grade);
    }
}
