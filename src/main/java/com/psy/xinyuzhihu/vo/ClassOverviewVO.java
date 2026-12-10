package com.psy.xinyuzhihu.vo;

import lombok.Data;

/**
 * 班级总览卡片：辅导员登录后的第一屏，回答"我管的这些班，各自什么情况"。
 *
 * <p>三个计数是这张卡的全部内容，界面上也要分开呈现，因为它们答的不是同一个问题：
 * <ul>
 *   <li>{@code rosterCount} —— 学籍库里这个班有多少人（分母，名单是学校下发的）</li>
 *   <li>{@code registeredCount} —— 其中多少人注册了账号（**覆盖率**）</li>
 *   <li>{@code assessedCount} —— 其中多少人做过测评（**观测覆盖率**）</li>
 * </ul>
 *
 * <p>⚠️ 三个数**同源于"学生当前的班级归属"**（assessedCount 走
 * AssessmentRecordMapper.countAssessedByClass 的 join，而不是测评行上的归属快照）。
 * 不同源的话会出现"已注册 3 人 · 已测评 4 人"这种一眼看去就像 bug 的数。
 *
 * <p>另：卡片上按学籍人数显示分母，而**进班之后的学生名单只列已注册账号** ——
 * 自助注册的学生没有学号，无法与学籍行一一对应。这不是不一致，是刻意的：
 * 覆盖率把"30 人的班只注册了 12 个"摆出来，只看已注册人数会把"没人用"
 * 伪装成"人人健康"。
 */
@Data
public class ClassOverviewVO {

    private String college;

    private String grade;

    private String className;

    /** 同班任一学生的专业（学籍库里没填时为 null） */
    private String major;

    /** 学籍人数 —— 分母 */
    private long rosterCount;

    /** 已注册账号数 */
    private long registeredCount;

    /** 已做过至少一次测评的人数 */
    private long assessedCount;
}
