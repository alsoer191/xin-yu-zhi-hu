package com.psy.xinyuzhihu.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.psy.xinyuzhihu.common.AlertFlow;
import com.psy.xinyuzhihu.common.AppTime;
import com.psy.xinyuzhihu.common.BizException;
import com.psy.xinyuzhihu.common.ResultCode;
import com.psy.xinyuzhihu.datascope.Scope;
import com.psy.xinyuzhihu.datascope.ScopeHelper;
import com.psy.xinyuzhihu.entity.AssessmentRecord;
import com.psy.xinyuzhihu.entity.AuditLog;
import com.psy.xinyuzhihu.entity.SysUser;
import com.psy.xinyuzhihu.entity.WarningRecord;
import com.psy.xinyuzhihu.mapper.AssessmentRecordMapper;
import com.psy.xinyuzhihu.mapper.AuditLogMapper;
import com.psy.xinyuzhihu.mapper.SysUserMapper;
import com.psy.xinyuzhihu.mapper.WarningRecordMapper;
import com.psy.xinyuzhihu.scoring.RiskLevel;
import com.psy.xinyuzhihu.scoring.ScaleDefs;
import com.psy.xinyuzhihu.security.LoginUser;
import com.psy.xinyuzhihu.security.SecurityUtils;
import com.psy.xinyuzhihu.vo.AlertDetailVO;
import com.psy.xinyuzhihu.vo.AlertStatisticsVO;
import com.psy.xinyuzhihu.vo.HistoryTrendPointVO;
import com.psy.xinyuzhihu.vo.WarningPageVO;
import com.psy.xinyuzhihu.vo.WarningVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 预警看板与分级信息披露（Tiered Disclosure）。
 *
 * <h3>范围只从凭证来</h3>
 * <p>工单的过滤用的是**工单自己的归属快照**（{@link ScopeHelper#applyToWarning}），
 * 与 {@code CounselorService.alertCountsOf} 刻意按 user_id 统计的做法方向相反，
 * 两者都对 —— 判据见那个方法的注释。一句话：工单归谁处理，在生成那一刻就定下了。
 *
 * <h3>分级披露的边界（本类最重要的一段）</h3>
 * <p>层级取自工单上**固化**的 {@code disclose_tier} 列，不是每次按当前 riskLevel 现算。
 * 低层级时 tier-2/3 的字段**不序列化**（不是 null、不是空数组），靠
 * {@link AlertDetailVO} 字段上的 {@code @JsonInclude(NON_NULL)} 保证 ——
 * 用前端 v-if 隐藏是假的隐私保护，抓包就穿。
 */
@Service
public class AlertService {

    /** 与 mock 的措辞一致：越权与不存在给同一个回答（404 不泄露"这个 id 存在"） */
    private static final String NOT_FOUND = "预警工单不存在或不在你的管辖范围内";

    private static final int DEFAULT_PAGE_SIZE = 10;
    private static final int MAX_PAGE_SIZE = 100;

    /** 分级披露三档的说明。文案与前端 DISCLOSE_TIER_DESC 逐字一致 */
    private static final Map<Integer, String> TIER_DESC = Map.of(
            1, "仅可见总分与风险等级",
            2, "可见总分、维度得分与历史趋势",
            3, "可见关键条目提示与转介建议（本次查看已记入审计日志）");

    private static final String AUDIT_NOTICE = "本次查看已记入审计日志";

    private static final Logger log = LoggerFactory.getLogger(AlertService.class);

    /**
     * 高危置顶的排序表达式。
     *
     * <p>用 CASE WHEN 而不是 CASE 之外的写法：SQL Server 没有 MySQL 的 FIELD()，
     * 而"按风险倒序"必须由数据库做 —— 放到内存里排序就只能先取出全表，
     * 分页会彻底失效（第二页可能比第一页更严重）。
     *
     * <p>末尾一定要带 id：create_time 同为秒级精度时，同一批生成的工单
     * 在翻页之间顺序不稳定，会出现"某条工单翻页后消失"。
     */
    private static final String RISK_ORDER = "CASE risk_level"
            + " WHEN 'CRISIS' THEN 4 WHEN 'HIGH' THEN 3 WHEN 'MEDIUM' THEN 2 WHEN 'LOW' THEN 1"
            + " ELSE 0 END";

    private final WarningRecordMapper warningMapper;
    private final SysUserMapper sysUserMapper;
    private final AssessmentRecordMapper recordMapper;
    private final AuditLogMapper auditLogMapper;
    private final ObjectMapper objectMapper;

    public AlertService(WarningRecordMapper warningMapper,
                        SysUserMapper sysUserMapper,
                        AssessmentRecordMapper recordMapper,
                        AuditLogMapper auditLogMapper,
                        ObjectMapper objectMapper) {
        this.warningMapper = warningMapper;
        this.sysUserMapper = sysUserMapper;
        this.recordMapper = recordMapper;
        this.auditLogMapper = auditLogMapper;
        this.objectMapper = objectMapper;
    }

    // ── 看板列表 ────────────────────────────────────────────────────────────

    /**
     * 工单分页：高危置顶，同档按生成时间倒序。
     *
     * @param grade 收窄维度，只在管辖范围没有锁定年级时才生效（见
     *              {@link ScopeHelper#narrowingGrade}）
     * @param keyword 匹配学生姓名 / 学号。**注意**：工单表上没有姓名列，
     *                所以先用关键字在 sys_user 里定位学生 id，再用 IN 过滤工单。
     *                多一次查询换来的是"搜索栏真的能搜到人"，
     *                而在工单表上冗余姓名列会让改名后历史工单显示旧名字。
     */
    public WarningPageVO page(String status, String riskLevel, String grade, String className,
                              String keyword, Integer page, Integer size) {
        Scope scope = Scope.of(SecurityUtils.getLoginUser());
        int current = page == null || page < 1 ? 1 : page;
        int pageSize = size == null || size < 1 ? DEFAULT_PAGE_SIZE : Math.min(size, MAX_PAGE_SIZE);

        QueryWrapper<WarningRecord> wrapper = new QueryWrapper<>();
        // fail-closed：范围算不出来时这里是 AND 1 = 0，返回空集而不是全量
        ScopeHelper.applyToColumns(wrapper, scope);
        wrapper.eq(StringUtils.hasText(status), "status", status);
        wrapper.eq(StringUtils.hasText(riskLevel), "risk_level", riskLevel);
        wrapper.eq(StringUtils.hasText(className), "class_name", className);
        String narrowGrade = ScopeHelper.narrowingGrade(scope, grade);
        wrapper.eq(narrowGrade != null, "grade", narrowGrade);

        if (StringUtils.hasText(keyword)) {
            List<Long> userIds = studentIdsMatching(scope, keyword.trim());
            if (userIds.isEmpty()) {
                return WarningPageVO.of(List.of(), 0, current, pageSize);
            }
            wrapper.in("user_id", userIds);
        }

        wrapper.orderByDesc(RISK_ORDER).orderByDesc("create_time").orderByDesc("id");

        Page<WarningRecord> result = new Page<>(current, pageSize);
        warningMapper.selectPage(result, wrapper);

        LocalDateTime now = AppTime.now();
        Map<Long, SysUser> students = studentsOf(result.getRecords());
        List<WarningVO> records = result.getRecords().stream()
                .map(w -> WarningVO.of(w, students.get(w.getUserId()), now))
                .toList();
        return WarningPageVO.of(records, result.getTotal(), current, pageSize);
    }

    /**
     * 值班通道：危机且待处理的工单，按生成时间**升序**。
     *
     * <p>升序是刻意的（看板列表是倒序）：这一条是"最久没被处理的危机工单"，
     * 排在最前面的应当是等得最久的那个。看板回答"最近发生了什么"，
     * 值班通道回答"我现在该先处理谁"，两个问题的排序方向相反。
     *
     * <p>不分页：真正处于危机的待处理工单在任何一所学校里都是个位数，
     * 给它加分页反而会让"还有一页没看到"变成一个真实的风险。
     */
    public List<WarningVO> crisisPending() {
        Scope scope = Scope.of(SecurityUtils.getLoginUser());
        LambdaQueryWrapper<WarningRecord> wrapper = Wrappers.<WarningRecord>lambdaQuery()
                .eq(WarningRecord::getRiskLevel, RiskLevel.CRISIS.name())
                .eq(WarningRecord::getStatus, AlertFlow.PENDING);
        ScopeHelper.applyToWarning(wrapper, scope);
        wrapper.orderByAsc(WarningRecord::getCreateTime).orderByAsc(WarningRecord::getId);

        List<WarningRecord> rows = warningMapper.selectList(wrapper);
        LocalDateTime now = AppTime.now();
        Map<Long, SysUser> students = studentsOf(rows);
        return rows.stream().map(w -> WarningVO.of(w, students.get(w.getUserId()), now)).toList();
    }

    /** 工单基础信息。范围之外与不存在同样返回 404 */
    public WarningVO warning(Long id) {
        WarningRecord warning = requireScoped(id);
        SysUser student = warning.getUserId() == null
                ? null
                : sysUserMapper.selectById(warning.getUserId());
        return WarningVO.of(warning, student, AppTime.now());
    }

    /** 看板顶部的六个计数。一次聚合查询，不把工单取回内存里数 */
    public AlertStatisticsVO statistics() {
        LoginUser me = SecurityUtils.getLoginUser();
        /*
         * 心理老师是全校视角，**不能**套 ScopeHelper。
         *
         * 踩过的坑：这里原来直接 Scope.of(me)，而 psych 账号的 college 是
         * "学生心理健康教育中心"这种非教学单位 —— 拼进 SQL 就是
         * `college = '学生心理健康教育中心'`，一条工单都匹配不到，
         * 于是心理老师看板上 total/crisis/high 全是 0，而底下明明有 4 条 CRISIS。
         * 更难受的是接口 200、日志无异常，看起来像"系统里确实没有工单"。
         *
         * StatsService.overview() 早就为这种情况单独判过 isWholeSchool，
         * 但这里漏了 —— 同一个概念两处实现，漏一处就是这种静默归零。
         */
        Scope scope = Scope.isWholeSchool(me) ? null : Scope.of(me);
        QueryWrapper<WarningRecord> wrapper = new QueryWrapper<WarningRecord>()
                .select("COUNT(*) AS total",
                        "SUM(CASE WHEN status = 'pending' THEN 1 ELSE 0 END) AS pending",
                        "SUM(CASE WHEN status = 'following' THEN 1 ELSE 0 END) AS following",
                        "SUM(CASE WHEN status = 'referred' THEN 1 ELSE 0 END) AS referred",
                        "SUM(CASE WHEN status = 'closed' THEN 1 ELSE 0 END) AS closed",
                        "SUM(CASE WHEN risk_level = 'CRISIS' THEN 1 ELSE 0 END) AS crisis",
                        "SUM(CASE WHEN risk_level = 'HIGH' THEN 1 ELSE 0 END) AS high");
        if (scope != null) {
            ScopeHelper.applyToColumns(wrapper, scope);
        }

        List<Map<String, Object>> rows = warningMapper.selectMaps(wrapper);
        Map<String, Object> row = rows.isEmpty() ? Map.of() : rows.get(0);

        AlertStatisticsVO vo = new AlertStatisticsVO();
        vo.setTotal(longOf(row.get("total")));
        vo.setPending(longOf(row.get("pending")));
        vo.setFollowing(longOf(row.get("following")));
        vo.setReferred(longOf(row.get("referred")));
        vo.setClosed(longOf(row.get("closed")));
        vo.setCrisis(longOf(row.get("crisis")));
        vo.setHigh(longOf(row.get("high")));
        return vo;
    }

    // ── 分级信息披露 ────────────────────────────────────────────────────────

    /**
     * 分级详情。
     *
     * <p>层级 3 时**真的写一条审计日志**再返回，而不是把"已记入审计日志"
     * 当成一句固定文案：如果那句话后面没有一条记录，它就是空承诺，
     * 而分级披露的全部说服力都建立在"高危信息被查看时留下了痕迹"上。
     *
     * @param ip        查看者 IP，由 controller 从请求里取（service 不认识 web 类型）
     * @param userAgent 查看者 UA，同上
     */
    public AlertDetailVO tieredDetail(Long id, String ip, String userAgent) {
        WarningRecord warning = requireScoped(id);
        SysUser student = warning.getUserId() == null
                ? null
                : sysUserMapper.selectById(warning.getUserId());

        int tier = tierOf(warning);
        AlertDetailVO vo = new AlertDetailVO();
        vo.setWarning(WarningVO.of(warning, student, AppTime.now()));
        vo.setDiscloseTier(tier);
        vo.setTierDescription(TIER_DESC.get(tier));

        List<AssessmentRecord> rows = sessionRowsOf(warning);

        if (tier >= 2) {
            Map<String, Integer> dimensions = dimensionScoresOf(rows);
            if (!dimensions.isEmpty()) {
                vo.setDimensionScores(dimensions);
            }
            List<HistoryTrendPointVO> trend = historyTrendOf(warning.getUserId());
            if (!trend.isEmpty()) {
                vo.setHistoryTrend(trend);
            }
        }

        if (tier >= 3) {
            List<String> hints = keyItemHintsOf(warning, rows);
            if (!hints.isEmpty()) {
                vo.setKeyItemHints(hints);
            }
            vo.setReferralSuggestion(referralSuggestion(warning.getRiskLevel()));
            writeAuditLog(warning, tier, ip, userAgent);
            vo.setAuditNotice(AUDIT_NOTICE);
        }
        return vo;
    }

    /**
     * 披露层级：取工单上固化的值，缺列（早期数据）时才按当前风险等级推。
     *
     * <p>兜底分支只对"disclose_tier 列出现之前入库的工单"生效。脏值（枚举之外）
     * 一并按最保守的 1 档处理 —— 宁可少给，不要因为一个错值多披露。
     */
    private static int tierOf(WarningRecord warning) {
        if (warning.getDiscloseTier() != null) {
            return warning.getDiscloseTier();
        }
        try {
            return RiskLevel.valueOf(warning.getRiskLevel()).discloseTier();
        } catch (IllegalArgumentException | NullPointerException e) {
            return 1;
        }
    }

    /**
     * 触发这张工单的那场会话的全部记录。
     *
     * <p>{@code warning.record_id} 指向的是会话的**首行**（一级那一行，见
     * {@code AssessmentService.createWarningIfNeeded}），所以要拿 session_no
     * 把整段会话捞回来 —— 只读那一行的话，二级的 PHQ-9/GAD-7 分数全都不在，
     * 维度得分与历史趋势会双双为空。
     *
     * <p>record_id 为空、或那一行已被清掉时，回落到该学生最近一次会话：
     * 工单上展示"当时为什么报警"的最接近来源就是这里，给一张空面板不如给最近一次。
     */
    private List<AssessmentRecord> sessionRowsOf(WarningRecord warning) {
        if (warning.getUserId() == null) {
            return List.of();
        }
        String sessionNo = null;
        if (warning.getRecordId() != null) {
            AssessmentRecord head = recordMapper.selectById(warning.getRecordId());
            // 归属校验：record_id 指向别的学生的记录时宁可不用，也不要把别人的分数贴上来
            if (head != null && warning.getUserId().equals(head.getUserId())) {
                sessionNo = head.getSessionNo();
            }
        }
        if (sessionNo == null) {
            return latestSessionRows(warning.getUserId());
        }
        return recordMapper.selectList(Wrappers.<AssessmentRecord>lambdaQuery()
                .eq(AssessmentRecord::getSessionNo, sessionNo)
                .eq(AssessmentRecord::getUserId, warning.getUserId())
                .orderByAsc(AssessmentRecord::getLevel)
                .orderByAsc(AssessmentRecord::getId));
    }

    /** 最近一次会话的行。口径与 {@code AssessmentService.latestSessionRows} 一致：最新 = id 最大 */
    private List<AssessmentRecord> latestSessionRows(Long userId) {
        Page<AssessmentRecord> page = new Page<>(1, 1);
        page.setSearchCount(false);
        recordMapper.selectPage(page, Wrappers.<AssessmentRecord>lambdaQuery()
                .eq(AssessmentRecord::getUserId, userId)
                .isNotNull(AssessmentRecord::getSessionNo)
                .orderByDesc(AssessmentRecord::getId));
        if (page.getRecords().isEmpty()) {
            return List.of();
        }
        return recordMapper.selectList(Wrappers.<AssessmentRecord>lambdaQuery()
                .eq(AssessmentRecord::getSessionNo, page.getRecords().get(0).getSessionNo())
                .eq(AssessmentRecord::getUserId, userId)
                .orderByAsc(AssessmentRecord::getLevel)
                .orderByAsc(AssessmentRecord::getId));
    }

    /**
     * 维度得分（0~100）。
     *
     * <h3>为什么要"推导"，以及推导的是什么</h3>
     * <p>正路是读 {@code assessment_record.dimension_scores}（计分引擎按题目维度的
     * 汇总结果）。但那张 JSON 只有在**题库带了维度标注**时才非空，而当前题库里
     * {@code scale_question.dimension} 整列为 NULL，于是所有历史行的 JSON 都是
     * {@code {}} —— 直接读它会让 tier-2 的「维度得分」每一张工单都是空的，
     * 这个功能看起来像坏了。
     *
     * <p>所以：**有存下来的就用存下来的**；没有就用同一场会话的二级量表得分
     * 现推一个 **得分率**（得分 ÷ 满分 × 100）。三个维度各自对应一张量表：
     * <pre>
     *   抑郁     ← PHQ-9  粗分 / 27
     *   焦虑     ← GAD-7  粗分 / 21
     *   危机风险 ← C-SSRS 条目阳性则为 100，否则 0
     * </pre>
     * ⚠️ 它是**得分率**，不是常模百分位，也不代表"该维度的严重程度分位"。
     * 页面上那根进度条读作"这张量表拿满了多少"，仅此而已。
     * 危机风险之所以是 0/100 而不是"阳性条目数 ÷ 6"：C-SSRS 是"是/否"条目，
     * 这张卡片要回答的是"有没有急性风险"，不是"阳性了几条"。
     *
     * <p>题库补上维度标注之后，这段推导会自动让位给真实数据（第一分支），
     * 不需要改代码。
     */
    private Map<String, Integer> dimensionScoresOf(List<AssessmentRecord> rows) {
        // 新体系：dimension_scores 列现在存的是**维度 → 均分百分比**（0~100），
        // 由 AssessmentService.persist 写入，跨级行各自只覆盖自己测到的那几个维度，
        // 所以按行合并时取"较重者"而不是覆盖 —— 一级测的抑郁 40% 不该被
        // 二级某个不含抑郁题的行抹掉。
        Map<String, Integer> merged = new LinkedHashMap<>();
        for (AssessmentRecord row : rows) {
            if (row.getLevel() == null || row.getLevel() < 2) {
                // 一级行不参与：它是分流用的普筛，不是临床结论
                continue;
            }
            parseDimensionScores(row.getDimensionScores())
                    .forEach((k, v) -> putWorst(merged, k, v));
        }
        return merged;
    }

    /** 得分率，越界值夹到 0~100 —— 脏数据不该在页面上画出一根溢出的进度条 */
    private static int percent(int score, int max) {
        if (max <= 0) {
            return 0;
        }
        return Math.max(0, Math.min(100, Math.round(score * 100f / max)));
    }

    /** 同一维度出现多行（例如重测）时取较高的那次：与全案"以较重者为准"一致 */
    private static void putWorst(Map<String, Integer> target, String key, int value) {
        target.merge(key, value, Math::max);
    }

    /** dimension_scores 的 JSON。解析不出来时返回空 map，绝不让一条脏 JSON 把详情接口打成 500 */
    private Map<String, Integer> parseDimensionScores(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, Integer> parsed = objectMapper.readValue(json,
                    objectMapper.getTypeFactory().constructMapType(LinkedHashMap.class,
                            String.class, Integer.class));
            parsed.values().removeIf(Objects::isNull);
            return parsed;
        } catch (Exception e) {
            return Map.of();
        }
    }

    /**
     * 历史趋势：该学生历次测评的<strong>各维度均分百分比</strong>，按日期去重。
     *
     * <p>老版本取 SDS/SAS 标准分两列。换掉的原因：新题库不再有 SDS/SAS，
     * 而且"某张量表的原始分"在 60/70/80 三级题库里跨时点不可比
     * （一级 10 题满 30、三级 20 题满 60，同一个 20 分含义完全不同）。
     * 百分比归一化之后，一级的抑郁 40% 与三级的抑郁 40% 才是同一个意思。
     *
     * <p>同样按日期去重、后一次覆盖前一次，与 {@code AssessmentService.trend()} 同口径。
     */
    private List<HistoryTrendPointVO> historyTrendOf(Long userId) {
        if (userId == null) {
            return List.of();
        }
        List<AssessmentRecord> rows = recordMapper.selectList(Wrappers.<AssessmentRecord>lambdaQuery()
                .eq(AssessmentRecord::getUserId, userId)
                .orderByAsc(AssessmentRecord::getCreateTime)
                .orderByAsc(AssessmentRecord::getId));

        Map<String, HistoryTrendPointVO> byDate = new LinkedHashMap<>();
        for (AssessmentRecord row : rows) {
            if (row.getCreateTime() == null) {
                continue;
            }
            Map<String, Integer> dims = parseDimensionScores(row.getDimensionScores());
            if (dims.isEmpty()) {
                continue;
            }
            String date = row.getCreateTime().toLocalDate().toString();
            HistoryTrendPointVO point = byDate.computeIfAbsent(date, d -> {
                HistoryTrendPointVO vo = new HistoryTrendPointVO();
                vo.setDate(d);
                return vo;
            });
            dims.forEach(point::put);
        }
        return new ArrayList<>(byDate.values());
    }

    /**
     * 关键条目提示 —— 就是"为什么会报警"的原文。
     *
     * <p>来源有两个，都在库里本来就有，不是这里编的：
     * <ol>
     *   <li>工单的 {@code trigger_detail}：生成工单时写下的一句话（如
     *       "PHQ-9 得分 18 分（≥15 判为高危）"），它回答"为什么会有这张工单"；</li>
     *   <li>会话各行的 {@code crisis_reason}：计分引擎在条目阳性时写的原文
     *       （如"PHQ-9 第 9 题阳性：存在自伤/自杀意念条目阳性"）。</li>
     * </ol>
     * 这两句是不同的问题，故都保留。用 LinkedHashSet 去重：同一条目在跨级会话里
     * 可能被写两次（一级、二级各命中一次），页面上重复两行会让人以为发生了两次。
     */
    private static List<String> keyItemHintsOf(WarningRecord warning, List<AssessmentRecord> rows) {
        Set<String> hints = new LinkedHashSet<>();
        if (StringUtils.hasText(warning.getTriggerDetail())) {
            hints.add(warning.getTriggerDetail().trim());
        }
        for (AssessmentRecord row : rows) {
            if (StringUtils.hasText(row.getCrisisReason())) {
                hints.add(row.getCrisisReason().trim());
            }
        }
        return new ArrayList<>(hints);
    }

    /**
     * 处置建议。**规则文本，不是模型生成的** —— 它要能被人逐条追溯到
     * 项目文档里的处置流程，也要在离线环境下稳定复现。
     */
    private static String referralSuggestion(String riskLevel) {
        String level = riskLevel == null ? "" : riskLevel;
        return switch (level) {
            case "CRISIS" -> "建议立即启动危机干预流程：24 小时内完成首次面谈，同步联系监护人并转介至校心理健康教育中心，必要时启动转介就医。";
            case "HIGH" -> "建议 24 小时内完成首次面谈并评估转介至校心理咨询中心";
            case "MEDIUM" -> "建议 3 个工作日内完成一次谈心谈话，评估是否需要转介";
            default -> "建议按常规关注，必要时安排谈心谈话";
        };
    }

    /**
     * 高危详情的查看留痕。
     *
     * <p>写作失败**不阻断**这次查看：审计日志写不进去是运维问题，
     * 这时把辅导员挡在高危信息之外只会让处置更晚。所以这里吞掉异常并打日志 ——
     * 代价是"这次查看没留痕"，比"看不到高危学生的情况"小得多。
     */
    private void writeAuditLog(WarningRecord warning, int tier, String ip, String userAgent) {
        try {
            LoginUser viewer = SecurityUtils.getLoginUser();
            AuditLog log = new AuditLog();
            log.setUserId(viewer.getId());
            log.setUsername(viewer.getUsername());
            log.setRealName(viewer.getRealName());
            log.setRole(viewer.getRole());
            log.setAction("VIEW_CRISIS_DETAIL");
            log.setTargetType("WARNING_RECORD");
            log.setTargetId(String.valueOf(warning.getId()));
            log.setDetail("{\"discloseTier\":" + tier
                    + ",\"riskLevel\":\"" + warning.getRiskLevel()
                    + "\",\"warningNo\":\"" + warning.getWarningNo() + "\"}");
            log.setIp(ip);
            log.setUserAgent(userAgent);
            // audit_log 没有默认值也没填充分注解，必须显式给
            log.setCreateTime(AppTime.now());
            auditLogMapper.insert(log);
        } catch (RuntimeException e) {
            log.warn("高危详情审计写入失败，warningId={}", warning.getId(), e);
        }
    }

    // ── 工具 ────────────────────────────────────────────────────────────────

    /**
     * 按 id 取工单并复核范围；越权与不存在都抛 404。
     *
     * <p>公开给 {@link InterventionService}：工作台的每一次读写都要做同一件事，
     * 两边各写一份的话，改了一处忘了另一处就是一个越权入口 ——
     * 而"改漏了"在这类代码里不会有任何症状，直到有人手动改了 URL 上的工单号。
     */
    public WarningRecord requireScoped(Long id) {
        Scope scope = Scope.of(SecurityUtils.getLoginUser());
        LambdaQueryWrapper<WarningRecord> wrapper = Wrappers.<WarningRecord>lambdaQuery()
                .eq(WarningRecord::getId, id);
        ScopeHelper.applyToWarning(wrapper, scope);
        WarningRecord warning = warningMapper.selectOne(wrapper);
        if (warning == null) {
            throw new BizException(NOT_FOUND, ResultCode.NOT_FOUND.getCode());
        }
        return warning;
    }

    /** 关键字命中的学生 id（限本范围内的账号） */
    private List<Long> studentIdsMatching(Scope scope, String keyword) {
        LambdaQueryWrapper<SysUser> wrapper = Wrappers.<SysUser>lambdaQuery()
                .eq(SysUser::getRole, "student")
                // and(...) 把三个 like 括起来：逻辑删除是直接追加 AND deleted=0，
                // 而 AND 的优先级高于 OR，不括起来条件会悄悄变形
                .and(w -> w.like(SysUser::getRealName, keyword)
                        .or().like(SysUser::getStudentNo, keyword));
        ScopeHelper.applyToUser(wrapper, scope);
        return sysUserMapper.selectList(wrapper).stream().map(SysUser::getId).toList();
    }

    /**
     * 一次批查把整页工单的姓名/学号补齐。
     *
     * <p>不做 join 的理由见 {@link WarningVO} 的注释。这里**只取当前页的 id**，
     * IN 参数远低于 SQL Server 的 2100 上限。
     */
    private Map<Long, SysUser> studentsOf(Collection<WarningRecord> warnings) {
        List<Long> ids = warnings.stream()
                .map(WarningRecord::getUserId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<Long, SysUser> students = new LinkedHashMap<>();
        for (SysUser user : sysUserMapper.selectByIds(ids)) {
            students.put(user.getId(), user);
        }
        return students;
    }

    /** COUNT/SUM 的返回类型随驱动而变（Integer / Long / BigDecimal），统一转 long */
    private static long longOf(Object value) {
        return value instanceof Number number ? number.longValue() : 0L;
    }
}
