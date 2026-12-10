package com.psy.xinyuzhihu.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * 班级选项参考表（注册页三级联动的数据源）。
 *
 * <p>── 为什么和 {@link SysStudentInfo} 分开 ──
 * <p>这两张表回答的是两个不同的问题：
 * <ul>
 *   <li>{@code sys_class_option} ——「学校**开了**哪些班」，是招生的结构，与有没有人报无关；
 *   <li>{@code sys_student_info} ——「**实际有**哪些学生」，是名册，同时是辅导员
 *       学生档案的数据源与工作台计数口径之一。
 * </ul>
 *
 * <p>早先两者是同一张表：注册页的选项直接从名册里 group by 出来。那在只有
 * 十几个学生时看起来没问题，代价却在两个方向同时出现：
 * 名册里没有的班级，新生就注册不进去；而为了让新生能注册，就得往名册里
 * 写占位学生，于是工作台的「管辖学生数」虚高、学生档案里出现一屏假名字。
 * 拆开之后，"把学校的院系结构完整录进来"这件事不再有任何副作用。
 *
 * <p>⚠️ <b>字段必须与表结构逐列一致。</b>MyBatis-Plus 按实体字段拼 SELECT
 * 列表，实体里多一个表里没有的字段（比如习惯性写上的 createTime），
 * 查询会直接抛「列名无效」。这张表是参考数据、由脚本一次性灌入，
 * 因此**刻意不带 create_time / update_time**，而不是"忘了加"。
 *
 * <p>⚠️ {@code deleted} 列是为了与全库一致：application.yml 里配了
 * {@code logic-delete-field: deleted}，实体带上这个字段后，
 * MyBatis-Plus 会自动在所有查询上追加 {@code deleted = 0}，不需要额外注解。
 */
@Data
@TableName("sys_class_option")
public class SysClassOption {

    private Long id;

    /** 学院，如「计算机学院」 */
    private String college;

    /** 专业，如「软件工程」 */
    private String major;

    /** 年级，如「2026」 */
    private String grade;

    /** 班级全名，如「软件工程2601班」 */
    private String className;

    /** 排序号，留给以后需要自定义顺序时使用；当前全部为 0 */
    private Integer sortNo;

    private Boolean deleted;
}
