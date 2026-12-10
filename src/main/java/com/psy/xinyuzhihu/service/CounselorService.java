package com.psy.xinyuzhihu.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.psy.xinyuzhihu.common.BizException;
import com.psy.xinyuzhihu.common.ResultCode;
import com.psy.xinyuzhihu.datascope.Scope;
import com.psy.xinyuzhihu.datascope.ScopeHelper;
import com.psy.xinyuzhihu.entity.AssessmentRecord;
import com.psy.xinyuzhihu.entity.SysStudentInfo;
import com.psy.xinyuzhihu.entity.SysUser;
import com.psy.xinyuzhihu.entity.WarningRecord;
import com.psy.xinyuzhihu.mapper.AssessmentRecordMapper;
import com.psy.xinyuzhihu.mapper.SysStudentInfoMapper;
import com.psy.xinyuzhihu.mapper.SysUserMapper;
import com.psy.xinyuzhihu.mapper.WarningRecordMapper;
import com.psy.xinyuzhihu.security.SecurityUtils;
import com.psy.xinyuzhihu.vo.ClassOverviewVO;
import com.psy.xinyuzhihu.vo.CounselorRecordVO;
import com.psy.xinyuzhihu.vo.CounselorStudentPageVO;
import com.psy.xinyuzhihu.vo.CounselorStudentProfileVO;
import com.psy.xinyuzhihu.vo.CounselorStudentVO;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 辅导员端的班级与学生浏览。
 *
 * <h3>范围从哪来</h3>
 * <p>一律 {@code Scope.of(SecurityUtils.getLoginUser())} —— 学院 + 年级只从登录凭证取，
 * 请求参数只能在其中**收窄**（className 永远是收窄，grade 只在范围没锁死年级时才采纳）。
 * 这是 F12 改 URL 也看不到别的学院数据的依据，见 {@link ScopeHelper}。
 *
 * <h3>为什么班级清单来自学籍库、学生名单来自 sys_user</h3>
 * <p>这两个问题问的不是同一件事：
 * <ul>
 *   <li>"有哪些班" —— 学籍库才是权威名单，且**没有任何人注册的班也算得出来**。
 *       只从 sys_user 派生的话，一个没人注册的班在辅导员眼里会整个消失，
 *       而"这个班一个人都没注册"恰恰是他最该知道的事。</li>
 *   <li>"班里有哪些学生" —— 必须是**账号**。自助注册的学生没有学号，
 *       无法与学籍行一一对应，硬列学籍只会在名单里堆出一批匹配不上的孤儿行。</li>
 * </ul>
 * 两者的落差由卡片上的覆盖率（学籍 N / 已注册 M）显式表达，而不是藏起来。
 */
@Service
public class CounselorService {

    /** 分页上限。一页 100 个学生既没人看得完，也避免一次拉回整张名册 */
    private static final int MAX_PAGE_SIZE = 100;
    private static final int DEFAULT_PAGE_SIZE = 10;

    /**
     * 班级选项/班级总览的护栏，防止学籍库异常时一次吐出全表。
     *
     * <p>⚠️ LIMIT 是 MySQL 写法。原先是 SQL Server 的
     * {@code "OFFSET 0 ROWS FETCH NEXT 2000 ROWS ONLY"} ——
     * MySQL 不支持 FETCH NEXT，照抄会直接语法错误。
     * 注意 {@code .last()} 是把字符串**原样拼**到 SQL 末尾，
     * MyBatis-Plus 不做方言转换，所以这里必须写目标库的语法。
     */
    private static final String CLASS_LIMIT = "LIMIT 2000";

    private final SysUserMapper sysUserMapper;
    private final SysStudentInfoMapper sysStudentInfoMapper;
    private final AssessmentRecordMapper recordMapper;
    private final WarningRecordMapper warningMapper;
    private final AssessmentService assessmentService;

