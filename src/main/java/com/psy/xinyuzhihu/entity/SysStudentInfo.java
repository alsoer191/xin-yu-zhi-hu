package com.psy.xinyuzhihu.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 学籍库。
 *
 * <p>**不是登录源**，只做三件事：注册时校验"学院/年级/班级确实存在"、
 * 给注册页提供三级联动选项、批量造数。学生注册成功后会在 sys_user 里
 * 建一条对应记录，之后登录只查 sys_user。
 * 分开的理由：学籍库是学校下发的只读名单，账号表是可写的业务数据，
 * 两者的生命周期和权限完全不同。
 *
 * <p>⚠️ 注册**不再**按 (学号, 姓名) 比对 —— 自助注册的学生还没有学号，
 * 拿它当准入门槛会把人挡在外面。归属校验改成
 * (college, grade, className) 三元组，见 AuthService.requireClassExists。
 *
 * <p>⚠️ gender 列在库里是 nvarchar(20) 而不是 int（既有表结构如此），
 * 所以这里是 String。塞数字会自动转成 '1'/'2'，但取出来比较时要按字符串比 ——
 * 前端曾经写的 {@code gender === 1} 因为这一点恒为 false，所有学生都显示"女"。
 */
@Data
@TableName("sys_student_info")
public class SysStudentInfo {

    private Long id;

    private String studentNo;

    private String realName;

    private String college;

    private String major;

    private String grade;

    private String className;

    /** nvarchar(20)，'1' 男 / '2' 女 */
    private String gender;

    private Integer status;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;

    private Boolean deleted;
}
