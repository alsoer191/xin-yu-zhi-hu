package com.psy.xinyuzhihu.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.psy.xinyuzhihu.common.BizException;
import com.psy.xinyuzhihu.entity.AssessmentRecord;
import com.psy.xinyuzhihu.mapper.AssessmentRecordMapper;
import com.psy.xinyuzhihu.security.LoginUser;
import com.psy.xinyuzhihu.scoring.RadarItem;
import com.psy.xinyuzhihu.security.SecurityUtils;
import com.psy.xinyuzhihu.vo.LatestAssessmentVO;
import com.psy.xinyuzhihu.vo.PlanVO;
import com.psy.xinyuzhihu.vo.StudentDashboardVO;
import com.psy.xinyuzhihu.vo.StudentProfileVO;
import com.psy.xinyuzhihu.vo.UserInfoVO;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 学生端聚合：首页、个人中心、方案推荐。
 *
 * <p>⚠️ 这个类**不重新实现**趋势/雷达/风险等级的算法，而是调用
 * {@link AssessmentService} 已有的公开方法。首页与 /assessment/* 系列
 * 必须给出同一份数字 —— 一旦各写一份，改了一处忘了另一处，
 * 症状是"首页折线"和"趋势页折线"在同一天显示不同的分数，
 * 而这种不一致在演示时几乎必然被评委问到。
 */
@Service
public class StudentService {

    /** 首页推荐方案条数（与结果页一致，见 AssessmentService.PLAN_LIMIT） */
    private static final int DASHBOARD_PLAN_LIMIT = 3;

    /**
     * "更多适配方案"抽屉的条数（优化4）。
     *
     * <p>首页只铺 3 条，点了"更多"要能看到剩下的 —— 一次给到 6 条，
     * 再多就超出"能读完"的范围了（匹配逻辑里还会按维度去重，所以实际可能少于 6）。
     */
    private static final int RECOMMEND_PLAN_LIMIT = 6;

    private final AssessmentService assessmentService;
    private final AssessmentRecordMapper recordMapper;
    private final PlanService planService;

    public StudentService(AssessmentService assessmentService,
                          AssessmentRecordMapper recordMapper,
                          PlanService planService) {
        this.assessmentService = assessmentService;
        this.recordMapper = recordMapper;
        this.planService = planService;
    }

    /**
     * 首页聚合。未测评时返回空态对象（hasAssessment=false），不抛错。
     */
    public StudentDashboardVO dashboard() {
        LoginUser user = SecurityUtils.getLoginUser();
        UserInfoVO userInfo = UserInfoVO.from(user);

        LatestAssessmentVO latest = assessmentService.latest();
        if (latest == null) {
            // 大一新生第一次进入就是这条路径 —— 必须是正常的空态响应
            return StudentDashboardVO.empty(userInfo);
        }

        StudentDashboardVO vo = new StudentDashboardVO();
        vo.setHasAssessment(true);
        vo.setUserInfo(userInfo);
        vo.setLatest(latest);
        // 复用同一套聚合，不另起一份实现
        vo.setTrend(assessmentService.trend());
        List<RadarItem> radar = assessmentService.radar();
        vo.setRadar(radar);
        // ⚠️ 传整张雷达图而不是只传主标签：主标签只是 13 个维度里最突出的那一个，
        //    焦虑同样偏高的学生如果只收到适应类方案，等于丢了半份报告（优化4）
        //    低风险仍走"随机抽通用方案"（见 PlanService 类注释的修正②）
        vo.setPlans(planService.matchByDimensions(radarScores(radar), latest.getMainTag(),
                user.getCollege(), user.getGrade(),
                latest.getRiskLevel(), DASHBOARD_PLAN_LIMIT));
        return vo;
    }