    public CounselorService(SysUserMapper sysUserMapper,
                            SysStudentInfoMapper sysStudentInfoMapper,
                            AssessmentRecordMapper recordMapper,
                            WarningRecordMapper warningMapper,
                            AssessmentService assessmentService) {
        this.sysUserMapper = sysUserMapper;
        this.sysStudentInfoMapper = sysStudentInfoMapper;
        this.recordMapper = recordMapper;
        this.warningMapper = warningMapper;
        this.assessmentService = assessmentService;
    }

    // ── 班级总览 ────────────────────────────────────────────────────────────

    /**
     * 本院（+ 本年级）的班级总览。
     *
     * <p>三次聚合查询，无 N+1：学籍人数 / 已注册人数 / 已测评人数。
     * 三者都按学生**当前的**班级归属统计（assessedCount 走 join，见
     * {@link AssessmentRecordMapper#countAssessedByClass}），
     * 因此卡片上的三个数彼此自洽。
     */
    public List<ClassOverviewVO> classOverview() {
        Scope scope = Scope.of(SecurityUtils.getLoginUser());
        // 手写的 join 统计享受不到 ScopeHelper 的 fail-closed，自己判一次。
        // 范围算不出来时返回空集，而不是"查到了全部"
        if (!ScopeHelper.isResolvable(scope)) {
            return List.of();
        }

        // 已注册人数：按 (学院, 年级, 班级) 三元组分组 —— 只按班级名分会把
        // 不同学院里同名的班合并成一行
        QueryWrapper<SysUser> registeredQuery = new QueryWrapper<SysUser>()
                .select("college", "grade", "class_name AS className", "COUNT(*) AS cnt")
                .eq("role", "student")
                .isNotNull("class_name")
                .groupBy("college", "grade", "class_name");
        ScopeHelper.applyToColumns(registeredQuery, scope);

        Map<String, Long> registered = new LinkedHashMap<>();
        for (Map<String, Object> row : sysUserMapper.selectMaps(registeredQuery)) {
            registered.put(keyOf(row), longOf(row.get("cnt")));
        }

        Map<String, Long> assessed = new LinkedHashMap<>();
        for (Map<String, Object> row : recordMapper.countAssessedByClass(scope.college(), scope.grade())) {
            assessed.put(keyOf(row), longOf(row.get("cnt")));
        }

        QueryWrapper<SysStudentInfo> rosterQuery = new QueryWrapper<SysStudentInfo>()
                .select("college", "grade", "class_name AS className", "MIN(major) AS major",
                        "COUNT(*) AS rosterCount")
                .groupBy("college", "grade", "class_name")
                .orderByAsc("college", "grade", "class_name")
                .last(CLASS_LIMIT);
        ScopeHelper.applyToColumns(rosterQuery, scope);

        List<ClassOverviewVO> overview = new ArrayList<>();
        for (Map<String, Object> row : sysStudentInfoMapper.selectMaps(rosterQuery)) {
            String key = keyOf(row);
            ClassOverviewVO vo = new ClassOverviewVO();
            vo.setCollege(str(row.get("college")));
            vo.setGrade(str(row.get("grade")));
            vo.setClassName(str(row.get("className")));
            vo.setMajor(str(row.get("major")));
            vo.setRosterCount(longOf(row.get("rosterCount")));
            vo.setRegisteredCount(registered.getOrDefault(key, 0L));
            vo.setAssessedCount(assessed.getOrDefault(key, 0L));
            overview.add(vo);
        }
        return overview;
    }

    // ── 学生名单 ────────────────────────────────────────────────────────────

