package com.psy.xinyuzhihu.vo;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 辅导员眼里的一个学生（名单行 + 档案抽屉头）。
 *
 * <h3>这是"分级披露"的第一层，字段是刻意这么少的</h3>
 * <p>只有归属、联系方式、以及**最近一次测评的风险等级与时间**。
 * **没有**维度得分、没有关键条目、没有逐题作答 —— 见 StudentList.vue 底部那段说明。
 * 一个辅导员看到"这名学生抑郁维度 80 分"和看到"他第 9 题选了想自杀"，
 * 是完全不同量级的披露；后者只属于预警工单的处置流程（discloseTier ≥ 3）。
 * 所以这里少掉的字段不是漏做，是**刻意不给**。
 */
@Data
public class CounselorStudentVO {

    private Long id;

    /**
     * 手机号。列表接口给**掩码后**的（138****0011），档案详情给完整的 ——
     * 批量视图里没必要铺满完整号码，而辅导员要联系高危学生时需要真号码。
     */
    private String phone;

    private String realName;

    /** 自助注册的学生为 null（没有学号），前端按有无决定是否显示 */
    private String studentNo;

    private String college;

    private String major;

    private String grade;

    private String className;

    /** 是否做过至少一次测评。false 时下面三个字段都是空 */
    private boolean hasAssessment;

    /** **会话级**风险等级（不是某一行的等级），取值 NONE/LOW/MEDIUM/HIGH/CRISIS */
    private String latestRiskLevel;

    private LocalDateTime latestAssessmentTime;

    /**
     * 该生的预警工单总数（含已关闭）。
     *
     * <p>回答的是"这个学生有没有待处理的事"，与"这次测评多少分"是两个维度 ——
     * 一个学生可能最新一次是低风险，但上周有一条尚未关闭的高危工单。
     */
    private long alertCount;
}
