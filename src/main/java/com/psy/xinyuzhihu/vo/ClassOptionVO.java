package com.psy.xinyuzhihu.vo;

import lombok.Data;

/**
 * 注册页三级联动的一个选项：学籍库里真实存在的一个班级。
 *
 * <p>返回**扁平列表**（学院 × 年级 × 班级 的全部组合），由前端级联过滤，
 * 而不是服务端拼一棵嵌套的树：树形只服务一种展示方式，而同一批字段
 * 在 /counselor/classes 里还要按班级各占一行，扁平结构两边能共用同一套字段名。
 *
 * <p>关键点：前端下拉里的班级与后端注册校验的班级是**同一份数据**
 * （都来自 sys_student_info），因此不会出现"下拉里选得到、提交却说不存在"的矛盾。
 *
 * <p>与 /counselor/classes 的区别：这里**不做数据权限过滤**（注册页尚未登录），
 * 且不含任何人数或风险信息 —— 只暴露"有哪些班级"这一层。
 */
@Data
public class ClassOptionVO {

    private String college;

    private String grade;

    private String className;

    /** 同班任一学生的专业；学籍库里该班没有填专业时为 null */
    private String major;

    public static ClassOptionVO of(String college, String grade, String className, String major) {
        ClassOptionVO vo = new ClassOptionVO();
        vo.setCollege(college);
        vo.setGrade(grade);
        vo.setClassName(className);
        vo.setMajor(major);
        return vo;
    }
}
