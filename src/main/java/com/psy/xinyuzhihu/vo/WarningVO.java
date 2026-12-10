package com.psy.xinyuzhihu.vo;

import com.psy.xinyuzhihu.common.AlertFlow;
import com.psy.xinyuzhihu.entity.SysUser;
import com.psy.xinyuzhihu.entity.WarningRecord;
import lombok.Data;

import java.time.Duration;
import java.time.LocalDateTime;

/**
 * 预警工单（列表行 / 工作台表头 / 分级详情的基础部分）。
 *
 * <p>字段与 mock 的 {@code warningVo(w)} **逐字段一致** —— 这不只是为了省事：
 * 前端 4 个辅导员页面（看板、工作台、仪表盘、大屏）已经照着 mock 的形状写好了，
 * 少一个字段不会报错，只会让某个格子在真实后端上静默变空。
 *
 * <h3>realName / studentNo 为什么要额外传一个 SysUser</h3>
 * <p>{@code warning_record} 上**没有**这两列（它只存 user_id）。有两条路可以补：
 * 一是让 MyBatis 连表查，二是服务层批量取一次 {@code sys_user} 再拼。
 * 选后者：一次 {@code IN (当前页的 id)} 就能把整页补齐，而连表会让
 * 「高危置顶排序 + 分页」那条 SQL 变得难改（排序键要跨表）。
 *
 * <p>{@code studentNo} 允许为 null：自助注册的学生没有学号
 * （见 {@link com.psy.xinyuzhihu.entity.SysUser#getUsername()} 的注释），
 * 页面上那一行会留空 —— 这是真实情况，不要用手机号顶上去冒充学号。
 */
@Data
public class WarningVO {

    private Long id;

    /** RA2026000001。库里唯一（uk_warning_no），不是每次现算的 */
    private String warningNo;

    private Long userId;

    /** 触发这条工单的那条测评记录 —— 具体是会话的**首行**（一级那一行），见 AssessmentService */
    private Long recordId;

    private String studentNo;

    private String realName;

    private String college;

    private String grade;

    private String className;

    /** NONE / LOW / MEDIUM / HIGH / CRISIS */
    private String riskLevel;

    /** pending / following / referred / closed */
    private String status;

    /** PHQ9_ITEM9 / CSSRS / SCORE_THRESHOLD / PHQ2_GAD2_POSITIVE，原样展示，前端不做枚举映射 */
    private String triggerType;

    private String triggerDetail;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;

    /** 仅已结案时非空 */
    private LocalDateTime closeTime;

    /** 生成时固化的 24 小时处置时限（见 AssessmentService.DEADLINE_HOURS） */
    private LocalDateTime deadline;

    /**
     * 超时小时数，未超时或已不处于待处理时为 null。
     *
     * <p>口径与 mock 一致：报的是**距工单生成已过去多少小时**（> 24 才算超时），
     * 而不是"超出时限多少小时"。页面上写的是「超时 30h」，读作"这张单子已经放了 30 小时"，
     * 更贴近值班人的实际语感；是否超时的判据仍取自 {@link #deadline} 列。
     */
    private Long overdueHours;

    /**
     * @param student 该工单对应的账号，取 realName / studentNo；账号已删时传 null
     * @param now     服务端当前时间。传进来而不是在方法里取，是为了让"未超时/超时"
     *                在同一批数据里用同一个时间点判断
     */
    public static WarningVO of(WarningRecord w, SysUser student, LocalDateTime now) {
        WarningVO vo = new WarningVO();
        vo.setId(w.getId());
        vo.setWarningNo(w.getWarningNo());
        vo.setUserId(w.getUserId());
        vo.setRecordId(w.getRecordId());
        vo.setCollege(w.getCollege());
        vo.setGrade(w.getGrade());
        vo.setClassName(w.getClassName());
        vo.setRiskLevel(w.getRiskLevel());
        vo.setStatus(w.getStatus());
        vo.setTriggerType(w.getTriggerType());
        vo.setTriggerDetail(w.getTriggerDetail());
        vo.setCreateTime(w.getCreateTime());
        vo.setUpdateTime(w.getUpdateTime());
        vo.setCloseTime(w.getCloseTime());
        vo.setDeadline(w.getDeadline());
        if (student != null) {
            vo.setRealName(student.getRealName());
            vo.setStudentNo(student.getStudentNo());
        }
        vo.setOverdueHours(overdueHours(w, now));
        return vo;
    }

    /**
     * 已过去的小时数（仅待处理且已过时限时给出）。
     *
     * <p>deadline 列为空（历史数据）时回落到「生成时间 + 时限」，与
     * {@code AssessmentService} 写入 deadline 的规则同源。两处若出现分歧，
     * 症状是同一张工单在看板"超时"、在工作台"未超时"。
     */
    private static Long overdueHours(WarningRecord w, LocalDateTime now) {
        if (w.getCreateTime() == null || !AlertFlow.PENDING.equals(w.getStatus())) {
            return null;
        }
        LocalDateTime limit = w.getDeadline() != null
                ? w.getDeadline()
                : w.getCreateTime().plusHours(AlertFlow.DEADLINE_HOURS);
        if (!now.isAfter(limit)) {
            return null;
        }
        return Duration.between(w.getCreateTime(), now).toHours();
    }
}
