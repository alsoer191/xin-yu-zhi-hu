package com.psy.xinyuzhihu.vo;

import com.psy.xinyuzhihu.scoring.RadarItem;
import lombok.Data;

import java.util.List;

/**
 * 学生首页聚合响应 —— 一次请求渲染整页。
 *
 * <p>为什么不拆成 4 个接口：首页是演示的第一眼，拆开后首屏会出现肉眼可见的
 * 逐块跳变（趋势先到、方案后到）。这里的每一次查询都在毫秒级，
 * 合并成一次往返换来的是"整页同时亮起"。
 *
 * <p>{@code userInfo} 前端首页**当前并没有读**（它从 stores/user.js 取），
 * 但仍然返回：api/student.js 的契约注释里列了它，且 /student/profile 用的是同一个对象。
 * 保持两处形状一致，联调时不必记"哪个接口有、哪个接口没有"。
 *
 * <p>未做过测评时 {@code hasAssessment=false}，其余字段取空值而**不是**抛错：
 * 前端 `v-else-if="!hasAssessment"` 走 el-empty 空状态分支，
 * 这里若报错，大一新生第一次登录看到的就是一个红字报错页。
 */
@Data
public class StudentDashboardVO {

    private boolean hasAssessment;

    private UserInfoVO userInfo;

    /** 未测评时为 null */
    private LatestAssessmentVO latest;

    /** 与 /assessment/trend 同源，共用 AssessmentService.trend() */
    private List<TrendPointVO> trend;

    /** 与 /assessment/radar 同源 */
    private List<RadarItem> radar;

    /** 按 latest.mainTag + 学院 + 年级匹配的图文方案 */
    private List<PlanVO> plans;

    public static StudentDashboardVO empty(UserInfoVO userInfo) {
        StudentDashboardVO vo = new StudentDashboardVO();
        vo.setHasAssessment(false);
        vo.setUserInfo(userInfo);
        vo.setLatest(null);
        vo.setTrend(List.of());
        vo.setRadar(List.of());
        vo.setPlans(List.of());
        return vo;
    }
}