    /**
     * 把雷达图数据转成"维度中文名 → 困扰度"。
     *
     * <p>雷达图的 {@code score} 已经是困扰度口径（越高越困扰，正向维度已在题库
     * 用 is_reverse 处理过），直接拿来用即可 —— 不要在这里再翻一次正向维度。
     */
    private static Map<String, Integer> radarScores(List<RadarItem> radar) {
        Map<String, Integer> scores = new LinkedHashMap<>();
        if (radar == null) {
            return scores;
        }
        for (RadarItem item : radar) {
            if (item.dimension() != null) {
                scores.put(item.dimension(), item.score());
            }
        }
        return scores;
    }

    /**
     * 个人中心：测评次数按会话去重，不是按 record 行数。
     *
     * <p>用一次 GROUP BY 拿"每个会话的一个代表时间"，再在内存里数个数、
     * 取最大时间 —— 一个学生做过的测评次数天然很小，没必要为它写两条 SQL。
     */
    public StudentProfileVO profile() {
        LoginUser user = SecurityUtils.getLoginUser();

        List<AssessmentRecord> rows = recordMapper.selectList(Wrappers.<AssessmentRecord>lambdaQuery()
                .select(AssessmentRecord::getSessionNo, AssessmentRecord::getCreateTime)
                .eq(AssessmentRecord::getUserId, user.getId())
                .isNotNull(AssessmentRecord::getSessionNo)
                .orderByAsc(AssessmentRecord::getCreateTime));

        StudentProfileVO vo = new StudentProfileVO();
        vo.setUserInfo(UserInfoVO.from(user));

        if (rows.isEmpty()) {
            vo.setAssessmentCount(0);
            vo.setLastAssessmentTime(null);
            return vo;
        }

        Set<String> sessions = new HashSet<>();
        LocalDateTime last = null;
        for (AssessmentRecord row : rows) {
            sessions.add(row.getSessionNo());
            // 升序遍历，最后一个非空时间即最近一次
            if (row.getCreateTime() != null) {
                last = row.getCreateTime();
            }
        }
        vo.setAssessmentCount(sessions.size());
        vo.setLastAssessmentTime(last);
        return vo;
    }

    /**
     * 智能推送的图文方案。
     *
     * <p>{@code tag} 为空时退化成"通用推荐"（取前若干条，与 mock 一致）；
     * 这是首页"换一批"按钮走的路径 —— 它不带标签。
     */
    public List<PlanVO> recommendPlans(String tag) {
        LoginUser user = SecurityUtils.getLoginUser();
        LatestAssessmentVO latest = assessmentService.latest();
        // 首页"换一批"不带标签时也要做年级过滤，否则低年级学生会看到
        // 2023 级的「就业」方案（同一类问题，只是这条路径不带标签、不容易被注意到）
        if (tag == null || tag.isBlank()) {
            if (latest == null) {
                // 没测评过：没有报告可依据，给通用方案（不含危机类）
                return planService.recommend(RECOMMEND_PLAN_LIMIT, user.getCollege(), user.getGrade());
            }
            // 有测评但没指定标签：按整张雷达图匹配，与首页同一口径
            return planService.matchByDimensions(radarScores(assessmentService.radar()),
                    latest.getMainTag(), user.getCollege(), user.getGrade(),
                    latest.getRiskLevel(), RECOMMEND_PLAN_LIMIT);
        }
        // 指定了标签（老师从标签排行点进来）：仍按这个标签优先，再用其余维度补齐
        return planService.matchByDimensions(radarScores(assessmentService.radar()), tag,
                user.getCollege(), user.getGrade(),
                latest == null ? null : latest.getRiskLevel(), RECOMMEND_PLAN_LIMIT);
    }

    /**
     * 方案详情；不存在时抛业务异常。
     *
     * <p>用 404 这个 code 是刻意与 mock 对齐：mock 抛的是
     * {@code MockBizError('方案不存在', 404)}。HTTP 状态码仍然是 200
     * （见信封契约），404 只出现在信封的 code 字段里。
     */
    public PlanVO planDetail(String planCode) {
        PlanVO plan = planService.detail(planCode);
        if (plan == null) {
            throw new BizException("方案不存在", 404);
        }
        return plan;
    }
}
