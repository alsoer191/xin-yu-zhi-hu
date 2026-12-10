package com.psy.xinyuzhihu.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.psy.xinyuzhihu.common.AppTime;
import com.psy.xinyuzhihu.datascope.Scope;
import com.psy.xinyuzhihu.datascope.ScopeHelper;
import com.psy.xinyuzhihu.entity.AssessmentRecord;
import com.psy.xinyuzhihu.entity.SysUser;
import com.psy.xinyuzhihu.entity.WarningRecord;
import com.psy.xinyuzhihu.mapper.AssessmentRecordMapper;
import com.psy.xinyuzhihu.mapper.SysUserMapper;
import com.psy.xinyuzhihu.mapper.WarningRecordMapper;
import com.psy.xinyuzhihu.security.LoginUser;
import com.psy.xinyuzhihu.security.SecurityUtils;
import com.psy.xinyuzhihu.scoring.Dimension;
import com.psy.xinyuzhihu.vo.AlertStatisticsVO;
import com.psy.xinyuzhihu.vo.GradeTrendVO;
import com.psy.xinyuzhihu.vo.NameValueVO;
import com.psy.xinyuzhihu.vo.StatsOverviewVO;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 数据大屏的五个统计口。
 *
 * <h3>范围与下钻是两件事</h3>
 * <p>每个方法都做两步，顺序不能反：
 * <ol>
 *   <li>先按凭证收窄（{@link ScopeHelper}）—— 这一步决定"最多能看到什么"；</li>
 *   <li>再应用请求参数里的 {@code college}/{@code grade} —— 这一步只能**再收窄**。
 *       它与上一步是 AND 关系，所以传一个别院的 college 得到的只会是空集，
 *       而不是别人的数据。这是"改 URL 参数结果不变"那句答辩演示在全屏页上的落点。</li>
 * </ol>
 * 年级参数额外受 {@link ScopeHelper#narrowingGrade} 约束：范围已经锁死年级时，
 * 参数里的年级**被忽略**（忽略而不是报错 —— 报错会把范围策略泄露给调用方）。
 *
 * <h3>聚合都在数据库里做</h3>
 * <p>没有一处"取出全部行再在内存里数"。工单与记录表的行数会随使用天数增长，
 * 而大屏是每次打开都要拉一次的接口 —— 内存聚合在演示数据上看起来毫无问题，
 * 到真实数据量时才变成"打开大屏要等 5 秒"。
 */
@Service
public class StatsService {

    /** 趋势图的窗口：近 12 个自然月（含本月） */
    private static final int TREND_MONTHS = 12;

    /**
     * 在校的四届（年级代码）。
     *
     * <p>与 {@link com.psy.xinyuzhihu.scoring.ScaleDefs#GRADE_SENIOR}（2023 = 大四）
     * 和 {@link com.psy.xinyuzhihu.scoring.ScaleDefs#GRADE_FRESHMAN}（2026 = 大一）
     * 同源 —— 改招生年份时**这三处要一起改**，否则趋势图的年级与标签推导会打架。
     *
     * <p>只用于"没有被数据覆盖的那些年级也要画出来"（贴底 0 线），
     * 不做任何过滤：库里若出现别的年级会被并进来，不会被漏掉。
     */
    private static final List<String> CAMPUS_GRADES = List.of("2023", "2024", "2025", "2026");

    /** 标签排行的条数上限。柱状图超过 10 根之后没有人读得出哪根更高 */
    private static final int TAG_LIMIT_N = 10;
    /** 13 维度排行只取前 5（优化11）：再多也没有「优先在哪个方向做工作」的信息量 */
    private static final int DIMENSION_LIMIT = 5;
    /** 维度百分比超过这个才算偏高。与 scoring.DimensionDef 的轻度下限（35）对齐 */
    private static final int DIMENSION_THRESHOLD = 35;

    private final SysUserMapper sysUserMapper;
    private final WarningRecordMapper warningMapper;
    private final AssessmentRecordMapper recordMapper;
    private final AlertService alertService;

    public StatsService(SysUserMapper sysUserMapper,
                        WarningRecordMapper warningMapper,
                        AssessmentRecordMapper recordMapper,
                        AlertService alertService) {
        this.sysUserMapper = sysUserMapper;
        this.warningMapper = warningMapper;
        this.recordMapper = recordMapper;
        this.alertService = alertService;
    }

    /**
     * 顶部五个总量指标。
     *
     * <p>工单侧的四个数直接复用 {@link AlertService#statistics()}：它与看板顶部
     * 是同一个问题（同一批工单的同一批计数），各自写一份聚合迟早会出现
     * "大屏说 32 条、看板说 30 条"，而两个页面并排看时那种差异没法解释。
     */
    /**
     * 这个角色是不是"全校视角"。
     *
     * <p>判据收口到 {@link Scope#isWholeSchool} —— 早先这里和 AlertService
     * 各写一份，AlertService 那份漏了判断，心理老师看板静默归零。
     */
    private static boolean isWholeSchool(LoginUser me) {
        return Scope.isWholeSchool(me);
    }

    /**
     * 心理老师的"范围"。
     *
     * <p>返回 {@code null} 表示全校，各查询据此**跳过** ScopeHelper；
     * 辅导员/学生走原路径（那是 fail-closed 的，绝不能默认跳过）。
     */
    private static Scope scopeOrNull(LoginUser me) {
        return isWholeSchool(me) ? null : Scope.of(me);
    }

    /**
     * 全校口径下的年级筛选。
     *
     * <p>没有范围时 {@link ScopeHelper#narrowingGrade} 无法调用（它要求传 scope），
     * 这里单独做一次空串归一 —— 理由与那个方法里写的一致：
     * 前端"未选择"是发空串，直接拼进 SQL 会变成 {@code grade = ''}，
     * 结果永远是空的，而且接口 200、日志无异常。
     */
    private static String paramGrade(String grade) {
        return StringUtils.hasText(grade) ? grade : null;
    }

    public StatsOverviewVO overview() {
        Scope scope = scopeOrNull(SecurityUtils.getLoginUser());

        LambdaQueryWrapper<SysUser> students = Wrappers.<SysUser>lambdaQuery()
                .eq(SysUser::getRole, "student");
        /*
         * 心理老师没有学院/年级（注册时不填），ScopeHelper 对"学院为空"一律
         * fail-closed 成 1 = 0 —— 于是同一段代码放到这一端会得到"在册学生 0 人"。
         * 所以这里显式分流：全校统计不套范围；只有 non-全校角色才走 ScopeHelper。
         * 判据用角色而不是"学院是否为空"，因为"学院为空"在辅导员那边意味着凭证坏了。
         */
        if (scope != null) {
            ScopeHelper.applyToUser(students, scope);
        }
        Long studentTotal = sysUserMapper.selectCount(students);

        AlertStatisticsVO alerts = alertService.statistics();
        StatsOverviewVO vo = new StatsOverviewVO();
        vo.setStudentTotal(studentTotal == null ? 0L : studentTotal);
        vo.setWarningTotal(alerts.getTotal());
        vo.setCrisisTotal(alerts.getCrisis());
        vo.setHighTotal(alerts.getHigh());
        vo.setClosedTotal(alerts.getClosed());
        return vo;
    }

    /**
     * 学院分布（饼图）。传了 college 就下钻为该学院的**年级**分布。
     *
     * <p>下钻的返回形状与总览完全一致（{@code {name, value}}），名字的含义
     * 从"学院"变成"年级" —— 前端用同一个组件渲染两级，不需要两套数据契约。
     */
    public List<NameValueVO> collegeDistribution(String college) {
        Scope scope = scopeOrNull(SecurityUtils.getLoginUser());
        boolean drillDown = StringUtils.hasText(college);
        String groupColumn = drillDown ? "grade" : "college";

        QueryWrapper<WarningRecord> wrapper = new QueryWrapper<WarningRecord>()
                .select(groupColumn + " AS name", "COUNT(*) AS value")
                .groupBy(groupColumn)
                .orderByDesc("COUNT(*)");
        if (scope != null) {
            ScopeHelper.applyToColumns(wrapper, scope);
        }
        wrapper.eq(drillDown, "college", college);
        // 分组列可能为空（历史数据的归属快照没写全），空名字在饼图上是一块无标签的扇区
        wrapper.isNotNull(groupColumn);

        return toNameValues(warningMapper.selectMaps(wrapper));
    }

    /**
     * 近 12 个月各年级的工单趋势（折线）。
     *
     * <p>月份是**固定的 12 个**，缺失的月份填 0 并按位置对齐（见 {@link GradeTrendVO}）：
     * 按"有数据的月份"生成 x 轴会让不同年级的线在图上错位，看图的人会把
     * "那个月没数据"误读成"那个月没预警"。
     *
     * <h3>年级：始终画满在校的四届，没有数据的就是一条贴底的 0 线</h3>
     *
     * <p>⚠️ 这里做过一次方向相反的决定，理由记在下面，别再来回改。
     *
     * <p><b>原来的做法</b>：只画"窗口内真的有工单"的年级，理由是
     * "一条从头到尾贴地的线只会让人以为读数坏了"。
     *
     * <p><b>现在改成画满四届</b>（2023~2026），因为实际看板的人会去**数线的条数**：
     * <pre>
     *   某学院只显示 2023、2026 两条线 → "学校不是四个年级吗？另外两个年级呢？"
     *   某学院显示 2023、2024 两条     → 同一个疑问
     * </pre>
     * 这个疑问本身比"多出一条平线"更伤可信度 —— 前者让人怀疑**数据不全**，
     * 后者只是让人看出"这个年级没有预警"。而"某年级整年零预警"其实是
     * **值得被看见的信息**（说明该年级情况良好，或者该年级还没人注册）。
     *
     * <p>所以现在：未被范围锁定年级时，固定输出 2023/2024/2025/2026 四条；
     * 若库里出现这四届之外的年级（例如将来新招生），也一并画上，不会被漏掉。
     *
     * <p>⚠️ 例外：范围和年级被锁定时（如"计算机学院 2024 级"的辅导员），
     * **只画那一个年级**。给他画四条、三条是平的，反而是在暗示他
     * "你能看到别的年级"，与数据权限的语义相冲突。
     */
    public GradeTrendVO gradeTrend(String college) {
        Scope scope = scopeOrNull(SecurityUtils.getLoginUser());
        YearMonth current = YearMonth.from(AppTime.today());
        List<String> months = new ArrayList<>(TREND_MONTHS);
        for (int i = TREND_MONTHS - 1; i >= 0; i--) {
            months.add(current.minusMonths(i).toString());
        }
        LocalDate windowStart = current.minusMonths(TREND_MONTHS - 1L).atDay(1);

        // ⚠️⚠️ 月份截取必须用 MySQL 的 DATE_FORMAT。
        //    原先写的是 SQL Server 的 CONVERT：
        //        CONVERT(char(7), create_time, 120)   -- 取 'yyyy-MM'
        //    MySQL **没有 CONVERT(类型, 表达式, 样式码)** 这个三参数形式，
        //    执行时报 "You have an error in your SQL syntax"，
        //    这个接口直接 500 —— 前端大屏会弹「系统繁忙，请稍后重试」，
        //    而同一页面上其他图都正常，看起来像"只有趋势图坏了"。
        //
        //    这是我换库时漏掉的一处：当时按 GETDATE / ISNULL / OFFSET..FETCH /
        //    NVARCHAR 等关键词全量搜索过，但**没想到 CONVERT** ——
        //    它在 SQL Server 里太常见，反而容易被"这不是方言、这是标准函数"的
        //    错觉放过。教训：换库自查要按**函数清单**逐个过，
        //    不能只搜自己"觉得像方言"的那些。
        //
        //    '%Y-%m' 的输出与 YearMonth.toString() 一致（都是 yyyy-MM），
        //    所以下面 months 里的字符串能直接对上，不需要额外转换。
        final String monthExpr = "DATE_FORMAT(create_time, '%Y-%m')";

        QueryWrapper<WarningRecord> wrapper = new QueryWrapper<WarningRecord>()
                .select("grade AS grade", monthExpr + " AS ym", "COUNT(*) AS cnt")
                .ge("create_time", windowStart.atStartOfDay())
                .isNotNull("grade")
                .groupBy("grade", monthExpr);
        if (scope != null) {
            ScopeHelper.applyToColumns(wrapper, scope);
        }
        wrapper.eq(StringUtils.hasText(college), "college", college);

        // grade → (yyyy-MM → 条数)
        Map<String, Map<String, Long>> byGrade = new LinkedHashMap<>();
        for (Map<String, Object> row : warningMapper.selectMaps(wrapper)) {
            String grade = str(row.get("grade"));
            if (grade == null) {
                continue;
            }
            byGrade.computeIfAbsent(grade, k -> new LinkedHashMap<>())
                    .merge(str(row.get("ym")), longOf(row.get("cnt")), Long::sum);
        }

        List<String> grades = resolveTrendGrades(scope, byGrade.keySet());

        List<GradeTrendVO.Series> series = new ArrayList<>(grades.size());
        for (String grade : grades) {
            // 没有该年级的数据时，counts 为 null，下面 getOrDefault 全部填 0 ——
            // 于是这条线在图上就是一条贴底的直线，正是想要的效果
            Map<String, Long> counts = byGrade.get(grade);
            List<Long> data = new ArrayList<>(months.size());
            for (String month : months) {
                data.add(counts == null ? 0L : counts.getOrDefault(month, 0L));
            }
            series.add(GradeTrendVO.Series.of(grade, data));
        }

        GradeTrendVO vo = new GradeTrendVO();
        vo.setMonths(months);
        vo.setSeries(series);
        return vo;
    }

    /**
     * 趋势图要画哪些年级。
     *
     * <p>两种情况见 {@link #gradeTrend} 的注释：
     * <ul>
     *   <li>范围**锁定了年级**（如"计算机学院 2024 级"）→ 只返回那一个；</li>
     *   <li>范围覆盖全年级 → 返回在校的四届（2023~2026），
     *       并补齐库里出现过但不在四届之内的年级（将来新招生不会被漏掉）。</li>
     * </ul>
     *
     * @param presentGrades 窗口内真的有工单的年级（可能为空）
     */
    private static List<String> resolveTrendGrades(Scope scope, Set<String> presentGrades) {
        if (scope != null && scope.grade() != null) {
            // 锁定了年级：只画这一个。即使没有工单也返回它，
            // 让图里出现一条贴底的线，而不是整块空白 ——
            // "这个年级今年没有预警"本身就是有效信息。
            return List.of(scope.grade());
        }
        Set<String> merged = new TreeSet<>(CAMPUS_GRADES);
        merged.addAll(presentGrades);
        return new ArrayList<>(merged);
    }

    /**
     * 风险等级分布（环形图）。
     *
     * <p>顺序固定为 CRISIS → HIGH → MEDIUM → LOW，与图例的阅读顺序一致；
     * 计数为 0 的等级**整个不返回**（与 mock 一致）—— 一个 0 值的扇区在图例上
     * 仍然占一行，会让人以为那块颜色没渲染出来。
     */
    public List<NameValueVO> riskPie(String college, String grade) {
        Scope scope = scopeOrNull(SecurityUtils.getLoginUser());

        QueryWrapper<WarningRecord> wrapper = new QueryWrapper<WarningRecord>()
                .select("risk_level AS name", "COUNT(*) AS value")
                .groupBy("risk_level");
        if (scope != null) {
            ScopeHelper.applyToColumns(wrapper, scope);
        }
        wrapper.eq(StringUtils.hasText(college), "college", college);
        String narrowGrade = scope != null
                ? ScopeHelper.narrowingGrade(scope, grade)
                : paramGrade(grade);
        wrapper.eq(narrowGrade != null, "grade", narrowGrade);

        Map<String, Long> counts = new LinkedHashMap<>();
        for (NameValueVO item : toNameValues(warningMapper.selectMaps(wrapper))) {
            counts.put(item.getName(), item.getValue());
        }

        List<NameValueVO> pie = new ArrayList<>();
        for (String level : List.of("CRISIS", "HIGH", "MEDIUM", "LOW")) {
            long value = counts.getOrDefault(level, 0L);
            if (value > 0) {
                pie.add(NameValueVO.of(level, value));
            }
        }
        return pie;
    }

    /**
     * 问题标签排行（柱状）。<b>每个学生只归入他「最新一次测评」的标签。</b>
     *
     * <p>⚠️ 没有真实标签数据时**返回空数组**，不返回一组演示值。
     * mock 里有一段"没有数据就给就业/焦虑/抑郁…"的兜底，那是给纯前端演示用的；
     * 在数据大屏上凭空造出一组数字，等于让看板的人按假数据做判断 ——
     * 图是空的，至少是诚实的。
     *
     * <h3>这个数字被改过两轮，两轮都是"各标签人数之和 > 管辖学生数"</h3>
     *
     * <b>第一轮：{@code COUNT(*)} → {@code COUNT(DISTINCT user_id)}</b>
     * <p>{@code main_tag} 是**会话级**结论（收口时回写到该会话的全部行），
     * 一次三级测评会话有 6~7 条记录都带同一个标签，于是按记录数统计会得到
     * "危机 20 人"而该辅导员只管 9 个学生。实测数据：
     * <pre>
     *   按记录数：危机 20 / 焦虑 12 / 就业 10 / 适应 10 / 抑郁 4 = 合计 56
     *   按人数  ：危机  2 / 焦虑  1 / 就业  2 / 适应  2 / 抑郁 1 = 合计  9
     * </pre>
     *
     * <b>第二轮：{@code COUNT(DISTINCT user_id)} 还不够</b>
     * <p>去重只解决了"一次会话被数多次"，没解决"<b>一个学生被数多次</b>"。
     * 学生的标签会随时间变化（先"抑郁"、后"危机"），去重人数会把同一个人
     * 同时算进两个标签：
     * <pre>
     *   实测（某辅导员管辖 3 个学生）：
     *     周子轩 → 07-11 抑郁、10-07 危机   ← 一个人占了两个标签
     *     郭博文 → 就业
     *     张嘉怡 → 适应
     *   去重人数  ：危机1 + 就业1 + 抑郁1 + 适应1 = 合计 4  ← 大于学生总数 3
     *   每人最新一条：危机1 + 就业1 + 适应1       = 合计 3  ← 正确
     * </pre>
     * 所以这里改成：**先为每个学生取他最新的一条测评记录，再按该记录的标签分组计数**。
     * 这样合计恰好等于"有测评记录的学生数"，柱子之和不会超过总人数 ——
     * 这正是看板的人会去核对的那个关系。
     *
     * <p>⚠️ 口径的副作用（有意为之）：一个学生"曾经抑郁、现在危机"时，
     * 他**只计入危机**，抑郁那根柱子会少一个人。这是对的 ——
     * 图要回答的是"现在有多少学生面临这类问题"，而不是"历史上多少人得过"。
     */
    public List<NameValueVO> tagRanking(String college, String grade) {
        Scope scope = scopeOrNull(SecurityUtils.getLoginUser());
        // 全校视角（心理老师）没有"范围不可解析"这回事，只有辅导员要走这道闸
        if (scope != null && !ScopeHelper.isResolvable(scope)) {
            return List.of();
        }

        /*
         * 具体 SQL 在 AssessmentRecordMapper.rankProblemTags —— 必须手写，
         * 因为条件构造器做不到"每人取最新一条"（它生成的 FROM 子句不带表别名，
         * 而这件事需要自连接或相关子查询，都要别名）。
         *
         * ⚠️ 手写 SQL 享受不到两条自动保护，所以这里手动补上：
         *   ① 逻辑删除：@Select 里已写明 r.deleted = 0
         *      （条件构造器会自动追加，注解 SQL 不会）
         *   ② fail-closed：上面的 isResolvable 检查 —— 没有它，
         *      范围解析失败时 college/grade 都是 null，SQL 里的 <if> 全不生效，
         *      直接把**全库**标签返回给一个范围无效的辅导员。
         *      这是本项目最不能犯的错误（越权看到别人的数据）。
         */
        /*
         * ⚠️ 下钻参数的优先次序（与其它统计方法一致）：
         *   辅导员的范围已经锁死了学院，所以**忽略**传入的学院参数，
         *   一律用 scope.college() —— 否则传一个别的学院就能看到别人的数据。
         *
         * ⚠️ 年级这里**不能直接用 narrowingGrade 的返回值**。
         *    它的语义是"要不要追加 grade 条件"：范围锁死年级时返回 null，
         *    是给 `wrapper.eq(narrowGrade != null, "grade", narrowGrade)` 用的
         *    （条件构造器把"范围已锁定"这件事交给 ScopeHelper.applyToColumns 去做）。
         *    而手写 SQL 没有那个自动追加，只收到 null 就等于**把年级这道过滤丢了**。
         *    实测：某辅导员锁定"计算机学院 2024 级"，管辖 4 人，
         *    却统计出全学院 9 人的标签（合计 6 > 4）—— 越权看到了别的年级。
         *    所以这里补一次合并：范围锁定的年级优先。
         */
        String scopedCollege = scope != null ? scope.college() : (StringUtils.hasText(college) ? college : null);
        String scopedGrade = scope == null
                ? paramGrade(grade)
                : (scope.grade() != null ? scope.grade() : ScopeHelper.narrowingGrade(scope, grade));

        List<Map<String, Object>> rows = recordMapper.rankProblemTags(scopedCollege, scopedGrade);
        // SQL 里已按 value 降序，这里再截前 N 条
        if (rows.size() > TAG_LIMIT_N) {
            rows = rows.subList(0, TAG_LIMIT_N);
        }
        return toNameValues(rows);
    }

    /**
     * 13 维度排行（优化11）：<b>在管辖范围内，每个学生最新一条记录的 13 个维度</b>，
     * 统计"百分比 ≥ 门槛"的维度各有多少人，取前 5。
     *
     * <h3>为什么不再用 main_tag</h3>
     * <p>原来的「问题标签排行」统计的是 {@code main_tag} —— 每个学生**只有一个**标签，
     * 于是"抑郁 1 人、焦虑 1 人"这类非常粗的柱子，看不出"这一届学生在哪些维度上
     * 普遍偏高"。而 13 维度是同时存在的，一个人可以抑郁 62 又孤独 55，
     * 维度排行才能回答"该优先在哪个方向上做工作"。
     *
     * <h3>口径（三条，图上都看不到但都会被核对）</h3>
     * <ol>
     *   <li><b>每人只算一次</b>：取每人**最近一次测评**。一次测评会落成多条 record
     *       （一级 6 行、二级 7 行、三级 8 行），每行只带自己那几个维度 ——
     *       所以"每人一行"是错的，要按 {@code (user_id, session_no, level)} 成批取
     *       （口径与陷阱见 {@link AssessmentRecordMapper#rankDimensions}）。</li>
     *   <li><b>13 根柱子都要有</b>：SQL 只返回有人的维度，这里用
     *       {@link Dimension#values()} 补齐 0 人的维度。少几根柱子会让人误以为
     *       "这一届压力、冲动性没问题"，实际可能是没人测到过 —— 0 也要显式画出来。</li>
     *   <li><b>归到 13 个标准维度</b>：老数据里可能有"危机"这种非标准标签（SQL 白名单过滤），
     *       而库里"正念・觉察"和"正念/觉察"两种写法都有，这里再归一一次。</li>
     * </ol>
     *
     * <p>⚠️ 与其它统计一样：范围不可解析时**返回空数组**而不是全库数据。
     */
    public List<NameValueVO> dimensionRanking(String college, String grade) {
        Scope scope = scopeOrNull(SecurityUtils.getLoginUser());
        if (scope != null && !ScopeHelper.isResolvable(scope)) {
            return List.of();
        }
        // 下钻参数优先次序与 tagRanking / riskPie 完全一致：
        // 辅导员的范围已经锁死学院，忽略传入的学院参数；
        // 年级范围锁定时 scope.grade() 优先（见 tagRanking 里那段长注释记的事故）。
        String scopedCollege = scope != null ? scope.college() : (StringUtils.hasText(college) ? college : null);
        String scopedGrade = scope == null
                ? paramGrade(grade)
                : (scope.grade() != null ? scope.grade() : ScopeHelper.narrowingGrade(scope, grade));

        List<Map<String, Object>> rows = recordMapper.rankDimensions(scopedCollege, scopedGrade);

        // 归一：同一维度可能以 "正念・觉察" / "正念/觉察" 两种写法出现，合并成同一根柱子
        Map<String, Long> merged = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            String name = normalizeDimension(str(row.get("name")));
            if (name == null) {
                continue;
            }
            merged.merge(name, longOf(row.get("value")), Long::sum);
        }
        // 补齐 0 人维度：13 个标准维度一个不少，图上才能看出"这个方向还没人测到"
        for (Dimension d : Dimension.values()) {
            merged.putIfAbsent(d.label(), 0L);
        }
        List<NameValueVO> list = new ArrayList<>(merged.size());
        merged.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .forEach(e -> list.add(NameValueVO.of(e.getKey(), e.getValue())));
        return list;
    }

    /**
     * 维度名归一：忽略分隔符差异（"正念・觉察" / "正念/觉察" / "正念-觉察"）。
     * 不在 13 个标准维度里的名字返回 null（老数据里的"危机"这类只在 main_tag 有意义）。
     */
    private static String normalizeDimension(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String key = raw.trim();
        String loose = looseLabel(key);
        for (Dimension d : Dimension.values()) {
            if (d.name().equalsIgnoreCase(key) || looseLabel(d.label()).equals(loose)) {
                return d.label();
            }
        }
        return null;
    }

    private static String looseLabel(String s) {
        return s.replace("・", "").replace("・", "").replace("/", "").replace("-", "").replace(" ", "");
    }

    // ── 工具 ────────────────────────────────────────────────────────────────

    /** {@code {name, value}} 两列的统一转换。名字为空的行直接丢掉 */
    private static List<NameValueVO> toNameValues(List<Map<String, Object>> rows) {
        List<NameValueVO> list = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            String name = str(row.get("name"));
            if (name == null) {
                continue;
            }
            list.add(NameValueVO.of(name, longOf(row.get("value"))));
        }
        return list;
    }

    private static String str(Object value) {
        return value == null ? null : value.toString();
    }

    /** COUNT(*) 的返回类型随驱动而变（Integer / Long / BigDecimal），统一转 long */
    private static long longOf(Object value) {
        return value instanceof Number number ? number.longValue() : 0L;
    }
}
