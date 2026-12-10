package com.psy.xinyuzhihu.vo;

import com.psy.xinyuzhihu.entity.AssessmentRecord;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 辅导员档案抽屉里的一行测评记录 —— 粒度是「<b>一次会话 × 一张量表</b>」，
 * 与 assessment_record 的行粒度一致。
 *
 * <p>字段对齐前端档案抽屉实际读取的列：量表、级别、得分、结果、危机条目、时间。
 * **不含** dimensionScores（维度得分 JSON）与 keyItemHints 之类的东西 ——
 * 同样的分级披露理由，见 {@link CounselorStudentVO} 的类注释。
 *
 * <p>{@code standardScore} 只有 SDS/SAS 才有意义（粗分 × 1.25），
 * PHQ/GAD 上它与粗分相同。前端据此决定显示"标准分"还是粗分，
 * 后端不做这个判断 —— 展示规则属于前端。
 */
@Data
public class CounselorRecordVO {

    private String scaleCode;

    /** 该行所属的筛查级别 1~3 */
    private Integer level;

    private Integer totalScore;

    private Integer standardScore;

    /** 该**量表**的风险等级；会话级的结论在 CounselorStudentVO.latestRiskLevel */
    private String riskLevel;

    private Boolean crisisFlag;

    private LocalDateTime createTime;

    public static CounselorRecordVO of(AssessmentRecord row) {
        CounselorRecordVO vo = new CounselorRecordVO();
        vo.setScaleCode(row.getPaperCode());
        vo.setLevel(row.getLevel());
        vo.setTotalScore(row.getTotalScore());
        vo.setStandardScore(row.getStandardScore());
        vo.setRiskLevel(row.getRiskLevel());
        vo.setCrisisFlag(row.getCrisisFlag());
        vo.setCreateTime(row.getCreateTime());
        return vo;
    }
}