    /**
     * 本院（+ 本年级）的学生名单，分页。
     *
     * @param className 收窄维度。传别的学院的班级名越不过 scope（条件是与的关系），
     *                  结果是空集而不是越权
     * @param grade     收窄维度，**只在 scope 没锁死年级时才生效**，
     *                  见 {@link ScopeHelper#narrowingGrade}
     * @param keyword   匹配姓名 / 手机号 / 学号
     */
    public CounselorStudentPageVO studentPage(String className, String grade, String keyword,
                                              Integer page, Integer size) {
        Scope scope = Scope.of(SecurityUtils.getLoginUser());
        int current = page == null || page < 1 ? 1 : page;
        int pageSize = size == null || size < 1 ? DEFAULT_PAGE_SIZE : Math.min(size, MAX_PAGE_SIZE);

        LambdaQueryWrapper<SysUser> wrapper = Wrappers.<SysUser>lambdaQuery()
                .eq(SysUser::getRole, "student");
        ScopeHelper.applyToUser(wrapper, scope);
        wrapper.eq(StringUtils.hasText(className), SysUser::getClassName, className);

        String narrowGrade = ScopeHelper.narrowingGrade(scope, grade);
        wrapper.eq(narrowGrade != null, SysUser::getGrade, narrowGrade);

        if (StringUtils.hasText(keyword)) {
            String kw = keyword.trim();
            // and(...) 把三个 like 括起来：逻辑删除是直接追加 AND deleted=0，
            // 而 AND 的优先级高于 OR，不括起来条件会悄悄变形
            wrapper.and(w -> w.like(SysUser::getRealName, kw)
                    .or().like(SysUser::getPhone, kw)
                    .or().like(SysUser::getStudentNo, kw));
        }
        /*
         * ⚠️ 分页必须带 ORDER BY —— 但理由与数据库无关。
         *
         * 原先这里的理由是"SQL Server 的 OFFSET/FETCH 必须与 ORDER BY 同现，
         * 缺了就是非法 SQL"。换到 MySQL 后**这个理由不成立了**：
         * MySQL 的 LIMIT 不带 ORDER BY 也合法（分页插件生成的已是 LIMIT）。
         * 但结论仍然要保留，因为它真正的价值在于**分页确定性**：
         * 没有 ORDER BY 时，数据库返回行的顺序是未定义的，
         * 翻页会出现"第 1 页和第 2 页有同一个人"或"某个人整页都不出现"。
         * 这在演示时不一定看得出来，但数据是对的、体验是错的。
         *
         * 排序键带上 id：只按班级/姓名排序时，排序值相同的学生在翻页时同样会
         * 重复或漏掉 —— 而姓名重名很常见，id 不会重复。
         */
        wrapper.orderByAsc(SysUser::getClassName).orderByAsc(SysUser::getId);

        Page<SysUser> result = new Page<>(current, pageSize);
        sysUserMapper.selectPage(result, wrapper);

        List<SysUser> users = result.getRecords();
        List<Long> ids = users.stream().map(SysUser::getId).toList();
        // 一页 ≤100 个 id，两次批查搞定"最近结论"与"工单数"，不做 N+1
        Map<Long, AssessmentService.SessionBrief> briefs = assessmentService.sessionBriefs(ids);
        Map<Long, Long> alerts = alertCountsOf(ids);

        List<CounselorStudentVO> records = users.stream()
                .map(u -> toStudentVO(u, briefs.get(u.getId()),
                        alerts.getOrDefault(u.getId(), 0L), true))
                .toList();
        return CounselorStudentPageVO.of(records, result.getTotal(), current, pageSize);
    }

    // ── 学生档案详情 ─────────────────────────────────────────────────────────

