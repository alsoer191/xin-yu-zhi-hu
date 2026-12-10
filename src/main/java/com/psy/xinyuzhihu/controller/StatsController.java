package com.psy.xinyuzhihu.controller;

import com.psy.xinyuzhihu.common.R;
import com.psy.xinyuzhihu.service.StatsService;
import com.psy.xinyuzhihu.vo.GradeTrendVO;
import com.psy.xinyuzhihu.vo.NameValueVO;
import com.psy.xinyuzhihu.vo.StatsOverviewVO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 辅导员端：数据大屏。
 *
 * <p>权限在 SecurityConfig 里限定为 {@code /stats/**} + {@code hasRole("COUNSELOR")}。
 *
 * <h3>下钻参数只能收窄</h3>
 * <p>四个图形接口都接受 {@code college} / {@code grade}，但它们是**下钻**参数：
 * 与凭证里的范围是 AND 关系，所以传一个别院的学院名只会得到空集。
 * 年级参数还额外受 {@code ScopeHelper.narrowingGrade} 约束 ——
 * 范围锁死年级时它被忽略，见 {@link StatsService} 的类注释。
 */
@RestController
@RequestMapping("/stats")
public class StatsController {

    private final StatsService statsService;

    public StatsController(StatsService statsService) {
        this.statsService = statsService;
    }

    /** 顶部指标卡：在册学生数 / 工单总数 / 危机 / 高危 / 已结案 */
    @GetMapping("/overview")
    public R<StatsOverviewVO> overview() {
        return R.ok(statsService.overview());
    }

    /** 学院分布（饼图）；传 college 则下钻为该学院的年级分布 */
    @GetMapping("/college-distribution")
    public R<List<NameValueVO>> collegeDistribution(
            @RequestParam(value = "college", required = false) String college) {
        return R.ok(statsService.collegeDistribution(college));
    }

    /** 近 12 个月各年级预警趋势（折线）。月份固定 12 个，缺失月份填 0 */
    @GetMapping("/grade-trend")
    public R<GradeTrendVO> gradeTrend(
            @RequestParam(value = "college", required = false) String college) {
        return R.ok(statsService.gradeTrend(college));
    }

    /** 风险等级分布（环形）。0 值的等级不返回 */
    @GetMapping("/risk-pie")
    public R<List<NameValueVO>> riskPie(
            @RequestParam(value = "college", required = false) String college,
            @RequestParam(value = "grade", required = false) String grade) {
        return R.ok(statsService.riskPie(college, grade));
    }

    /** 问题标签排行（柱状）。没有真实标签时返回空数组，不返回演示值 */
    @GetMapping("/tag-ranking")
    public R<List<NameValueVO>> tagRanking(
            @RequestParam(value = "college", required = false) String college,
            @RequestParam(value = "grade", required = false) String grade) {
        return R.ok(statsService.tagRanking(college, grade));
    }

    /**
     * 13 维度排行（柱状，前 5）。
     *
     * <p>取代原来的「问题标签排行」：{@code main_tag} 每人只有一个，
     * 看不出群体在哪几个维度上普遍偏高；维度是同时存在的，才排得出优先级。
     * 旧的 {@code /stats/tag-ranking} 保留不动（mock、老页面还在用）。
     */
    @GetMapping("/dimension-ranking")
    public R<List<NameValueVO>> dimensionRanking(
            @RequestParam(value = "college", required = false) String college,
            @RequestParam(value = "grade", required = false) String grade) {
        return R.ok(statsService.dimensionRanking(college, grade));
    }
}
