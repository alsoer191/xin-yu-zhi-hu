package com.psy.xinyuzhihu.security;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.Collection;
import java.util.List;

/**
 * 登录态用户。
 *
 * <p>每次请求由 JwtAuthenticationFilter 从**数据库**重新加载，而不是从 JWT 的 claim 里还原。
 * 两个理由：
 * <ol>
 *   <li>数据权限的范围（college/grade）必须取自数据库真值。若信 token 里的 claim，
 *       那么"辅导员被调岗"或"学生转学院"要等到 token 过期才生效。</li>
 *   <li>停用/删除账号需要立即失效。token 在有效期内看起来合法，但库里 status 已置 0。</li>
 * </ol>
 * 代价是每个请求多一次主键/唯一索引查询 —— 这个代价换来的确定性值得。
 *
 * <p>{@link #getAuthorities()} 返回 {@code ROLE_<大写角色>}：
 * Spring Security 的 {@code hasRole("COUNSELOR")} 会**自动**补上 ROLE_ 前缀再比对。
 * 如果这里返回 "COUNSELOR"（没有前缀），hasRole 永远为 false，
 * 症状是辅导员登录成功但每个接口都 403 —— 而角色字符串在日志里看着完全正确。
 */
public class LoginUser implements UserDetails {

    private final Long id;
    private final String username;
    private final String password;
    private final String realName;
    /** student / counselor */
    private final String role;
    private final String college;
    private final String grade;
    private final String className;
    private final String major;
    private final String phone;
    private final Integer status;

    public LoginUser(Long id, String username, String password, String realName, String role,
                     String college, String grade, String className, String major,
                     String phone, Integer status) {
        this.id = id;
        this.username = username;
        this.password = password;
        this.realName = realName;
        this.role = role;
        this.college = college;
        this.grade = grade;
        this.className = className;
        this.major = major;
        this.phone = phone;
        this.status = status;
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return List.of(new SimpleGrantedAuthority("ROLE_" + role.toUpperCase()));
    }

    @Override
    public String getPassword() {
        return password;
    }

    @Override
    public String getUsername() {
        return username;
    }

    @Override
    public boolean isAccountNonExpired() {
        return true;
    }

    @Override
    public boolean isAccountNonLocked() {
        return true;
    }

    @Override
    public boolean isCredentialsNonExpired() {
        return true;
    }

    /** status = 0 表示未激活（预置辅导员）或已停用 */
    @Override
    public boolean isEnabled() {
        return status == null || status == 1;
    }

    public boolean isCounselor() {
        return "counselor".equals(role);
    }

    public boolean isStudent() {
        return "student".equals(role);
    }

    public Long getId() {
        return id;
    }

    public String getRealName() {
        return realName;
    }

    public String getRole() {
        return role;
    }

    public String getCollege() {
        return college;
    }

    public String getGrade() {
        return grade;
    }

    public String getClassName() {
        return className;
    }

    public String getMajor() {
        return major;
    }

    public String getPhone() {
        return phone;
    }

    public Integer getStatus() {
        return status;
    }
}