    /**
     * 某个学生的档案：{@code {student, records}}。
     *
     * <p>范围之外返回 **404 而不是 403**：403 等于承认"这个 id 存在，但不在你的范围里"，
     * 那本身就是一条可供枚举的信息。404 对"不存在"和"不归你管"给同一个答案。
     */
    public CounselorStudentProfileVO studentProfile(Long userId) {
        Scope scope = Scope.of(SecurityUtils.getLoginUser());

        SysUser student = sysUserMapper.selectOne(Wrappers.<SysUser>lambdaQuery()
                .eq(SysUser::getId, userId)
                .eq(SysUser::getRole, "student"));
        if (student == null || !scope.covers(student.getCollege(), student.getGrade())) {
            throw new BizException("学生不存在", ResultCode.NOT_FOUND.getCode());
        }

        List<CounselorRecordVO> records = recordMapper.selectList(
                        Wrappers.<AssessmentRecord>lambdaQuery()
                                .eq(AssessmentRecord::getUserId, userId)
                                .orderByDesc(AssessmentRecord::getId))
                .stream().map(CounselorRecordVO::of).toList();

        List<Long> single = List.of(userId);
        Map<Long, AssessmentService.SessionBrief> briefs = assessmentService.sessionBriefs(single);
        // 详情给完整手机号：辅导员要能联系到高危学生。列表才掩码
        CounselorStudentVO vo = toStudentVO(student, briefs.get(userId),
                alertCountsOf(single).getOrDefault(userId, 0L), false);
        return CounselorStudentProfileVO.of(vo, records);
    }

    // ── 工具 ────────────────────────────────────────────────────────────────

    /**
     * 组装名单行。
     *
     * @param maskPhone true 表示掩码（列表用）；详情传 false，给完整号码
     */
    private CounselorStudentVO toStudentVO(SysUser user, AssessmentService.SessionBrief brief,
                                           long alertCount, boolean maskPhone) {
        CounselorStudentVO vo = new CounselorStudentVO();
        vo.setId(user.getId());
        vo.setPhone(maskPhone ? maskPhone(user.getPhone()) : user.getPhone());
        vo.setRealName(user.getRealName());
        vo.setStudentNo(user.getStudentNo());
        vo.setCollege(user.getCollege());
        vo.setMajor(user.getMajor());
        vo.setGrade(user.getGrade());
        vo.setClassName(user.getClassName());
        vo.setAlertCount(alertCount);
        if (brief != null) {
            vo.setHasAssessment(true);
            vo.setLatestRiskLevel(brief.riskLevel() == null ? null : brief.riskLevel().name());
            vo.setLatestAssessmentTime(brief.time());
        }
        return vo;
    }

    /**
     * 每人有多少条预警工单。
     *
     * <p>只在**当前页的 id** 上查，所以 IN 参数不会碰到 SQL Server 的 2100 上限。
     *
     * <p>刻意**不按 college/grade 过滤工单本身**：学生转过班之后，早期工单上的
     * 归属快照还是旧班级，按快照过滤会让这些工单从名单上"消失" ——
     * 而它恰恰是更需要被看到的那类记录。范围已在 sys_user 层收窄，
     * 这里按 user_id 取即可。
     */
    private Map<Long, Long> alertCountsOf(List<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return Map.of();
        }
        List<Map<String, Object>> rows = warningMapper.selectMaps(new QueryWrapper<WarningRecord>()
                .select("user_id AS userId", "COUNT(*) AS cnt")
                .in("user_id", userIds)
                .groupBy("user_id"));
        Map<Long, Long> counts = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            counts.put(longOf(row.get("userId")), longOf(row.get("cnt")));
        }
        return counts;
    }

    /** 三元组拼 key —— 只按班级名做 key 会把不同学院里同名的班合并 */
    private static String keyOf(Map<String, Object> row) {
        return keyOf(str(row.get("college")), str(row.get("grade")), str(row.get("className")));
    }

    private static String keyOf(String college, String grade, String className) {
        return college + "\u0000" + grade + "\u0000" + className;
    }

    private static String str(Object value) {
        return value == null ? null : value.toString();
    }

    /** COUNT(*) 的返回类型随驱动而变（Integer / Long / BigDecimal），统一转 long */
    private static long longOf(Object value) {
        return value instanceof Number number ? number.longValue() : 0L;
    }

    /** 138****0011。太短的串原样返回 —— 那不是手机号，掩码也掩不出信息 */
    private static String maskPhone(String phone) {
        if (phone == null || phone.length() < 7) {
            return phone;
        }
        return phone.substring(0, 3) + "****" + phone.substring(phone.length() - 4);
    }
}
