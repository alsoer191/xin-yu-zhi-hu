package com.psy.xinyuzhihu.vo;

import lombok.Data;

import java.util.List;

/**
 * 辅导员看某个学生的档案：{@code {student, records}}。
 *
 * <p>这两个键的形状与 mock 的 {@code GET /counselor/students/{userId}/records}
 * 完全一致（前端 {@code openProfile} 里直接读 {@code data.student} / {@code data.records}）。
 *
 * <p>⚠️ 名字别和 {@link StudentProfileVO} 混：那个是**学生看自己**的个人中心
 * （{@code {userInfo, assessmentCount, lastAssessmentTime}}）。
 *
 * <p>{@code student.latestRiskLevel} 是**会话级**结论。抽屉头部的徽标要用它，
 * 而不是 {@code records[0].riskLevel}：后者是"最近一行量表"的等级，
 * 会出现「抽屉说低风险、学生自己首页说未见异常」这种两处不一致的情况 ——
 * 一级行按阈值是 LOW，但它表达的是"需要进一步查"这个分流动作，不是结论。
 */
@Data
public class CounselorStudentProfileVO {

    private CounselorStudentVO student;

    /** 该生全部测评记录，按 id 倒序（最近的在前） */
    private List<CounselorRecordVO> records;

    public static CounselorStudentProfileVO of(CounselorStudentVO student,
                                               List<CounselorRecordVO> records) {
        CounselorStudentProfileVO vo = new CounselorStudentProfileVO();
        vo.setStudent(student);
        vo.setRecords(records);
        return vo;
    }
}
