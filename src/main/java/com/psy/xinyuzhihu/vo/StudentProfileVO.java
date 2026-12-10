package com.psy.xinyuzhihu.vo;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 学生端「个人中心」：基本信息 + 测评次数 + 最近测评时间。
 *
 * <p>与 mock 的 {@code GET /student/profile} 逐字段一致
 * （{@code {userInfo, assessmentCount, lastAssessmentTime}}）。
 *
 * <p>⚠️ 名字容易和 {@link CounselorStudentProfileVO} 混 —— 那个是**辅导员**看某个学生时
 * 的档案（{@code {student, records}}），字段完全不同。区分点在"谁的视角"：
 * 本类是学生看**自己**，那个是辅导员看**别人**。
 */
@Data
public class StudentProfileVO {

    private UserInfoVO userInfo;

    /**
     * 测评**会话**数，不是 assessment_record 的行数 ——
     * 一场二级会话有 2 行（PHQ-9 + GAD-7），按行数会得出"做了 2 次"。
     */
    private int assessmentCount;

    /** 最近一次测评时间；从未测评时为 null（前端据此显示「还没有测评记录」） */
    private LocalDateTime lastAssessmentTime;
}
