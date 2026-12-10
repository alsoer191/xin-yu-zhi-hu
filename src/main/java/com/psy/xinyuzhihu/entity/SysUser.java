package com.psy.xinyuzhihu.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 登录账号（学生 + 辅导员同表，用 role 区分）。
 *
 * <p>college/grade/className 是**辅导员的管辖范围**，也是学生的学籍冗余。
 * 这不是冗余设计的失误，而是刻意的：数据权限的 where 条件直接从这一行取，
 * 避免每次查询都去 join sys_student_info（10 万行时 join 的代价很实在）。
 *
 * <p>grade 对辅导员可以为 null —— 表示"管辖该学院全部年级"。
 * ScopeHelper 只在非空时才追加年级条件，null 不能当成"没有权限"。
 */
@Data
@TableName("sys_user")
public class SysUser {

    private Long id;

    /**
     * 登录凭证列，唯一（UQ_sys_user_login），也是 JWT 的 subject。
     *
     * <p>新建账号一律 = 手机号；**存量**学生的仍是学号
     * （登录时按 phone 回退，见 AuthService.login）。
     * 两代账号并存，所以不要拿这一列当"学号"用 —— 学号在 {@link #studentNo} 里，
     * 而自助注册的学生那一列是 null。
     */
    private String username;

    private String realName;

    /** student / counselor */
    private String role;

    private String college;

    private String grade;

    private String className;

    private LocalDateTime createTime;

    /** BCrypt 哈希。预置账号此列为 null，凭邀请码激活时才写入 */
    private String password;

    private String studentNo;

    private String major;

    private String phone;

    /** 1 正常 / 0 停用（停用后登录与 token 校验都拒绝） */
    private Integer status;

    private LocalDateTime updateTime;

    private Boolean deleted;
}
