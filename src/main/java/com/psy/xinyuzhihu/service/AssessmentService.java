package com.psy.xinyuzhihu.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.psy.xinyuzhihu.common.AlertFlow;
import com.psy.xinyuzhihu.common.AppTime;
import com.psy.xinyuzhihu.common.BizException;
import com.psy.xinyuzhihu.common.ResultCode;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.psy.xinyuzhihu.dto.AssessmentStartDTO;
import com.psy.xinyuzhihu.dto.AssessmentSubmitDTO;
import com.psy.xinyuzhihu.entity.AssessmentAnswer;
import com.psy.xinyuzhihu.entity.AssessmentRecord;
import com.psy.xinyuzhihu.entity.AuditLog;
import com.psy.xinyuzhihu.entity.ScaleInfo;
import com.psy.xinyuzhihu.entity.ScaleQuestion;
import com.psy.xinyuzhihu.entity.SysUser;
import com.psy.xinyuzhihu.entity.WarningRecord;
import com.psy.xinyuzhihu.mapper.AssessmentAnswerMapper;
import com.psy.xinyuzhihu.mapper.AssessmentRecordMapper;
import com.psy.xinyuzhihu.mapper.AuditLogMapper;
import com.psy.xinyuzhihu.mapper.ScaleInfoMapper;
import com.psy.xinyuzhihu.mapper.ScaleQuestionMapper;
import com.psy.xinyuzhihu.mapper.SysUserMapper;
import com.psy.xinyuzhihu.mapper.WarningRecordMapper;
import com.psy.xinyuzhihu.scoring.AntiCheatEngine;
import com.psy.xinyuzhihu.scoring.Decision;
import com.psy.xinyuzhihu.scoring.Dimension;
import com.psy.xinyuzhihu.scoring.DimensionDef;
import com.psy.xinyuzhihu.scoring.DimensionScore;
import com.psy.xinyuzhihu.scoring.RiskLevel;
import com.psy.xinyuzhihu.scoring.RadarItem;
import com.psy.xinyuzhihu.scoring.ScaleDef;
import com.psy.xinyuzhihu.scoring.ScaleDefs;
import com.psy.xinyuzhihu.scoring.ScoringAnswer;
import com.psy.xinyuzhihu.scoring.ScoringDetail;
import com.psy.xinyuzhihu.scoring.ScoringEngine;
import com.psy.xinyuzhihu.scoring.ScoreResult;
import com.psy.xinyuzhihu.scoring.ValidityCheck;
import com.psy.xinyuzhihu.security.LoginUser;
import com.psy.xinyuzhihu.security.SecurityUtils;
import com.psy.xinyuzhihu.vo.AssessmentResultVO;
import com.psy.xinyuzhihu.vo.AssessmentReportVO;
import com.psy.xinyuzhihu.vo.AssessmentStartVO;
import com.psy.xinyuzhihu.vo.AssessmentSubmitVO;
import com.psy.xinyuzhihu.vo.HistoryItemVO;
import com.psy.xinyuzhihu.vo.HistoryPageVO;
import com.psy.xinyuzhihu.vo.KnowledgeRecommendVO;
import com.psy.xinyuzhihu.vo.LatestAssessmentVO;
import com.psy.xinyuzhihu.vo.PaperResultVO;
import com.psy.xinyuzhihu.vo.PaperVO;
import com.psy.xinyuzhihu.vo.QuestionVO;
import com.psy.xinyuzhihu.vo.RetestInfoVO;
import com.psy.xinyuzhihu.vo.TrendPointVO;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import lombok.extern.slf4j.Slf4j;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Year;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 三级分级筛查的主流程。
 *
 * <p>── 会话状态放在哪里 ──
 * <p><b>没有内存会话表。</b>一次测评的完整状态就存在 assessment_record 里
 * （session_no + level + paper_code 三元组已经描述了"做到第几级、做了哪些量表"），
 * 答案存在 assessment_answer 里。这样服务重启后，一场进行到一半的筛查仍能续接；
 * 若把状态放进 ConcurrentHashMap，重启就丢，而且多实例部署时会互相看不见。
 *
 * <p>⚠️ 由此带来一个必须说清楚的限制：前端升级时只发 {@code {level}}（不带 sessionId，
 * 见 AssessmentStartDTO 的注释），所以"续接哪一场会话"只能由服务端认领 ——
 * 认领规则是"该用户最近一次会话，且其最高级别正好是 level-1"。
 * 这意味着**同一用户不能同时进行两场筛查**（第二个标签页发起一级会开启新会话，
 * 首个标签页随后的升级会因为找不到匹配的上一级而失败并提示重新开始）。
 * 演示与答辩都是单人单场，接受这个限制；要支持并发得把 sessionId 从前端传上来。
 *
 * <p>── 会话级的风险等级怎么来 ──
 * <p>不能简单取"所有行的最重值"：一级的那一行只是"是否需要继续查"的分流信号，
 * 不是结论。一旦升级，二级结论就取代它。所以规则是"有过二级行就只看二级及以上，
 * 否则看一级"，见 {@link #sessionRiskLevel}。这条规则与提交时的 Decision 结论
 * 逐例等价，因此读接口不需要重放决策过程。
 *
 * <p>── 计分主体是维度，不是量表 ──
 * <p>每道题带一个 13 维之一（见 {@link Dimension}），一个题包（paper_code）只是
 * "一级里某一组题"的物理容器：它决定这一轮抽哪些题、按什么顺序发，但不决定分数。
 * 分数按维度累加，再由 {@link DimensionDef#levelOf} 统一分档，所以一级、二级、
 * 三级拿到的同一个维度分数是可比的 —— 这也是复测曲线和年度报告能画出来的前提。
 *
 * <p>── 每一级都要过效度闸 ──
 * <p>提交时先算时长 / 常识题 / 同源题 / 选项占比（{@link AntiCheatEngine}），
 * 任何一项不过，**本轮不进分**：不写任何 assessment_record 行，直接把
 * {@code invalid=true} 和给学生的说明返回去，学生重新调 /start 即可重测本级。
 * 判定明细落 audit_log（VALIDITY_CHECK），这样"某学生的某次提交被判无效"
 * 是可追溯的，但学生在自己的历史里看不到一条废记录。
 */
@Service
@Slf4j
public class AssessmentService {

    /*
     * 工单初始状态与处置时限已移到 common/AlertFlow —— 看板算"超时"也要用同一个时限，
     * 两处各写一个 24 迟早会漂。这里保留这两个别名只是为了下文读起来短一些。
     */
    private static final String STATUS_PENDING = AlertFlow.PENDING;
    private static final int DEADLINE_HOURS = AlertFlow.DEADLINE_HOURS;

    /** 方案推荐条数（结果页 / 学生首页都用 3） */
    private static final int PLAN_LIMIT = 3;

    /**
     * 卷面状态：本轮在卷面上的题。
     *
     * <p>库里 {@code bank_round} 的 0/1 是**题库**语义（0=主卷、1=备用池）；
     * 下发时不改库，只在内存里把这一轮抽中的题统一标成 1，于是
     * {@link #scoreOne} 的"漏答校验"天然只认卷面上的题 ——
     * 学生没见过的题不会被要求作答，抽中的备用题也不能蒙混过关。
     * 2 预留给将来的轮次区分（例如"复测卷"）。
     */
    private static final int ALTERNATE_BANK_ROUND = 1;

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd");

    /** 趋势折线的日期键格式，与前端 `createTime.slice(0, 10)` 一致 */
    private static final DateTimeFormatter DAY_DASH = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final char[] BASE36 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ".toCharArray();
    private static final SecureRandom RANDOM = new SecureRandom();

    /**
     * 日期边界用的时区，**必须显式指定**。
     *
     * <p>{@code spring.jackson.time-zone} 只管 JSON 序列化，管不到 {@code LocalDate.now()}：
     * 它取的是 JVM 默认时区。JVM 跑在 UTC 时（容器里的默认值），冷却的"第 14 天"
     * 边界会飘 8 小时，表现为有时早一天、有时晚一天地变 —— 而不是稳定地差一天，
     * 所以很难在测试里发现。
     *
     * <p>现在指向 {@link AppTime#ZONE}：辅导员端的几个服务也要用同一个时区，
     * 各写各的字面量时，只有一处漏了带时区是看不出来的。
     */
    private static final ZoneId ZONE = AppTime.ZONE;

    private final ScaleInfoMapper scaleInfoMapper;
    private final ScaleQuestionMapper scaleQuestionMapper;
    private final AssessmentRecordMapper recordMapper;
    private final AssessmentAnswerMapper answerMapper;
    private final WarningRecordMapper warningMapper;
    private final SysUserMapper sysUserMapper;
    private final ScaleService scaleService;
    private final PlanService planService;
    private final KnowledgeMatchService knowledgeMatchService;
    private final ReportService reportService;
    private final AuditLogMapper auditLogMapper;
    private final ObjectMapper objectMapper;

    /** 复测冷却天数；<= 0 表示关闭冷却（见 application.yml 的说明） */
    private final int retestIntervalDays;

    /**
     * 不受复测冷却限制的账号（按 username）。
     *
     * <p>用途只有一个：**回归测试号**。测试要反复走完三级流程，而每走一次都会落库、
     * 把同一个人关进 4 个月冷却里 —— 否则每测一轮就得新建一个学生账号，
     * 生产库里会留下一堆"回归测试1/2/3…"的垃圾数据。
     *
     * <p>⚠️ 刻意做成**按 username 精确匹配的名单**，而不是：
     * <ul>
     *   <li>把 {@code retest-interval-days} 全局调成 0 —— 那等于对所有学生关掉冷却，
     *       演示环境里没人会记得改回来；</li>
     *   <li>用 role 或"学号以 xx 开头"之类的规则 —— 会给真实学生留出后门。</li>
     * </ul>
     * 名单为空时行为与原来完全一致。
     *
     * <p>只影响"能不能再开一场"，**不影响计分、托底、预警**：
     * 测试号照样会生成预警工单，辅导员看板照样能看到。
     */
    private final Set<String> cooldownExemptUsers;

    public AssessmentService(ScaleInfoMapper scaleInfoMapper,
                             ScaleQuestionMapper scaleQuestionMapper,
                             AssessmentRecordMapper recordMapper,
                             AssessmentAnswerMapper answerMapper,
                             WarningRecordMapper warningMapper,
                             SysUserMapper sysUserMapper,
                             ScaleService scaleService,
                             PlanService planService,
                             KnowledgeMatchService knowledgeMatchService,
                             ReportService reportService,
                             AuditLogMapper auditLogMapper,
                             ObjectMapper objectMapper,
                             @Value("${app.assessment.retest-interval-days:120}") int retestIntervalDays,
                             @Value("${app.assessment.cooldown-exempt-users:}") String cooldownExemptUsers) {
        this.scaleInfoMapper = scaleInfoMapper;
        this.scaleQuestionMapper = scaleQuestionMapper;
        this.recordMapper = recordMapper;
        this.answerMapper = answerMapper;
        this.warningMapper = warningMapper;
        this.sysUserMapper = sysUserMapper;
        this.scaleService = scaleService;
        this.planService = planService;
        this.knowledgeMatchService = knowledgeMatchService;
        this.reportService = reportService;
        this.auditLogMapper = auditLogMapper;
        this.objectMapper = objectMapper;
        this.retestIntervalDays = retestIntervalDays;
        this.cooldownExemptUsers = parseExemptUsers(cooldownExemptUsers);
    }

    /**
     * 解析 {@code app.assessment.cooldown-exempt-users}：逗号分隔的 username。
     *
     * <p>空值、空白项都丢掉 —— {@code @Value} 在没有配置时注入的是空串，
     * 直接 {@code split(",")} 会得到一个含一个空字符串的集合，
     * 那会让"名单为空"这个判断失效。忽略大小写，避免运维写错大小写后以为没生效。
     */
    private static Set<String> parseExemptUsers(String raw) {
        if (raw == null || raw.isBlank()) {
            return Set.of();
        }
        Set<String> out = new HashSet<>();
        for (String s : raw.split(",")) {
            String name = s.trim();
            if (!name.isEmpty()) {
                out.add(name.toLowerCase(Locale.ROOT));
            }
        }
        return Set.copyOf(out);
    }

    // ═══════════════════════════ 开始 / 续接 ═══════════════════════════

    /** 开始一级筛查，或续接会话进入下一级 */
    public AssessmentStartVO start(AssessmentStartDTO dto) {
        int level = dto.resolvedLevel();
        requireLevel(level);
        List<String> codes = paperCodes(level);
        LoginUser user = SecurityUtils.getLoginUser();

        String sessionNo;
        boolean retake;
        if (level == 1) {
            /*
             * 冷却只拦"开新会话"这一个动作，不拦"续接"：
             * 学生答完一级中途退出后，必须还能回到这场未完成的会话里继续，
             * 否则会卡在"既不能续答、也不能重来"的死角 —— 那是比刷量表更糟的结果。
             */
            assertRetestAllowed(user.getId());
            sessionNo = newSessionNo();
            // 一级"再测"= 这个人以前完整做过一级。首次全员同一套题，之后起用备用题池。
            retake = hasCompletedLevel(user.getId(), 1, sessionNo);
        } else {
            sessionNo = requireContinuableSession(user.getId(), level);
            retake = hasCompletedLevel(user.getId(), level, sessionNo);
        }

        Map<Dimension, DimensionScore> prior = priorDimensionsOf(sessionNo, user.getId(), level);
        boolean crisis = prior.getOrDefault(Dimension.CRISIS, null) != null
                && prior.get(Dimension.CRISIS).percent() > 0;
        // 防伪题出哪一套，只看"这一级以前完整做过几次"，与计分题用不用备用池是两件事。
        int cheatRound = antiCheatRound(level, completedLevelCount(user.getId(), level, sessionNo));
        PickTrace trace = new PickTrace();
        List<PaperVO> papers = loadPapers(codes, prior, crisis, retake, cheatRound, trace);
        List<QuestionVO> flat = mixQuestions(papers);
        AssessmentStartVO vo = AssessmentStartVO.of(sessionNo, level, papers, flat);
        // personalized 看"这轮到底换没换题"，不看 retake：
        // retake 只说"这人以前做过这一级"，若历史超过 12 个月窗口（或维度都读不出来），
        // 备用题一道也不会换进来，这时说"按你上次结果出题"就是撒谎。
        boolean personalized = trace.usage > 0;
        vo.setStrategy(strategy(trace, flat.size(), retake, personalized));
        return vo;
    }

    /**
     * 本级这一轮该出第几套防伪题。
     *
     * <p>学生第一次测这一级 → 第 0 套；第二次 → 第 1 套；第三次 → 第 2 套；
     * 第四次回到第 0 套。题库里每级备 3 套（{@code gen_dimension_bank.py} 的
     * {@code SENSE_POOL} / {@code CONS_POOL}），所以同一套至少隔 3 次才重现。
     *
     * <p>为什么必须轮换：常识题固定一套时，复测学生**记得答案** ——
     * 第二次看到"太阳从西边升起"不用读题就知道选否，这道防伪题就彻底失效了，
     * 而且失效得很安静（判定仍然是"通过"）。
     *
     * <p>为什么按"测过几次"而不是随机：随机的话同一个人两次做同一级的防伪题
     * 可能还是同一套，也可能上一次的第 0 套和这一次的第 0 套之间只隔了一次。
     * 按次数取模是确定性的 —— 出问题能复现，也不需要额外存状态。
     */
    static int antiCheatRound(int level, int completedTimes) {
        int sets = antiCheatSetCount(level);
        if (sets <= 1 || completedTimes <= 0) {
            return 0;
        }
        return completedTimes % sets;
    }

    /** 该级防伪题备了几套（与题库 SENSE_POOL / CONS_POOL 的长度一致） */
    static int antiCheatSetCount(int level) {
        return level >= 1 && level <= 3 ? ANTI_CHEAT_SETS : 1;
    }

    /**
     * 这个人是否"以前做过这一级"。
     *
     * <p>判断依据是历史里存在该级别的计分行（不走 {@link #decisionOf}）：
     * 一级做过 → 新开的会话启用备用题池；二级/三级做过 → 这一轮也换成备用题。
     * 只算**别的会话**里的行，否则刚开的新会话自己会被算进去。
     */
    private boolean hasCompletedLevel(Long userId, int level, String sessionNo) {
        return completedLevelCount(userId, level, sessionNo) > 0;
    }

    /**
     * 这个人以前（不含当前会话）完整做过这一级的**次数**。
     *
     * <p>比 {@link #hasCompletedLevel} 多出来的那点信息，用来决定防伪题出哪一套：
     * 第 1 次测用第 0 套、第 2 次用第 1 套、第 3 次用第 2 套，第 4 次回到第 0 套。
     * 传 boolean 就丢了"测过几次"，只能永远出同一套 —— 而复测时学生记得常识题的答案，
     * 那道题就白问了。
     *
     * <p>统计口径与 {@code hasCompletedLevel} 完全一致：只算该级别的计分行
     * （排除防伪包），且排除当前会话自己。
     */
    private int completedLevelCount(Long userId, int level, String sessionNo) {
        if (userId == null || level < 1) {
            return 0;
        }
        Long count = recordMapper.selectCount(Wrappers.<AssessmentRecord>lambdaQuery()
                .eq(AssessmentRecord::getUserId, userId)
                .eq(AssessmentRecord::getLevel, level)
                .and(w -> w.isNull(AssessmentRecord::getSessionNo)
                        .or().ne(AssessmentRecord::getSessionNo, sessionNo))
                .apply("(paper_code IS NULL OR (paper_code NOT LIKE '%-SENSE-%' "
                        + "AND paper_code NOT LIKE '%-CONS-%'))"));
        return count == null ? 0 : count.intValue();
    }

    /**
     * 续接某一级时，把"这一场会话里已经测过的维度"带出来（优化10②）。
     *
     * <p>学生做到二级中途退出再回来，前面一级的结论必须还在：
     * 一级抑郁 78% 的人，二级的抑郁题要被抽得更细、危机包要前置。
     * 直接从本场会话已有的行里还原维度百分比；没有历史时返回空表。
     */
    private Map<Dimension, DimensionScore> priorDimensionsOf(String sessionNo, Long userId, int level) {
        if (sessionNo == null) {
            return Map.of();
        }
        List<AssessmentRecord> rows = sessionRecords(sessionNo, userId);
        boolean retake = hasCompletedLevel(userId, level, sessionNo);
        if (rows.isEmpty()) {
            // 本场会话还没有任何一行（一级刚开、或二级刚开还没提交）——
            // 这时"上一次的结果"只能是该用户上一场已经收口的会话。
            // 一级重测、二级首开都走这条路；取不到就是空表，选题退化为全员同题主卷。
            rows = priorSessionRows(userId);
        }
        if (rows.isEmpty()) {
            return Map.of();
        }
        // 只当"上一场的快照"用：取那一场里每个维度的最高百分比，
        // 不去重级别 —— 一级再测时上一场可能做到二级/三级，
        // 若按 "level < 1" 过滤会把整场筛空，备用题就永远抽不出来。
        List<ScoreResult> priors = rows.stream()
                .filter(r -> r.getLevel() != null)
                .map(this::summarise).toList();
        if (priors.isEmpty()) {
            return Map.of();
        }
        log.debug("选题参考历史：会话 {} 共 {} 行（retake={}）", sessionNo, rows.size(), retake);
        return ScoringEngine.evaluateDimensions(percentAnswersOf(priors));
    }

    /**
     * 作为"上一次结果"的历史行。
     *
     * <h3>边界（用户 2026-11-16 明确）</h3>
     * <ul>
     *   <li><b>只看最近 12 个月内的结果</b>：三年前的一次高焦虑不能拿来决定今天问哪几道题
     *       —— 人早就变了，拿旧分数选题等于用一个已经不成立的前提去加权。
     *       超期后返回空表，选题退化为"全员同题主卷"，而不是"随机带偏"。</li>
     *   <li><b>本场会话优先</b>：一级刚测完、正在进二级时，本场会话里已经有一级的结论，
     *       那是比"上一场（可能半年前）"更近的状况，必须先用它（见
     *       {@link #priorDimensionsOf} 第一段的 {@code rows}）。</li>
     * </ul>
     *
     * @return 时间窗内最近一场会话的全部行；没有或已超期时返回空列表
     */
    private List<AssessmentRecord> priorSessionRows(Long userId) {
        List<AssessmentRecord> rows = latestSessionRows(userId);
        if (rows.isEmpty()) {
            return List.of();
        }
        LocalDateTime cutoff = LocalDateTime.now().minusMonths(PRIOR_WINDOW_MONTHS);
        for (AssessmentRecord row : rows) {
            LocalDateTime created = row.getCreateTime();
            if (created == null || created.isBefore(cutoff)) {
                log.debug("选题参考历史已超期（{} 早于 {}），本轮不启用备用题",
                        created, cutoff);
                return List.of();
            }
        }
        return rows;
    }

    /**
     * "上一次结果"的时效窗：超过这个月数就不再作为选题依据。
     *
     * <p>取 12 个月而不是复测周期（4 个月）：复测周期是"该不该再测"的门槛，
     * 而选题只关心"对这个人现在还有多少参考价值"。一年足够覆盖跨学期的起伏，
     * 又不会把大一入学时的适应问题拿来给大四的人加权重。
     */
    private static final int PRIOR_WINDOW_MONTHS = 12;

    /**
     * 历史摘要 → "一维一条"的等效作答，交给 {@link ScoringEngine#evaluateDimensions} 定档。
     *
     * <p>⚠️ 不能复用 {@link #allAnswersOf}：那个方法是为"本轮 + 历史"设计的，
     * 里面用当前作答把同维度历史压掉、还按整场会话取 max 的语义。
     * 这里没有"本轮"，只要把每场会话里<b>每个维度一次</b>拿出来即可。
     * 同一维度跨两行（一级"情绪稳定性"同时出现在 L1-A 与 L1-E）时取较高值 ——
     * 分数越高越需要关注，取高不会把一个真正难过的维度掩盖掉。
     */
    private static List<ScoringAnswer> percentAnswersOf(List<ScoreResult> priors) {
        Map<String, Integer> merged = new LinkedHashMap<>();
        Map<String, Integer> levelOf = new LinkedHashMap<>();
        for (ScoreResult prior : priors) {
            for (Map.Entry<String, Integer> e : prior.dimensionScores().entrySet()) {
                if (e.getKey() == null || e.getValue() == null) {
                    continue;
                }
                merged.merge(e.getKey(), e.getValue(), Math::max);
                levelOf.putIfAbsent(e.getKey(), ScaleDefs.levelOfPaper(prior.paperCode()));
            }
        }
        List<ScoringAnswer> out = new ArrayList<>(merged.size());
        for (Map.Entry<String, Integer> e : merged.entrySet()) {
            Dimension dim = Dimension.ofLabel(e.getKey());
            out.add(ScoringAnswer.fromDimensionPercent(e.getValue(),
                    dim == null ? e.getKey() : dim.label(),
                    levelOf.getOrDefault(e.getKey(), 1)));
        }
        return out;
    }

    /**
     * 认领待续接的会话。
     *
     * <p>两道校验：
     * <ol>
     *   <li>最近一次会话的最高级别正好是 level-1 —— 挡重复提交导致的跳级
     *       （例如一级提交两次后直接进三级）</li>
     *   <li>上一级的结论确实是"需要继续查"（{@link #requirePreviousEscalated}）——
     *       挡"已收口的会话被续接"。当初是 e2e 回归的反向路径用例发现它的：
     *       一级阴性那一版实现里，阴性会话同样是"最高级别 1"，
     *       于是可以直接 POST {level:2} 拿到题目，而这个人被告知"无需进一步筛查"。</li>
     * </ol>
     *
     * <p>⚠️ 第 2 条在 level == 2 时永远是"一级有行且一级结论为阳性"。一级现在确实
     * 有阴性分支（{@link ScoringEngine#level1Positive}）：所有维度都没有到"明显困扰"、
     * 也没有危机条目命中时，一级就收口、不进二级。这既符合"没困扰就别再占用
     * 学生 70 题 + 5 分钟"的直觉，也避免了"人人必做二级"把二级的阳性率稀释掉。
     * 真正被第 2 条拦下的还有 {@code level == 3}（二级阴性或仅中度收口后不得进三级）。
     */
    private String requireContinuableSession(Long userId, int level) {
        Page<AssessmentRecord> page = new Page<>(1, 1);
        // 不需要总数，省一次 count 查询
        page.setSearchCount(false);
        recordMapper.selectPage(page, Wrappers.<AssessmentRecord>lambdaQuery()
                .eq(AssessmentRecord::getUserId, userId)
                .orderByDesc(AssessmentRecord::getId));

        List<AssessmentRecord> records = page.getRecords();
        if (records.isEmpty() || records.get(0).getSessionNo() == null) {
            throw new BizException("未找到可续接的测评会话，请重新开始筛查");
        }

        String sessionNo = records.get(0).getSessionNo();
        List<AssessmentRecord> rows = sessionRecords(sessionNo, userId);
        Integer maxLevel = maxLevel(rows);
        if (maxLevel == null || maxLevel != level - 1) {
            throw new BizException("测评流程状态异常：第 " + (level - 1) + " 级筛查尚未完成，请重新开始");
        }
        requirePreviousEscalated(rows, level);
        return sessionNo;
    }

    /**
     * 生成会话号：{@code XZ + 日期 + 10 位随机 base36}。
     *
     * <p>随机段不是装饰。会话号会作为不透明标识发给前端（也是路由参数 recordId），
     * 而"一级提交时该会话号尚未入库、无法用 user_id 校验归属"，
     * 所以会话号本身必须是**不可猜**的，否则可以抢注别人的会话号。
     */
    private String newSessionNo() {
        StringBuilder sb = new StringBuilder("XZ");
        // 与冷却共用同一个时区：否则跨零点前后会出现"会话号写的是昨天、
        // 冷却算的是今天"这种对不上账的情况（虽然会话号对用户是不透明的）
        sb.append(LocalDate.now(ZONE).format(DAY));
        sb.append('-');
        for (int i = 0; i < 10; i++) {
            sb.append(BASE36[RANDOM.nextInt(BASE36.length)]);
        }
        return sb.toString();
    }

    // ═══════════════════════════ 复测冷却 ═══════════════════════════

    /**
     * 冷却闸门：距上一次**已收口**的会话不足 N 天则拒绝开新的一级会话。
     *
     * <p>三条放行规则，都是有意的：
     * <ol>
     *   <li>{@code interval <= 0} —— 关闭开关。e2e 回归必须以 0 跑：它用一个 token
     *       连做 A~F 六个场景、每个场景都要新开一场一级会话，默认值会让第二个场景自己被拒。</li>
     *   <li>从未测过 —— 新用户不受任何限制（演示账号张明的空状态路径）。</li>
     *   <li>最近一场会话**尚未收口** —— 不限也不被限。理由见 {@link #start} 的注释。</li>
     * </ol>
     *
     * <p>⚠️ 由此产生一个**刻意接受**的放松：答完一级就退出的人永远绕得过冷却。
     * 绕过的代价是把 60 道题重做一遍且拿不到任何结论，而冷却要防的是反复刷量表、
     * 不是防中途退出。同时要注意：一级只对"有困扰"的人放行进入二级，所以
     * **真正会被拦到的只有完整做完二级及以上的人** ——
     * 答辩若被问"这 4 个月到底拦住了谁"，答案就是这句，不要说成"所有测过的人"。
     *
     * <p>间隔取 4 个月（默认 121 天）：短于 2~3 个月会吃到练习效应（同一批题记住了
     * 上一轮的选择），4 个月刚好错开一个学期，学生自己也能感到"上回是期中、这回是期末"。
     *
     * <p>计时起点取该会话**首行的 create_time**：库里没有"会话开始时间"这个概念
     * （/start 一行都不写，assessment_record 只在 /submit 落库），首行即一级提交那一刻。
     */
    private void assertRetestAllowed(Long userId) {
        RetestInfoVO info = retestInfo(userId);
        if (!info.isCanRetest()) {
            throw new BizException("距离上次测评未满 " + info.getIntervalDays() + " 天，请在 "
                    + info.getNextRetestDate() + " 后再开始新的测评");
        }
    }

    /** 当前登录学生的复测冷却状态（只读，给前端做按钮禁用态） */
    public RetestInfoVO retestInfo() {
        return retestInfo(SecurityUtils.getLoginUser().getId());
    }

    /**
     * 该用户是否在冷却豁免名单里（名单按 username 配置，见 {@code cooldownExemptUsers}）。
     *
     * <p>名单为空时**一次数据库查询都不发** —— 这是绝大多数部署的常态。
     *
     * <p>查不到用户时返回 false（保守拒绝），不做"查不到就放行"的处理：
     * 豁免名单是给测试开的后门，任何异常都应该倒向"不放行"那一侧。
     */
    private boolean isCooldownExempt(Long userId) {
        if (cooldownExemptUsers.isEmpty() || userId == null) {
            return false;
        }
        SysUser user = sysUserMapper.selectById(userId);
        if (user == null || user.getUsername() == null) {
            return false;
        }
        return cooldownExemptUsers.contains(user.getUsername().toLowerCase(Locale.ROOT));
    }

    /**
     * 冷却状态的计算本体：闸门与查询接口共用它，因此两者永远不会给出矛盾的答案。
     *
     * <p>不抛异常 —— 它同时服务于"能不能点"和"点了要不要拒"两个场景。
     */
    private RetestInfoVO retestInfo(Long userId) {
        if (retestIntervalDays <= 0) {
            return RetestInfoVO.of(true, null, 0, retestIntervalDays);
        }
        // 回归测试号：不受冷却限制。放在最前面，让"能不能点"和"点了会不会被拒"
        // 两条路径共用同一个出口 —— 两处各写一遍豁免判断是它们矛盾的根源。
        if (isCooldownExempt(userId)) {
            return RetestInfoVO.of(true, null, 0, retestIntervalDays);
        }

        List<AssessmentRecord> rows = latestSessionRows(userId);
        Decision last = rows.isEmpty() ? null : decisionOf(rows);
        // 从未测过、或最近一场还没收口 → 放行
        if (last == null || !last.finished()) {
            return RetestInfoVO.of(true, null, 0, retestIntervalDays);
        }

        LocalDateTime firstSubmit = rows.stream()
                .map(AssessmentRecord::getCreateTime)
                .filter(Objects::nonNull)
                .min(Comparator.naturalOrder())
                .orElse(null);
        if (firstSubmit == null) {
            // create_time 可空。宁可放行，也不要因为一个空时间戳把学生永久锁在冷却里。
            return RetestInfoVO.of(true, null, 0, retestIntervalDays);
        }

        LocalDateTime next = firstSubmit.plusDays(retestIntervalDays);
        LocalDateTime now = LocalDateTime.now(ZONE);
        if (!next.isAfter(now)) {
            return RetestInfoVO.of(true, null, 0, retestIntervalDays);
        }
        // 向上取整：还剩 3 小时也要说"还有 1 天"。显示"还有 0 天"会让人以为现在就能测。
        long remaining = (long) Math.ceil(Duration.between(now, next).toMinutes() / 1440.0);
        return RetestInfoVO.of(false, next.toLocalDate().format(DAY_DASH),
                (int) Math.max(1, remaining), retestIntervalDays);
    }

    /**
     * 重放一场会话的结论 —— 按最高一级还原出提交时的那个 {@link Decision}。
     *
     * <p>刻意复用 {@link #decide} 与 {@link #summarise}，**不另写一套"算不算结束"的判断**：
     * 两套判定一旦有分歧，冷却闸门就会和 /submit 的响应互相矛盾
     * （提交时告诉学生"本次结束"，冷却却认为还没结束，或者反过来），
     * 而这种矛盾只会在特定组合的作答下暴露，极难排查。
     *
     * <p>做法与 {@link #sessionRiskLevel} 同构：只看最高一级的行，更低级别的行作为 priorResults
     * （三级回落需要它）。三级判定的 previousRiskLevel 由 decide 内部从 priorResults 里取二级行算，
     * 所以这里把全部低级别行原样传进去即可。
     */
    private Decision decisionOf(List<AssessmentRecord> rows) {
        Integer max = maxLevel(rows);
        if (max == null) {
            return null;
        }
        List<ScoreResult> atMax = new ArrayList<>();
        List<ScoreResult> prior = new ArrayList<>();
        for (AssessmentRecord row : rows) {
            if (row.getLevel() == null) {
                continue;
            }
            int level = row.getLevel();
            (level == max ? atMax : prior).add(summarise(row));
        }
        return decide(max, prior, atMax);
    }

    /** 某级的全部题包：计分包在前，两个防伪包在后（防伪题统一排在最后，见 orderPapers） */
    private static List<String> paperCodes(int level) {
        List<String> codes = new ArrayList<>(ScaleDefs.papersOfLevel(level));
        codes.add("L" + level + "-SENSE-常识");
        codes.add("L" + level + "-CONS-同源");
        return codes;
    }

    // ═══════════════════════════ 提交 ═══════════════════════════

    /**
     * 提交某一级的全部作答，返回升级 / 收口 / 无效重测 三种指令之一。
     *
     * <p>顺序是刻意的：
     * <ol>
     *   <li>先做会话校验 —— 一个已收口的会话不该因为一次乱提交而多出几行数据</li>
     *   <li>再做计分（纯内存，不落库）—— 这样效度闸判定失败时，库里不会留下半场数据</li>
     *   <li>效度闸通过后才 persist，然后才决定升级/收口</li>
     * </ol>
     * 也就是说"先算分、后落库"，而不是旧实现里的"逐量表算分并立即落库"。
     * 这条顺序是防伪判定能成立的前提：判无效时一行都不能写。
     */
    public AssessmentSubmitVO submit(AssessmentSubmitDTO dto) {
        int level = dto.getLevel();
        requireLevel(level);
        List<String> codes = paperCodes(level);
        LoginUser user = SecurityUtils.getLoginUser();
        String sessionNo = dto.getSessionId().trim();

        // 先取"本级之前"的行：既用于校验，也用于跨级聚合
        List<AssessmentRecord> priorRows = assertSessionAccepts(sessionNo, user.getId(), level);

        Map<String, ScaleInfo> infos = infosOf(codes);
        Map<Integer, List<AssessmentSubmitDTO.AnswerItem>> byScaleId = groupByScaleId(dto.getAnswers());

        // ── 1. 纯内存计分，同时把防伪题的作答从计分题里摘出来 ──
        // 用两轮而不是一轮：第一轮给计分题评分，第二轮才碰防伪包 ——
        // 防伪包必须**在计分之后**处理，否则它的选项会被当成"学生答题习惯"掺进占比统计里，
        // 而这个统计要的恰恰是"只做题的模式"到底有没有出现。
        List<ScoreResult> results = new ArrayList<>(codes.size());
        List<ScoringAnswer> allAnswers = new ArrayList<>();
        for (String code : codes) {
            if (ScaleDefs.isAntiCheatPaper(code)) {
                continue;
            }
            ScaleInfo info = infos.get(code);
            List<AssessmentSubmitDTO.AnswerItem> items =
                    byScaleId.getOrDefault(info.getId(), List.of());
            // 只认卷面上真正发出去的题：本轮抽中的题（主卷或备用题）都在 items 里，
            // 题库里没被抽中的题不要求作答。见 onPaper()。
            List<ScaleQuestion> bank = onPaper(questionsOf(info.getId()), items);
            ScoreResult result = scoreOne(info, bank, items);
            results.add(result);
            allAnswers.addAll(toAnswers(bank, items));
        }

        List<Boolean> senseResults = new ArrayList<>();
        List<Integer> consistencyAnswers = new ArrayList<>();
        List<Integer> scoredChoices = new ArrayList<>();
        for (ScoreResult r : results) {
            for (ScoringDetail d : r.details()) {
                scoredChoices.add(d.rawScore());
            }
        }
        for (String code : codes) {
            if (ScaleDefs.isAntiCheatPaper(code)) {
                ScaleInfo info = infos.get(code);
                collectSenseAnswers(code, byScaleId.getOrDefault(info.getId(), List.of()),
                        senseResults, consistencyAnswers);
            }
        }

        // ── 2. 效度闸 ──
        ValidityCheck validity = AntiCheatEngine.check(level, dto.getElapsedSeconds(),
                senseResults, consistencyAnswers, scoredChoices);
        if (!validity.valid()) {
            auditValidity(user, sessionNo, level, validity);
            AssessmentSubmitVO vo = new AssessmentSubmitVO();
            vo.setSessionId(sessionNo);
            vo.setLevel(level);
            vo.setFinished(false);
            vo.setEscalate(false);
            vo.setInvalid(true);
            vo.setValidityCode(validity.code());
            vo.setReason(validity.userMessage());
            return vo;
        }

        // ── 3. 落库 ──
        for (int i = 0; i < results.size(); i++) {
            ScaleInfo info = infos.get(codes.get(i));
            persist(info, level, results.get(i), questionsOf(info.getId()), user, sessionNo);
        }

        // 本会话至今的全部结果：之前各级用摘要重建，本级用刚算出来的完整结果
        List<ScoreResult> priorResults = priorRows.stream().map(this::summarise).toList();
        List<ScoreResult> allResults = new ArrayList<>(priorResults);
        allResults.addAll(results);

        Decision decision = decide(level, priorResults, results);
        // 维度得分要在**整个会话**上聚合，而不是只看本级：
        // 一级做过的抑郁、二级又做了一遍抑郁，取的是二级那次（更高一级覆盖）
        Map<Dimension, DimensionScore> dims = ScoringEngine.evaluateDimensions(
                allAnswersOf(priorResults, allAnswers));
        boolean anyCrisis = decision.crisis() || anyCrisisHit(allResults);

        if (decision.escalate() && decision.nextLevel() != null) {
            AssessmentSubmitVO vo = new AssessmentSubmitVO();
            vo.setSessionId(sessionNo);
            vo.setLevel(level);
            vo.setFinished(false);
            vo.setEscalate(true);
            vo.setNextLevel(decision.nextLevel());
            vo.setCrisis(decision.crisis());
            vo.setCrisisReason(decision.crisisReason());
            vo.setRiskLevel(nameOf(decision.riskLevel()));
            vo.setMatchRule(decision.matchRule());
            vo.setReason(decision.reason());
            vo.setInterimScores(percentOf(dims));
            // 下一级的题目在 loadPapers 里按本轮维度分布做定向抽题（见 pickOrder）
            // 下一级同样是"再测"：这个人已经做过一级，备用题池启用
            vo.setNextPapers(loadPapers(ScaleDefs.papersOfLevel(decision.nextLevel()), dims, anyCrisis, true));
            return vo;
        }

        // ── 收口 ──
        // 两个字段刻意用**不同的**口径，这不是疏漏：
        //
        //   crisis  —— 会话级、**粘性**：本会话任何一级命中过危机条目就为真，
        //              三级危机访谈全阴不会把它抹掉。理由是它表达"这名学生报告过
        //              自伤意念"，是一个发生过的事实，不能被后续一次阴性评估改写。
        //   riskLevel —— 临床结论：危机条目阳性且三级访谈也为阳才判 CRISIS；
        //              三级全阴说明结构化风险评估**排除了**急性风险，
        //              结论回落到二级的分数档，而危机事实留在 crisis 里。
        boolean crisis = anyCrisis;
        String crisisReason = firstCrisisReason(allResults);

        // 危机优先于分数：当级判定为危机时结论就是 CRISIS
        RiskLevel riskLevel = decision.crisis()
                ? RiskLevel.CRISIS
                : (decision.riskLevel() != null
                        ? decision.riskLevel()
                        : ScoringEngine.sessionRiskLevel(dims, crisis));
        String mainTag = ScoringEngine.deriveMainTag(dims, crisis, user.getGrade());

        // // main_tag 是会话级结论，回写到本次会话的全部行 ——
        // 学生首页/结果页都靠"取到第一个非空 main_tag"来拿标签，
        // 只写最后一行的话，跨级会话里早先那些行仍然查不到标签
        recordMapper.update(null, Wrappers.<AssessmentRecord>lambdaUpdate()
                .eq(AssessmentRecord::getSessionNo, sessionNo)
                .eq(AssessmentRecord::getUserId, user.getId())
                .set(AssessmentRecord::getMainTag, mainTag));

        Long firstRecordId = priorRows.isEmpty()
                ? firstRecordIdOf(sessionNo, user.getId())
                : priorRows.get(0).getId();
        Long warningId = createWarningIfNeeded(riskLevel, decision, priorResults, user,
                firstRecordId, sessionNo);

        List<PaperResultVO> paperResults = new ArrayList<>(allResults.size());
        Map<Long, Integer> reverseByRecord = reverseCounts(
                priorRows.stream().map(AssessmentRecord::getId).toList());
        for (AssessmentRecord row : priorRows) {
            ScoreResult restored = summarise(row);
            paperResults.add(PaperResultVO.of(restored,
                    reverseByRecord.getOrDefault(row.getId(), 0),
                    restored.questionCount()));
        }
        for (ScoreResult result : results) {
            // 本级的明细就在内存里，反向题数与题数都以计分结果为准，不必再查库
            paperResults.add(PaperResultVO.of(result, result.reverseCount(), result.questionCount()));
        }

        AssessmentSubmitVO vo = new AssessmentSubmitVO();
        vo.setSessionId(sessionNo);
        vo.setLevel(level);
        vo.setFinished(true);
        vo.setEscalate(false);
        vo.setCrisis(crisis);
        vo.setCrisisReason(crisisReason);
        vo.setRiskLevel(riskLevel.name());
        vo.setMainTag(mainTag);
        vo.setMatchRule(decision.matchRule());
        vo.setReason(decision.reason());
        // 收口时不再下发 interimScores：它是"中途得分"，收了口的会话已经有
        // paperResults + radar 两份正式结论，再带一份过渡数据只会让前端多一条歧义分支
        // （阴性收口时曾出现"finished=true 却还带着中途分数"的自相矛盾响应）。
        // recordId 就是 sessionNo（字符串）：一次会话的全部量表共用一个，
        // 结果页据此回查，因此天然避开 Long→String 的精度问题
        vo.setRecordId(sessionNo);
        vo.setWarningId(warningId);
        vo.setPaperResults(paperResults);
        vo.setRadar(ScoringEngine.buildRadar(dims));
        return vo;
    }

    /**
     * 把历史各级的维度分并进本轮的作答集合。
     *
     * <p>不加这一步，"取全局百分之几"就会漏掉之前级别测过的维度：
     * 一级测了 6 个维度、二级只测 7 个包里的几个，收口时若只看本轮，
     * 一级那些维度的分数会凭空消失，雷达图从 13 轴塌成 5 轴。
     *
     * <p>历史行只有汇总百分比（库里存了 dimension_scores），所以用
     * {@link ScoringAnswer#fromDimensionPercent} 造一条"等效作答"塞进去 ——
     * 这样跨级覆盖规则（高一级重算）能照常生效。
     */
    private List<ScoringAnswer> allAnswersOf(List<ScoreResult> priorResults, List<ScoringAnswer> current) {
        List<ScoringAnswer> all = new ArrayList<>(priorResults.size() * 4 + current.size());
        all.addAll(current);
        // 本轮已经答过的维度，历史记录不再掺进来：同一维度跨级时只有"本级真正答过的那次"
        // 应该算进分数，历史只是给"本轮没测到的维度"兜底（否则二级再测抑郁时，
        // 一级那条只有百分比、没有明细的摘要会被当成一次作答混进平均值）。
        java.util.Set<String> covered = new java.util.HashSet<>();
        for (ScoringAnswer a : current) {
            covered.add(a.dimension());
        }
        // ⚠️ 同一维度在多张量表里出现过（一级的"情绪稳定性"横跨 L1-A 与 L1-E），
        // 而 dimension_scores 是**按量表各存一份**。逐个量表各塞一条占位作答，
        // 它们会在同一维度里累加，21% + 21% 变成 42%（档位从"无"跳到"明显困扰"）。
        // 所以先按维度合并：取整场会话里该维度的最高值 ——
        // 分数越高越需要关注，取最高不会把一个真正难过的维度掩盖掉。
        Map<String, Integer> merged = new java.util.LinkedHashMap<>();
        Map<String, String> paperOf = new java.util.HashMap<>();
        for (ScoreResult prior : priorResults) {
            for (Map.Entry<String, Integer> e : prior.dimensionScores().entrySet()) {
                Dimension dim = Dimension.ofLabel(e.getKey());
                if (dim == null || covered.contains(dim.label())) {
                    continue;
                }
                String label = dim.label();
                merged.merge(label, e.getValue(), Math::max);
                paperOf.putIfAbsent(label, prior.paperCode());
            }
        }
        for (Map.Entry<String, Integer> e : merged.entrySet()) {
            all.add(ScoringAnswer.fromDimensionPercent(e.getValue(), e.getKey(),
                    ScaleDefs.levelOfPaper(paperOf.get(e.getKey()))));
        }
        return all;
    }

    /**
     * 维度分 → 学生端展示的 {维度名: 困扰度}。
     *
     * <p>{@link DimensionScore#percent()} 现在<strong>已经是困扰度</strong>：
     * 正向维度的题在题库里是 is_reverse=1，答得好 finalScore 就低，
     * 百分比天然"越高越需要关注"，与负向维度同一方向。
     * 所以这里不再翻转，直接下发 —— 曾经在这里再翻一次，
     * 导致自我效能感 100% 被当成"最需要关注"，一级阴性永远升级。
     *
     * <p>与前端 {@code troublePercent}、二级抽题权重用的是同一把尺子。
     */
    private static Map<String, Integer> percentOf(Map<Dimension, DimensionScore> dims) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (DimensionScore d : dims.values()) {
            out.put(d.dimension().label(), d.percent());
        }
        return out;
    }

    /**
     * 把防伪题包的作答拆成三类信号交给 {@link AntiCheatEngine}。
     *
     * <p>三类信号互不相干，所以分开收集而不是打成一个大 List：
     * 常识题只关心对错、同源题只关心"答案种类数"、选项占比需要的是**计分题**
     * 的选项下标。
     *
     * <p>⚠️ 选项占比**不能把防伪题算进去**。常识题的选项只有"是/否"，同源题是
     * 独立的一组措辞，两者和计分题的"完全不符合~完全符合"不是同一把尺子；
     * 混在一起算，一年级 60 道计分题里的 3 道常识题会凭空抬高"是"的占比，
     * 把本来正常的作答判成"一直点同一个选项"。
     *
     * <p>学生没答防伪题时（前端异常）什么都不记：常识题为空时
     * {@link AntiCheatEngine} 会跳过这一项，同源题为空时也会跳过。
     * 宁可放过一次，也不要因为前端少发两个包就把正常学生判成无效。
     */
    private void collectSenseAnswers(String code, List<AssessmentSubmitDTO.AnswerItem> items,
                                     List<Boolean> senseResults,
                                     List<Integer> consistencyAnswers) {
        boolean sense = code.contains("-SENSE-");
        if (items.isEmpty()) {
            log.warn("防伪题包 {} 没有收到作答，本次跳过该项效度判定", code);
            return;
        }
        for (AssessmentSubmitDTO.AnswerItem item : items) {
            if (item.getRawScore() == null) {
                continue;
            }
            int raw = item.getRawScore();
            if (sense) {
                // 常识题的"正确答案"编码为 raw == 1；题目问法由 seed SQL 统一成陈述句
                // （"每个人生活中都要喝水"），所以这里只需要看 1/0
                senseResults.add(raw == 1);
            } else {
                consistencyAnswers.add(raw);
            }
        }
    }

    /**
     * 校验会话可用，并返回**本级之前**的行。
     *
     * <p>一级时行还不存在（会话是 /start 刚生成的），无法用 user_id 校验归属，
     * 因此一级的规则是"该会话号必须尚未被占用" —— 先提交者拥有它。
     * 二级及以后行已存在，改为按 user_id 严格校验归属。
     *
     * <p>⚠️ 二级及以后还要校验"上一级的结论是升级"，与 {@link #requireContinuableSession}
     * 同源。只在 /start 上做这个校验是不够的：/submit 是另一个入口，
     * 一个手工构造的 {level:2} 提交请求会绕过界面直接落二级数据。
     */
    private List<AssessmentRecord> assertSessionAccepts(String sessionNo, Long userId, int level) {
        if (level == 1) {
            Long used = recordMapper.selectCount(Wrappers.<AssessmentRecord>lambdaQuery()
                    .eq(AssessmentRecord::getSessionNo, sessionNo));
            if (used != null && used > 0) {
                throw new BizException("该测评会话已提交过，请勿重复提交");
            }
            return List.of();
        }

        List<AssessmentRecord> priorRows = sessionRecords(sessionNo, userId);
        if (priorRows.isEmpty()) {
            throw new BizException("测评会话不存在或已失效，请重新开始");
        }
        Integer maxLevel = maxLevel(priorRows);
        if (maxLevel == null || maxLevel != level - 1) {
            throw new BizException("测评流程状态异常：第 " + level + " 级之前还有未完成的筛查");
        }
        requirePreviousEscalated(priorRows, level);
        return priorRows;
    }

    /**
     * 上一级的结论必须是"需要继续查"。
     *
     * <p>决策规则不另写一份：调用的就是 /submit 用的同一个 {@link #decide}，
     * 因此"提交时判升级"与"续接时判是否放行"永远不会分歧。
     * 得分/等级从库里的行重建（{@link #summarise}），所以服务重启后依然成立。
     *
     * <p>只可能被 level=2/3 调用，而 decide(1/2, ...) 不使用它的 priorResults 参数，
     * 故这里传空列表；level=3 时上一级是 2，decide(2,...) 同样只看本级结果。
     */
    private void requirePreviousEscalated(List<AssessmentRecord> priorRows, int level) {
        List<ScoreResult> previous = new ArrayList<>();
        for (AssessmentRecord row : priorRows) {
            if (row.getLevel() != null && row.getLevel() == level - 1) {
                previous.add(summarise(row));
            }
        }
        if (previous.isEmpty() || !decide(level - 1, List.of(), previous).escalate()) {
            throw new BizException("第 " + (level - 1) + " 级筛查的结论无需继续，不能进入第 " + level + " 级");
        }
    }

    /** 级别取值域。非法级别是**客户端错误**，不能让它冒成 500「系统繁忙」 */
    private static void requireLevel(int level) {
        if (level < 1 || level > 3) {
            throw new BizException("无效的筛查级别：" + level);
        }
    }

    /**
     * 重放某一级的结论。
     *
     * <p>三级判定要拿二级的维度分做回落基准（三级全阴时不应该被一级的分流信号抬高），
     * 所以这里把 priorResults 也并进去算维度 —— 与 /submit 收口时的口径一致。
     * 一级只看本轮，二级及三级都看"本级之前 + 本级"的全部作答。
     */
    private Decision decide(int level, List<ScoreResult> priorResults, List<ScoreResult> results) {
        List<ScoreResult> all = new ArrayList<>(priorResults);
        all.addAll(results);
        Map<Dimension, DimensionScore> dims = ScoringEngine.evaluateDimensions(
                allAnswersOf(priorResults, fromResults(results)));
        boolean crisis = anyCrisisHit(all);
        if (level == 1) {
            return ScoringEngine.level1Positive(dims, crisis)
                    ? Decision.escalateToLevel2("DIMENSION",
                            "本次筛查检出了需要进一步确认的维度，接下来是一组更细的题，用来把方向看清楚。")
                    : Decision.continueToLevel2(
                            "本次筛查各维度都在正常范围，暂时不用做更长的问卷。"
                                    + "如果过一段时间状态有变化，可以再测一次。");
        }
        if (level == 2) {
            if (crisis) {
                return Decision.crisisToLevel3(firstCrisisReason(all));
            }
            return ScoringEngine.level2NeedsLevel3(dims, false)
                    ? Decision.escalateToLevel3(ScoringEngine.sessionRiskLevel(dims, false))
                    : Decision.level2Negative(ScoringEngine.sessionRiskLevel(dims, false));
        }
        return crisis
                ? Decision.level3Crisis(firstCrisisReason(all))
                : Decision.level3Negative(ScoringEngine.sessionRiskLevel(dims, false));
    }

    /** 本轮结果的逐题明细 → 计分输入（跨级聚合与判定复用同一份口径） */
    private static List<ScoringAnswer> fromResults(List<ScoreResult> results) {
        List<ScoringAnswer> out = new ArrayList<>();
        // 同一维度可能散在多张量表（一级的"情绪稳定性"横跨 L1-A 与 L1-E），
        // 而这里每张量表都各造一条占位作答，它们会在 evaluateDimensions 里累加，
        // 15% + 9% 变成 24% —— 恰好把"无"推成"明显"的边界。
        // 所以占位作答同样要按维度去重，取最高值（分数越高越需要关注）。
        Map<String, Integer> merged = new java.util.LinkedHashMap<>();
        for (ScoreResult r : results) {
            int level = Math.max(1, ScaleDefs.levelOfPaper(r.paperCode()));
            if (r.details().isEmpty()) {
                for (Map.Entry<String, Integer> e : r.dimensionScores().entrySet()) {
                    merged.merge(e.getKey(), e.getValue(), Math::max);
                }
                continue;
            }
            for (ScoringDetail d : r.details()) {
                out.add(new ScoringAnswer(d.questionNo(), d.rawScore(), d.finalScore(),
                        d.reverseScored(), d.dimension(), r.paperCode(), d.isCrisisItem(),
                        d.crisisThreshold()));
            }
        }
        for (Map.Entry<String, Integer> e : merged.entrySet()) {
            Dimension dim = Dimension.ofLabel(e.getKey());
            out.add(ScoringAnswer.fromDimensionPercent(e.getValue(),
                    dim == null ? e.getKey() : dim.label(), 1));
        }
        return out;
    }

    /** 单张量表：校验 + 计分 */
    /**
     * 题库 → 本轮卷面题。
     *
     * <p>题库比卷面大：一个计分包有 10 道主卷 + 若干备用题，每轮只发 10 道。
     * 所以"有没有答完"必须按<b>本轮真正发出去的题号</b>判断，不能按题库判断 ——
     * 否则没见过的备用题会被当成漏答（学生重测时直接被拦住）。
     * 这里以学生提交的题号为准反过来筛题库：抽中的备用题要算分，
     * 没抽中的主卷题不算分，两种情况都对。
     */
    private static List<ScaleQuestion> onPaper(List<ScaleQuestion> bank,
                                               List<AssessmentSubmitDTO.AnswerItem> items) {
        Set<Integer> asked = new HashSet<>();
        for (AssessmentSubmitDTO.AnswerItem item : items) {
            if (item.getQuestionNo() != null) {
                asked.add(item.getQuestionNo());
            }
        }
        List<ScaleQuestion> onPaper = new ArrayList<>(items.size());
        for (ScaleQuestion q : bank) {
            if (asked.contains(q.getQuestionNo())) {
                onPaper.add(q);
            }
        }
        return onPaper;
    }
    private ScoreResult scoreOne(ScaleInfo info, List<ScaleQuestion> bank,
                                 List<AssessmentSubmitDTO.AnswerItem> items) {
        ScaleDef def = ScaleDefs.get(info.getPaperCode());
        if (def == null) {
            throw new BizException("量表 " + info.getPaperCode() + " 缺少计分定义，请联系管理员");
        }

        Map<Integer, Integer> byQuestionNo = new LinkedHashMap<>();
        for (AssessmentSubmitDTO.AnswerItem item : items) {
            if (byQuestionNo.putIfAbsent(item.getQuestionNo(), item.getRawScore()) != null) {
                throw new BizException(def.paperName() + " 第 " + item.getQuestionNo() + " 题重复作答");
            }
        }

        List<ScoringAnswer> answers = new ArrayList<>(bank.size());
        for (ScaleQuestion q : bank) {
            Integer raw = byQuestionNo.get(q.getQuestionNo());
            if (raw == null) {
                // 兜底：正常流程 bank 已经由 onPaper() 过滤成卷面题，
                // 走到这里只可能是前端多报了题号 —— 当作漏答处理，保持原有的严格。
                // 文案与 mock 逐字一致：前端会把它直接显示在答题页顶部
                throw new BizException(def.paperName() + " 尚有题目未作答");
            }
            if (!isSelectable(def, q, raw)) {
                throw new BizException(def.paperName() + " 第 " + q.getQuestionNo() + " 题分值 " + raw
                        + " 不在该题的可选项内");
            }
            answers.add(scoringAnswerOf(q, raw));
        }

        return ScoreResult.of(info.getPaperCode(), def.paperName(), answers);
    }

    /**
     * 一道题的原始作答 → 计分输入。
     *
     * <p>{@code final_score} 在这里就按题库里的反向标记算好：反向题的"最终分"
     * 是 {@code OPTION_MAX - raw}（0~3 制），不是原始分。两项都要落库，
     * 因为结果页要能展示"第 2 题选 1 分、反向计分后 3 分"。
     */
    private static ScoringAnswer scoringAnswerOf(ScaleQuestion q, int raw) {
        boolean reverse = Boolean.TRUE.equals(q.getIsReverse());
        int finalScore = reverse ? ScoringEngine.OPTION_MAX - raw : raw;
        return new ScoringAnswer(q.getQuestionNo(), raw, finalScore, reverse, q.getDimension(),
                q.getPaperCode(), Boolean.TRUE.equals(q.getIsCrisisItem()),
                q.getCrisisThreshold() == null ? 0 : q.getCrisisThreshold());
    }

    /**
     * 该分值是不是这道题真实存在的选项。
     *
     * <p>校验的是**题目自己的选项快照**，而不是题包上声明的 [scoreMin, scoreBase] 区间。
     * 两者在三级危机题上就不一致：题包写的是 0~3，而题库里每题只有 {0,1} 两个选项。
     * 按区间校验会放进一个 3 分，于是"是/否"题被算成 3 分，维度分凭空抬高 ——
     * 而危机判定是"任一条目 > 0 即阳性"，多出来的分不改变结论，
     * 却会在结果页显示成 3 分的假答案。
     *
     * <p>选项解析不出来时（options_json 写坏）退回区间校验：这时宁可宽松也不要
     * 把所有学生挡在提交这一步 —— 坏数据要能在日志里查到，而不是变成一次全站阻塞。
     */
    private boolean isSelectable(ScaleDef def, ScaleQuestion question, int raw) {
        List<Map<String, Object>> options =
                QuestionVO.parseOptions(question.getOptionsJson(), objectMapper);
        if (options.isEmpty()) {
            return raw >= def.scoreMin() && raw <= def.scoreBase();
        }
        for (Map<String, Object> option : options) {
            Object score = option.get("score");
            if (score instanceof Number n && n.intValue() == raw) {
                return true;
            }
        }
        return false;
    }

    /** 本会话（全部级别）是否命中过危机条目 */
    private static boolean anyCrisisHit(List<ScoreResult> results) {
        for (ScoreResult r : results) {
            if (r.crisisHit()) {
                return true;
            }
        }
        return false;
    }

    /**
     * 第一条危机说明。
     *
     * <p>取"第一条"而不是"最后一条"：结果页只展示一句话，
     * 而第一条命中的条目往往就是最先触发响应的那个（例如 PHQ-9 第 9 题），
     * 它比后面三级补做的 C-SSRS 更能说明"当初为什么报警"。
     */
    private static String firstCrisisReason(List<ScoreResult> results) {
        for (ScoreResult r : results) {
            if (r.crisisHit() && r.crisisReason() != null) {
                return r.crisisReason();
            }
        }
        return null;
    }

    /** 落一行测评记录 + 该量表的逐题明细 */
    private void persist(ScaleInfo info, int level, ScoreResult result, List<ScaleQuestion> bank,
                         LoginUser user, String sessionNo) {
        AssessmentRecord record = new AssessmentRecord();
        record.setUserId(user.getId());
        record.setScaleId(info.getId());
        record.setTotalScore(result.rawScore());
        record.setStandardScore(result.standardScore());
        record.setDimensionScores(writeJson(result.dimensionScores()));
        record.setRiskLevel(result.level().name());
        record.setCrisisFlag(result.crisisHit());
        record.setCrisisReason(result.crisisReason());
        record.setSessionNo(sessionNo);
        record.setPaperCode(result.paperCode());
        record.setLevel(level);
        // 归属快照：学生转学院/换班后，历史记录必须保留当时的归属
        record.setCollege(user.getCollege());
        record.setGrade(user.getGrade());
        record.setClassName(user.getClassName());
        recordMapper.insert(record);

        Map<Integer, ScaleQuestion> questionByNo = new LinkedHashMap<>();
        for (ScaleQuestion q : bank) {
            questionByNo.put(q.getQuestionNo(), q);
        }

        for (ScoringDetail detail : result.details()) {
            ScaleQuestion q = questionByNo.get(detail.questionNo());
            AssessmentAnswer answer = new AssessmentAnswer();
            answer.setRecordId(record.getId());
            answer.setQuestionId(q == null ? null : q.getId());
            answer.setQuestionNo(detail.questionNo());
            answer.setDimension(detail.dimension());
            // raw_score 与 final_score 同时入库：这是"反向计分确实生效"的可视化证据，
            // 只存 final_score 就再也无法回溯展示"第 2 题选 1 分、反向计分后 4 分"
            answer.setIsReverse(detail.reverseScored());
            answer.setRawScore(detail.rawScore());
            answer.setFinalScore(detail.finalScore());
            answer.setIsCrisisItem(detail.isCrisisItem());
            answerMapper.insert(answer);
        }
    }

    /**
     * 从库里的一行重建"够用的" ScoreResult。
     *
     * <p>刻意**不重跑逐题计分**，而是复用已落库的维度分/粗分/等级：这些值在写入时
     * 就是 ScoringEngine 算出来的，重算只会引入第二次计算机会与不一致的可能。
     * 目的是让跨级聚合（雷达图、标签、风险合成）拿到之前各级的分数，
     * 而不是重新判定它们 —— 判定已经在提交时做过了。
     *
     * <p>维度分从 dimension_scores 列读回来：这是跨级聚合能还原 13 个维度的关键，
     * 否则回查结果页时雷达图只会剩下最高一级做过的那几个维度。
     *
     * <p>防御：老库（或手工修复的数据）里可能残留不认识的 paper_code。
     * 那种行**整行跳过**而不是抛异常 —— 一次历史数据异常不该让学生的历史页
     * 和首页一起 500。真出现这种情况，queryUnreadable 会把行号记进日志。
     */
    private ScoreResult summarise(AssessmentRecord row) {
        ScaleDef def = ScaleDefs.get(row.getPaperCode());
        int raw = row.getTotalScore() == null ? 0 : row.getTotalScore();
        int standard = row.getStandardScore() == null ? raw : row.getStandardScore();
        RiskLevel level = row.getRiskLevel() == null
                ? RiskLevel.NONE
                : parseRiskLevel(row.getRiskLevel());
        String name = def == null ? String.valueOf(row.getPaperCode()) : def.paperName();
        Map<String, Integer> dims = parseDimensionScores(row.getDimensionScores());
        if (ScaleDefs.isAntiCheatPaper(row.getPaperCode())) {
            // 防伪题包不计分，但库里为它留了一行垃圾数据（total_score=0、维度空），
            // 这行一旦参与 allAnswersOf / 历史聚合，就会变成一个"0 分维度"把
            // 同名维度的占比拉低。整行还原成空，调用方按空结果处理。
            return ScoreResult.restored(row.getPaperCode(), name, raw, standard, level,
                    Boolean.TRUE.equals(row.getCrisisFlag()), row.getCrisisReason(), Map.of());
        }
        return ScoreResult.restored(row.getPaperCode(), name, raw, standard, level,
                Boolean.TRUE.equals(row.getCrisisFlag()), row.getCrisisReason(), dims);
    }

    /** dimension_scores 列（{"抑郁":62,...}）→ Map；解析失败返回空表而不是抛 */
    private Map<String, Integer> parseDimensionScores(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<LinkedHashMap<String, Integer>>() { });
        } catch (Exception e) {
            log.warn("dimension_scores 解析失败，按空处理: {}", e.getMessage());
            return Map.of();
        }
    }

    // ═══════════════════════════ 结果回查 ═══════════════════════════

    /** 一次测评的完整结果（结果页 / 历史回看） */
    public AssessmentResultVO result(String sessionNo) {
        LoginUser user = SecurityUtils.getLoginUser();
        List<AssessmentRecord> rows = sessionRecords(sessionNo, user.getId());
        if (rows.isEmpty()) {
            throw new BizException("测评记录不存在", ResultCode.NOT_FOUND.getCode());
        }

        Map<Long, Integer> reverseByRecord = reverseCounts(
                rows.stream().map(AssessmentRecord::getId).toList());
        List<ScoreResult> summaries = rows.stream().map(this::summarise).toList();

        String mainTag = null;
        int maxLevel = 1;
        for (AssessmentRecord row : rows) {
            if (mainTag == null && row.getMainTag() != null) {
                mainTag = row.getMainTag();
            }
            if (row.getLevel() != null) {
                maxLevel = Math.max(maxLevel, row.getLevel());
            }
        }

        // 与 /submit 收口响应同一口径（会话级粘性危机），两个接口因此不会互相矛盾：
        // 提交时说"有危机"，回查也必须说"有危机"
        AssessmentResultVO vo = new AssessmentResultVO();
        vo.setSessionId(sessionNo);
        vo.setLevel(maxLevel);
        vo.setRiskLevel(sessionRiskLevel(rows).name());
        vo.setCrisis(anyCrisisHit(summaries));
        vo.setCrisisReason(firstCrisisReason(summaries));
        vo.setMainTag(mainTag);
        vo.setCreateTime(rows.get(0).getCreateTime());
        vo.setRadar(buildRadarOf(rows));
        vo.setPaperResults(rows.stream()
                .map(row -> {
                    ScoreResult restored = summarise(row);
                    return PaperResultVO.of(restored,
                            reverseByRecord.getOrDefault(row.getId(), 0),
                            restored.questionCount());
                })
                .toList());
        // ⚠️ 必须传风险等级：低风险走"随机抽通用方案"的分支，不按标签硬凑
        //    （见 PlanService 类注释的修正②）。
        //    不传的话，一个各维度都正常的「适应」标签学生会看到"大一新生适应指南"——
        //    因为他那个标签下只有两条方案，且都是大一专属。
        vo.setPlans(planService.match(mainTag, user.getCollege(), user.getGrade(), PLAN_LIMIT,
                sessionRiskLevel(rows).name()));
        vo.setKnowledge(knowledgeMatchService.recommend(summaries, user.getGrade()));
        return vo;
    }

    /**
     * 生成（或读取缓存）13 维评测解读报告。
     *
     * <p>报告落 {@code audit_log}（action=REPORT，target_id=会话号，detail=完整 JSON）：
     * <ul>
     *   <li>不用新建表 —— 这份报告本来就是一"次"生成动作的产物，与审计日志的语义一致；</li>
     *   <li>学生回看历史报告时直接读这一行，不再重复烧模型额度（一份报告的输入有
     *       13 个维度，重复生成既慢又贵，而且同一份数据两次生成的口径可能不同）。</li>
     * </ul>
     * 解析失败或有新数据时，用 {@code force=true} 重新生成一次。
     */
    public AssessmentReportVO report(String sessionNo, boolean force) {
        LoginUser user = SecurityUtils.getLoginUser();
        List<AssessmentRecord> rows = sessionRecords(sessionNo, user.getId());
        if (rows.isEmpty()) {
            throw new BizException("测评记录不存在", ResultCode.NOT_FOUND.getCode());
        }
        if (!force) {
            AssessmentReportVO cached = readCachedReport(user.getId(), sessionNo);
            if (cached != null) {
                return cached;
            }
        }

        Map<Dimension, DimensionScore> dims = dimensionsOf(rows);
        RiskLevel risk = sessionRiskLevel(rows);
        boolean crisis = anyCrisisHit(summariseAll(rows));
        AssessmentReportVO vo = reportService.generate(sessionNo, dims, risk, crisis, user.getGrade());

        // 只有模型真的产出了内容才缓存：兜底文案是"这次没生成成功"的证据，
        // 缓存它会让下一次打开报告页永远看到那段模板，而不是再试一次模型。
        if ("AI".equals(vo.getSource())) {
            cacheReport(user, sessionNo, risk, crisis, vo);
        }
        return vo;
    }

    /**
     * 会话（多行）→ 维度分表。
     *
     * <p>与雷达图同一口径（维度取最大困扰度），但这里要带档位与状态，
     * 所以必须在 DimensionScore 上还原一次，而不是只拿百分比。
     */
    private Map<Dimension, DimensionScore> dimensionsOf(List<AssessmentRecord> rows) {
        Map<Dimension, Integer> worst = new LinkedHashMap<>();
        for (AssessmentRecord row : rows) {
            for (Map.Entry<String, Integer> e : parseDimensionScores(row.getDimensionScores()).entrySet()) {
                Dimension dim = Dimension.ofLabel(e.getKey());
                if (dim != null) {
                    worst.merge(dim, e.getValue(), Math::max);
                }
            }
        }
        Map<Dimension, DimensionScore> out = new LinkedHashMap<>();
        for (Dimension dim : Dimension.values()) {
            Integer percent = worst.get(dim);
            if (percent != null) {
                out.put(dim, DimensionScore.fromPercent(dim, ScaleDefs.dimensionOf(dim), percent));
            }
        }
        return out;
    }

    private static final String REPORT_ACTION = "REPORT";
    private static final String REPORT_TARGET = "ASSESSMENT_SESSION";

    private AssessmentReportVO readCachedReport(Long userId, String sessionNo) {
        try {
            List<AuditLog> logs = auditLogMapper.selectList(Wrappers.<AuditLog>lambdaQuery()
                    .eq(AuditLog::getUserId, userId)
                    .eq(AuditLog::getAction, REPORT_ACTION)
                    .eq(AuditLog::getTargetType, REPORT_TARGET)
                    .eq(AuditLog::getTargetId, sessionNo)
                    .orderByDesc(AuditLog::getId)
                    .last("LIMIT 1"));
            if (logs.isEmpty()) {
                return null;
            }
            String detail = logs.get(0).getDetail();
            if (detail == null || detail.isBlank()) {
                return null;
            }
            return objectMapper.readValue(detail, AssessmentReportVO.class);
        } catch (Exception e) {
            // 缓存坏掉不能让学生看不到报告：当作没有缓存，重新生成
            log.warn("报告缓存读取失败，改为重新生成。session={}，原因: {}", sessionNo, e.getMessage());
            return null;
        }
    }

    private void cacheReport(LoginUser user, String sessionNo, RiskLevel risk, boolean crisis,
                             AssessmentReportVO vo) {
        try {
            AuditLog logRow = new AuditLog();
            logRow.setUserId(user.getId());
            logRow.setUsername(user.getUsername());
            logRow.setRealName(user.getRealName());
            logRow.setRole(user.getRole());
            logRow.setAction(REPORT_ACTION);
            logRow.setTargetType(REPORT_TARGET);
            logRow.setTargetId(sessionNo);
            logRow.setDetail(objectMapper.writeValueAsString(vo));
            auditLogMapper.insert(logRow);
        } catch (Exception e) {
            // 缓存失败不影响本次响应：报告已经在 vo 里了
            log.warn("报告落库失败，本次结果仍正常返回。session={}，原因: {}", sessionNo, e.getMessage());
        }
    }

    // ═══════════════════════════ 科普内容推荐 ═══════════════════════════

    /**
     * 按指定的一次测评推荐科普内容。
     *
     * <p>归属校验与 {@link #result} 完全一样（会话必须属于当前学生），
     * 因此这里复用 {@code sessionRecords} + {@link #summarise}，不另写一份读取逻辑 ——
     * 两套口径的差异只会在跨级会话上暴露：一次做到三级的会话，若只看最高一级的行，
     * 雷达与维度分就会缺掉二级那几张量表，推荐出来的"主要维度"与报告页显示的不是同一个。
     */
    public KnowledgeRecommendVO knowledgeOf(String sessionNo) {
        LoginUser user = SecurityUtils.getLoginUser();
        List<AssessmentRecord> rows = sessionRecords(sessionNo, user.getId());
        if (rows.isEmpty()) {
            throw new BizException("测评记录不存在", ResultCode.NOT_FOUND.getCode());
        }
        return knowledgeMatchService.recommend(summariseAll(rows), user.getGrade());
    }

    /**
     * 按最近一次测评推荐科普内容（学生首页）。
     *
     * <p>没有测过任何一次时**不报错**：返回"只有年级那一组"的结果。
     * 报错会让首页整块消失，而"大二阶段容易焦虑的事"对一个还没做测评的学生
     * 同样是有用且无害的内容。
     */
    public KnowledgeRecommendVO knowledgeOfLatest() {
        LoginUser user = SecurityUtils.getLoginUser();
        List<AssessmentRecord> rows = latestSessionRows(user.getId());
        List<ScoreResult> summaries = rows.isEmpty() ? List.of() : summariseAll(rows);
        return knowledgeMatchService.recommend(summaries, user.getGrade());
    }

    /**
     * 会话的最终风险等级。
     *
     * <p>规则：有过二级及以上的行，就只看二级及以上；否则看一级。
     *
     * <p>为什么不能统一取"所有行的最重值"：一级只做分流，它检出的"明显困扰"
     * 是"需要进一步查"的信号，不是结论。若把它算进来，一个二级结论为"未见异常"
     * 的学生最终会被记成中风险 —— 而中风险是要进辅导员工作台的，
     * 等于凭空制造了一批假工单。
     */
    private RiskLevel sessionRiskLevel(List<AssessmentRecord> rows) {
        boolean crisis = rows.stream().anyMatch(r -> Boolean.TRUE.equals(r.getCrisisFlag()));
        List<AssessmentRecord> chosen = new ArrayList<>();
        for (AssessmentRecord row : rows) {
            if (row.getLevel() != null && row.getLevel() >= 2) {
                chosen.add(row);
            }
        }
        if (chosen.isEmpty()) {
            chosen = rows;
        }
        Map<Dimension, Integer> worst = new LinkedHashMap<>();
        RiskLevel worstLevel = RiskLevel.NONE;
        for (AssessmentRecord row : chosen) {
            for (Map.Entry<String, Integer> e : parseDimensionScores(row.getDimensionScores()).entrySet()) {
                Dimension dim = Dimension.ofLabel(e.getKey());
                if (dim == null) {
                    continue;
                }
                int percent = e.getValue();
                worst.merge(dim, percent, Math::max);
                DimensionDef def = ScaleDefs.dimensionOf(dim);
                RiskLevel lv = DimensionScore.fromPercent(dim, def, percent).level();
                worstLevel = RiskLevel.worseOf(worstLevel, lv);
            }
        }
        return crisis ? RiskLevel.CRISIS : worstLevel;
    }

    // ═══════════════════════════ 预警工单 ═══════════════════════════

    /**
     * 达到 MEDIUM 及以上时生成工单。
     *
     * <p>阈值取 MEDIUM 而不是只给危机建单：只在危机时建单会让辅导员的看板长期空着，
     * 直到出事才出现第一条记录 —— 那正是筛查要避免的模式。
     * 也不给 NONE/LOW 建单：那会让看板被大量无害记录淹掉，
     * 真正需要跟进的那几条反而找不着。
     *
     * <p>⚠️ 与 mock 的实时提交路径不同（它只在危机时建单）。mock 自己的种子数据
     * 又给全部等级都建了单，两处本来就自相矛盾，这里取二者的合理交集。
     */
    private Long createWarningIfNeeded(RiskLevel riskLevel, Decision decision,
                                       List<ScoreResult> priorResults, LoginUser user,
                                       Long recordId, String sessionNo) {
        if (!riskLevel.atLeast(RiskLevel.MEDIUM)) {
            return null;
        }

        /*
         * ═══ 一次测评会话只允许一条工单 ═══
         *
         * ⚠️ 原来是"每级提交就新建一条"，于是同一次测评会产出 2 条：
         *     二级提交（会话累计 HIGH）→ 新建 1 条
         *     三级提交（会话累计 CRISIS）→ 又新建 1 条
         *   对辅导员来说这是同一件事报了两次，看板上"最近预警"里同一个学生
         *   同一天出现两行、风险等级还不一样 —— 实测被指出"一个学生一天内
         *   怎么会有这么多危机警告"。
         *
         * 正确语义：工单代表"这次测评需要人工关注"，随筛查深入而**升级**，
         * 不是每级新开一张。所谓升级 = 更新风险等级/触发类型/时限，
         * 但**不动 status** —— 辅导员可能已经在跟进/转介了，
         * 覆盖回 pending 会把他的处理进度抹掉。
         *
         * ⚠️ 只升不降：三级却判"没危机"时（CSSRS 阴性）不应把已经标成
         *    CRISIS 的工单降回 HIGH —— 那条危机确实发生过，降级会让
         *    "当初为什么报警"从记录里消失。RiskLevel 的 rank 用来比较。
         */
        WarningRecord existing = findWarningOfSession(user.getId(), sessionNo);
        if (existing != null) {
            RiskLevel oldLevel = parseRiskLevel(existing.getRiskLevel());
            // 只有明确升级时才写库，避免每次提交都产生一次无意义的 update
            if (oldLevel == null || riskLevel.getRank() > oldLevel.getRank()) {
                existing.setRiskLevel(riskLevel.name());
                existing.setTriggerType(triggerTypeOf(decision, priorResults));
                existing.setTriggerDetail(decision.crisis() ? decision.crisisReason() : decision.reason());
                /*
                 * ⚠️ record_id **不更新**，保持指向会话的首行记录。
                 *
                 * 我一开始写的是 existing.setRecordId(recordId)，注释还写着
                 * "授权入口换成最新触发它的那条记录" —— 但传进来的 recordId 就是
                 * firstRecordId（会话首行），所以那行赋值等于把同一个值再写一遍，
                 * 注释却让人以为指向会变。删掉赋值，并把真实语义写清楚：
                 * record_id 的作用是**定位到会话**（点进工单详情能落到这次测评），
                 * 谁触发的升级由 trigger_type / trigger_detail 表达。
                 */
                // 风险升级意味着紧急程度变了，24 小时时限从这一刻重新计
                existing.setDeadline(LocalDateTime.now().plusHours(DEADLINE_HOURS));
                // 披露层级随等级上调；⚠️ 只上调不下调（同"只升不降"的理由）
                if (riskLevel.discloseTier() > (existing.getDiscloseTier() == null
                        ? 0 : existing.getDiscloseTier())) {
                    existing.setDiscloseTier(riskLevel.discloseTier());
                }
                warningMapper.updateById(existing);
            }
            return existing.getId();
        }

        WarningRecord warning = new WarningRecord();
        warning.setUserId(user.getId());
        warning.setRecordId(recordId);
        warning.setRiskLevel(riskLevel.name());
        warning.setStatus(STATUS_PENDING);
        warning.setCollege(user.getCollege());
        warning.setGrade(user.getGrade());
        warning.setClassName(user.getClassName());
        warning.setTriggerType(triggerTypeOf(decision, priorResults));
        warning.setTriggerDetail(decision.crisis() ? decision.crisisReason() : decision.reason());
        warning.setHandlerId(counselorOf(user.getCollege()));
        // 披露层级在生成时固化，不随后续风险等级的人工调整而变（见 RiskLevel.discloseTier）
        warning.setDiscloseTier(riskLevel.discloseTier());
        warning.setDeadline(LocalDateTime.now().plusHours(DEADLINE_HOURS));
        warningMapper.insert(warning);

        // 工单号要用自增 id 才保证唯一，所以先插再回填
        warning.setWarningNo(String.format("RA%d%06d", Year.now().getValue(), warning.getId()));
        warningMapper.updateById(warning);
        return warning.getId();
    }

    /**
     * 找这个测评会话已有的工单（没有则返回 null）。
     *
     * <p>⚠️ 不用 JOIN：MyBatis-Plus 的 {@code QueryWrapper} 生成的 FROM 子句
     * 不带表别名，写 {@code warning_record w JOIN assessment_record r} 这种条件
     * 会落到 {@code Unknown column 'w.id'}（上一轮在标签排行上踩过同一个坑）。
     * 所以分两步：先拿该会话的全部记录 id，再按 {@code record_id IN (...)} 查。
     * 一个会话最多 7 条记录，参数量完全可控。
     */
    private WarningRecord findWarningOfSession(Long userId, String sessionNo) {
        if (sessionNo == null || sessionNo.isBlank()) {
            return null;
        }
        List<Long> recordIds = recordMapper.selectList(
                        Wrappers.<AssessmentRecord>lambdaQuery()
                                .select(AssessmentRecord::getId)
                                .eq(AssessmentRecord::getUserId, userId)
                                .eq(AssessmentRecord::getSessionNo, sessionNo))
                .stream()
                .map(AssessmentRecord::getId)
                .toList();
        if (recordIds.isEmpty()) {
            return null;
        }
        List<WarningRecord> found = warningMapper.selectList(
                Wrappers.<WarningRecord>lambdaQuery()
                        .eq(WarningRecord::getUserId, userId)
                        .in(WarningRecord::getRecordId, recordIds)
                        // 一个会话理论只会有一条；按 id 取最早那条，兼容历史脏数据
                        .orderByAsc(WarningRecord::getId)
                        .last("LIMIT 1"));
        return found.isEmpty() ? null : found.get(0);
    }

    /** 历史数据里 risk_level 可能为空或脏值，解析失败按 null 处理（视为"可以升级"） */
    private static RiskLevel parseRiskLevel(String level) {
        if (level == null || level.isBlank()) {
            return null;
        }
        try {
            return RiskLevel.valueOf(level);
        }
        catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    /**
     * 触发类型：危机条目（二级及以下）→ CRISIS_ITEM；三级危机访谈 → CRISIS_INTERVIEW；
     * 其余按维度分数升级 → SCORE_THRESHOLD。
     *
     * <p>原来的取值 PHQ9_ITEM9 / CSSRS 绑定了老量表编码，新体系里危机题分散在
     * 各个题包（L1_F / L2_G / L3_G）里，所以改成按"有几级"来分，
     * 这样看板上的筛选条件不随题库改版而失效。
     */
    private String triggerTypeOf(Decision decision, List<ScoreResult> priorResults) {
        if (!decision.crisis()) {
            return "SCORE_THRESHOLD";
        }
        boolean fromInterview = decision.matchRule() != null
                && decision.matchRule().startsWith("LEVEL3_");
        return fromInterview ? "CRISIS_INTERVIEW" : "CRISIS_ITEM";
    }

    /** 自动派单给同学院的在职辅导员；找不到就留空（进入公共待办池） */
    private Long counselorOf(String college) {
        if (college == null || college.isBlank()) {
            return null;
        }
        Page<SysUser> page = new Page<>(1, 1);
        page.setSearchCount(false);
        sysUserMapper.selectPage(page, Wrappers.<SysUser>lambdaQuery()
                .eq(SysUser::getRole, "counselor")
                .eq(SysUser::getCollege, college)
                .eq(SysUser::getStatus, 1)
                .orderByAsc(SysUser::getId));
        return page.getRecords().isEmpty() ? null : page.getRecords().get(0).getId();
    }

    // ═══════════════════════════ 趋势 / 雷达 / 历史 ═══════════════════════════

    /**
     * 情绪趋势折线：一天一个点，每张二级量表一个系列。
     *
     * <p>刻意一次取回该用户的**全部**记录再在内存里按日期聚合，没有分页 ——
     * 这不是偷懒：这里的量天然有界（一个学生做过的测评次数，
     * 一次最多 7 行），即使做了 20 次也就一百多行。给"一个人的测评史"加分页
     * 只会让折线图缺掉前端那一段，而不是省下任何有意义的开销。
     *
     * <p>同一天做了两次时**后一次覆盖前一次**（与 mock 一致）。用 MAX 取"最重的一次"
     * 是另一种合理选择，但会让折线在补测后突然跳高，看起来像情绪恶化了，
     * 而其实是同一天的第二次测量更准。
     */
    /**
     * 情绪趋势折线：一天一个点，每个维度一个系列。
     *
     * <p>每个点带全部测过的维度（{@code dims: {"抑郁": 62, ...}}），而不是固定四列。
     * 13 维是可以随题库演进的，把维度名做成 JSON 里的键，前端拿到几条线就画几条线；
     * 换成固定列的话，每加一个维度都得改表、改 VO、改前端三处。
     *
     * <p>刻意一次取回该用户的**全部**记录再在内存里按日期聚合，没有分页 ——
     * 这不是偷懒：这里的量天然有界（一个学生做过的测评次数，
     * 一次最多 8 行），即使做了 20 次也就一百多行。给"一个人的测评史"加分页
     * 只会让折线图缺掉前端那一段，而不是省下任何有意义的开销。
     *
     * <p>同一天做了两次时**后一次覆盖前一次**。用 MAX 取"最重的一次"
     * 是另一种合理选择，但会让折线在补测后突然跳高，看起来像情绪恶化了，
     * 而其实是同一天的第二次测量更准。
     *
     * <p>值为**困扰百分比**（正向维度已翻转成 100-原始分），所以所有系列的
     * 方向一致：线越往上越需要关注。
     */
    public List<TrendPointVO> trend() {
        LoginUser user = SecurityUtils.getLoginUser();
        List<AssessmentRecord> rows = recordMapper.selectList(Wrappers.<AssessmentRecord>lambdaQuery()
                .eq(AssessmentRecord::getUserId, user.getId())
                .orderByAsc(AssessmentRecord::getCreateTime)
                .orderByAsc(AssessmentRecord::getId));

        Map<String, TrendPointVO> byDate = new LinkedHashMap<>();
        for (AssessmentRecord row : rows) {
            if (row.getCreateTime() == null) {
                continue;
            }
            Map<String, Integer> dims = parseDimensionScores(row.getDimensionScores());
            if (dims.isEmpty()) {
                continue;
            }
            String date = row.getCreateTime().format(DAY_DASH);
            TrendPointVO point = byDate.computeIfAbsent(date, d -> {
                TrendPointVO vo = new TrendPointVO();
                vo.setDate(d);
                return vo;
            });
            dims.forEach(point::put);
        }
        return new ArrayList<>(byDate.values());
    }

    /**
     * 最近一次测评的雷达图。
     *
     * <p>没做过测评时返回空数组而不是报错：前端 `v-if="data.radar?.length"` 判空后
     * 会走空状态分支，报错反而会让整页白屏。
     */
    public List<RadarItem> radar() {
        LoginUser user = SecurityUtils.getLoginUser();
        List<AssessmentRecord> rows = latestSessionRows(user.getId());
        return rows.isEmpty() ? List.of() : buildRadarOf(rows);
    }

    /**
     * 一次会话（多行）→ 13 维雷达。
     *
     * <p>只能靠 dimension_scores 列还原：逐题明细 assessment_answer 里虽然有
     * dimension，但逐题重算要回表几百行，而库里的百分比就是写入时算好的。
     * 跨行按"维度取最大困扰度"合并 —— 同一个维度在两级都测过时取更重的那次，
     * 这里不再做"高一级覆盖低一级"的精确复算：那是 /submit 的职责，
     * 回查时只要保证"不低估"即可。
     */
    private List<RadarItem> buildRadarOf(List<AssessmentRecord> rows) {
        Map<Dimension, Integer> worst = new LinkedHashMap<>();
        for (AssessmentRecord row : rows) {
            for (Map.Entry<String, Integer> e : parseDimensionScores(row.getDimensionScores()).entrySet()) {
                Dimension dim = Dimension.ofLabel(e.getKey());
                if (dim == null) {
                    continue;
                }
                // 百分比是"困扰度"（正向维度已在写入时翻转），取最大值即"不低估"
                worst.merge(dim, e.getValue(), Math::max);
            }
        }
        List<RadarItem> out = new ArrayList<>(worst.size());
        for (Dimension dim : Dimension.values()) {
            Integer percent = worst.get(dim);
            if (percent == null) {
                continue;
            }
            out.add(RadarItem.of(DimensionScore.fromPercent(
                    dim, ScaleDefs.dimensionOf(dim), percent)));
        }
        return out;
    }

    /**
     * 历史测评分页：一次测评算一条。
     *
     * <p>两步查询，而不是一条带 GROUP BY 的分页 SQL：
     * <ol>
     *   <li>先取"每个会话一行"的聚合结果（session_no / 首行时间 / 末行 id）。
     *       这份结果的行数 = 学生做过的测评次数，天然很小，
     *       所以直接在这里内存分页；再来一个 COUNT(DISTINCT) + OFFSET/FETCH
     *       只是把同一件事拆到两条 SQL 里，没有变快。</li>
     *   <li>再按当页的会话号一次性取回它们的全部行，用来算会话级风险等级与量表清单。
     *       IN 查询，页大小 10 → 最多 70 行，不会 N+1。</li>
     * </ol>
     *
     * <p>风险等级不能直接用"这些行里最重的那一档"：那会把一级 PHQ-2 的分流信号
     * （PHQ-2 达 3 分时那一行是 LOW）算成会话结论，于是列表显示"低风险"、
     * 点进去详情页却写着"未见异常"，两处自相矛盾。这里统一走
     * {@link #sessionRiskLevel}，与结果页、首页同一个口径。
     */
    public HistoryPageVO history(Integer pageNo, Integer pageSize) {
        LoginUser user = SecurityUtils.getLoginUser();
        int page = pageNo == null || pageNo < 1 ? 1 : pageNo;
        int size = pageSize == null || pageSize < 1 ? 10 : Math.min(pageSize, 100);

        List<Map<String, Object>> groups = recordMapper.selectMaps(
                Wrappers.<AssessmentRecord>query()
                        .select("session_no AS sessionNo",
                                "MIN(id) AS firstId",
                                "MIN(create_time) AS firstTime")
                        .eq("user_id", user.getId())
                        .isNotNull("session_no")
                        .groupBy("session_no")
                        .orderByDesc("MIN(id)"));

        long total = groups.size();
        int from = Math.min((page - 1) * size, groups.size());
        int to = Math.min(from + size, groups.size());
        List<Map<String, Object>> pageGroups = groups.subList(from, to);
        if (pageGroups.isEmpty()) {
            return HistoryPageVO.of(List.of(), total, page, size);
        }

        List<String> sessionNos = new ArrayList<>(pageGroups.size());
        for (Map<String, Object> group : pageGroups) {
            sessionNos.add(String.valueOf(group.get("sessionNo")));
        }

        // 一次取回当页所有会话的行，再按会话号归组 —— 避免"每条历史一次查询"
        Map<String, List<AssessmentRecord>> rowsBySession = new LinkedHashMap<>();
        List<AssessmentRecord> pageRows = recordMapper.selectList(
                Wrappers.<AssessmentRecord>lambdaQuery()
                        .eq(AssessmentRecord::getUserId, user.getId())
                        .in(AssessmentRecord::getSessionNo, sessionNos)
                        .orderByAsc(AssessmentRecord::getLevel)
                        .orderByAsc(AssessmentRecord::getId));
        for (AssessmentRecord row : pageRows) {
            rowsBySession.computeIfAbsent(row.getSessionNo(), k -> new ArrayList<>()).add(row);
        }

        List<HistoryItemVO> records = new ArrayList<>(pageGroups.size());
        for (String sessionNo : sessionNos) {
            List<AssessmentRecord> rows = rowsBySession.getOrDefault(sessionNo, List.of());
            if (rows.isEmpty()) {
                continue;
            }
            HistoryItemVO item = new HistoryItemVO();
            item.setSessionId(sessionNo);
            item.setCreateTime(rows.get(0).getCreateTime());
            item.setScales(rows.stream().map(AssessmentRecord::getPaperCode).toList());
            item.setRiskLevel(sessionRiskLevel(rows).name());
            records.add(item);
        }
        return HistoryPageVO.of(records, total, page, size);
    }

    /**
     * 最近一次测评的摘要 —— 首页聚合与 /assessment/latest 共用。
     *
     * <p>没有测评记录时返回 {@code null}（首页据此走空状态分支），不是抛错。
     *
     * <p>风险等级刻意走 {@link #sessionRiskLevel} 而不是 mock 的"这些行里最重的一档"，
     * 与结果页、历史列表统一：否则会出现首页卡片写着"低风险"、
     * 点进详情却是"未见异常"这种同一次测评两个结论的情况。
     */
    public LatestAssessmentVO latest() {
        LoginUser user = SecurityUtils.getLoginUser();
        List<AssessmentRecord> rows = latestSessionRows(user.getId());
        if (rows.isEmpty()) {
            return null;
        }

        LatestAssessmentVO vo = new LatestAssessmentVO();
        vo.setSessionId(rows.get(0).getSessionNo());
        vo.setCreateTime(rows.get(0).getCreateTime());
        vo.setRiskLevel(sessionRiskLevel(rows).name());
        // crisis 取行上的快照标志：它在提交时写入并**在本会话内保持**，
        // 后期三级危机访谈转阴也不会把它抹掉（见 submit 的危机合并逻辑）
        vo.setCrisis(rows.stream().anyMatch(r -> Boolean.TRUE.equals(r.getCrisisFlag())));

        String mainTag = null;
        for (AssessmentRecord row : rows) {
            if (row.getMainTag() != null) {
                mainTag = row.getMainTag();
                break;
            }
        }
        // 兜底：提交时一定会回写 main_tag，但早期数据可能缺失。
        // 用同一套推导补上，保证首页那句"按主要问题标签「X」匹配方案"不会变成空白。
        if (mainTag == null) {
            mainTag = ScoringEngine.deriveMainTag(
                    ScoringEngine.evaluateDimensions(answersOfSession(rows)),
                    rows.stream().anyMatch(r -> Boolean.TRUE.equals(r.getCrisisFlag())),
                    user.getGrade());
        }
        vo.setMainTag(mainTag);
        return vo;
    }

    /**
     * 把一次会话的全部行还原成"等效逐题作答"，供 {@link ScoringEngine#evaluateDimensions} 使用。
     *
     * <p>只读 dimension_scores 列（维度 → 困扰百分比），不读 assessment_answer：
     * 回查路径不该为了画一张雷达图再去扫几百行明细，而且库里的百分比就是
     * 写入时算好的同一份结论，重算只会引入第二套口径。
     */
    private List<ScoringAnswer> answersOfSession(List<AssessmentRecord> rows) {
        List<ScoringAnswer> all = new ArrayList<>();
        for (AssessmentRecord row : rows) {
            int level = row.getLevel() == null ? 1 : row.getLevel();
            for (Map.Entry<String, Integer> e : parseDimensionScores(row.getDimensionScores()).entrySet()) {
                Dimension dim = Dimension.ofLabel(e.getKey());
                if (dim == null) {
                    continue;
                }
                all.add(ScoringAnswer.fromDimensionPercent(e.getValue(), dim.label(), level));
            }
        }
        return all;
    }

    /** 最近一次会话的全部行（按级别升序）；没有记录时返回空 */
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
        return sessionRecords(page.getRecords().get(0).getSessionNo(), userId);
    }

    private List<ScoreResult> summariseAll(List<AssessmentRecord> rows) {
        return rows.stream().map(this::summarise).toList();
    }

    /**
     * 判无效时留痕。
     *
     * <p>不写 assessment_record（学生会看到一条废记录），改记审计日志：
     * "某学生某次提交被判无效、原因是时长/常识题/占比"这件事必须可追溯 ——
     * 万一有人被误判，答辩时能拿出判定依据；而学生自己那一侧干干净净。
     */
    private void auditValidity(LoginUser user, String sessionNo, int level, ValidityCheck v) {
        try {
            AuditLog logRow = new AuditLog();
            logRow.setUserId(user.getId());
            logRow.setUsername(user.getUsername());
            logRow.setRealName(user.getRealName());
            logRow.setRole(user.getRole());
            logRow.setAction("VALIDITY_CHECK");
            logRow.setTargetType("ASSESSMENT_SESSION");
            logRow.setTargetId(sessionNo);
            logRow.setDetail("第 " + level + " 级：" + v.summary());
            auditLogMapper.insert(logRow);
        } catch (Exception e) {
            // 审计失败不能把"学生重测"这条路堵死
            log.warn("效度判定审计写入失败: {}", e.getMessage());
        }
    }

    // ══════════════════════ 批量聚合（辅导员端）══════════════════════

    /**
     * 一场会话的轻量结论。辅导员名单一页要 10 份，所以不能复用完整的结果 VO ——
     * 那里面还有雷达图与方案推荐，为 10 个人各算一遍方案匹配是纯粹的浪费。
     *
     * @param riskLevel 会话级风险等级（不是行级 —— 见 sessionRiskLevel 里关于一级行的说明）
     * @param time      会话中最后一次提交的时间，即列表上的"最近测评时间"
     * @param crisis    该会话是否出现过危机条目阳性
     */
    public record SessionBrief(RiskLevel riskLevel, LocalDateTime time, boolean crisis) {
    }

    /**
     * 批量取"每个学生最近一场会话的结论"。
     *
     * <p>给辅导员的学生名单用：一页 10 个学生，逐个调 {@link #latest()} 就是 10 倍查询
     * （每人还要再查一次会话行）。这里固定两次查询解决。
     *
     * <p>口径与 {@link #latestSessionRows} 严格一致：**最新 = id 最大**，不是 create_time 最大
     * （该列可空）。两处口径一旦不一致，辅导员看到的"最近一次"和学生自己首页显示的
     * 会不是同一场，而界面上没有任何东西会提示这一点。
     *
     * <p>⚠️ 入参规模有上限：userIds 会展开成 SQL 的 IN 参数，而 SQL Server 单条语句
     * 最多 2100 个参数。**只传当前页的 id 集合**（≤ 一页条数），
     * 不要传"某学院的全部学生"—— 那样会直接抛参数过多的异常。
     */
    public Map<Long, SessionBrief> sessionBriefs(Collection<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return Map.of();
        }

        // 第一步：一次取出这些人所有带会话号的行，按 id 倒序，每人第一条即最新会话的末行
        List<AssessmentRecord> rows = recordMapper.selectList(Wrappers.<AssessmentRecord>lambdaQuery()
                .in(AssessmentRecord::getUserId, userIds)
                .isNotNull(AssessmentRecord::getSessionNo)
                .orderByDesc(AssessmentRecord::getId));
        Map<Long, AssessmentRecord> headByUser = new LinkedHashMap<>();
        for (AssessmentRecord row : rows) {
            // putIfAbsent：已按 id 倒序，第一次出现的必然是这个人最新的那一行
            headByUser.putIfAbsent(row.getUserId(), row);
        }
        if (headByUser.isEmpty()) {
            return Map.of();
        }

        // 第二步：把这些会话整段取回来（一条 IN，不是每人一条）
        List<String> sessionNos = headByUser.values().stream()
                .map(AssessmentRecord::getSessionNo).distinct().toList();
        List<AssessmentRecord> sessionRows = recordMapper.selectList(Wrappers.<AssessmentRecord>lambdaQuery()
                .in(AssessmentRecord::getSessionNo, sessionNos)
                .in(AssessmentRecord::getUserId, userIds)
                .orderByAsc(AssessmentRecord::getLevel)
                .orderByAsc(AssessmentRecord::getId));

        Map<String, List<AssessmentRecord>> bySession = new LinkedHashMap<>();
        for (AssessmentRecord row : sessionRows) {
            bySession.computeIfAbsent(row.getSessionNo(), k -> new ArrayList<>()).add(row);
        }

        Map<Long, SessionBrief> briefs = new LinkedHashMap<>();
        for (Map.Entry<Long, AssessmentRecord> entry : headByUser.entrySet()) {
            AssessmentRecord head = entry.getValue();
            List<AssessmentRecord> current = bySession.getOrDefault(head.getSessionNo(), List.of());
            if (current.isEmpty()) {
                continue;
            }
            briefs.put(entry.getKey(), new SessionBrief(
                    sessionRiskLevel(current),
                    head.getCreateTime(),
                    current.stream().anyMatch(r -> Boolean.TRUE.equals(r.getCrisisFlag()))));
        }
        return briefs;
    }

    // ═══════════════════════════ 查询工具 ═══════════════════════════

    /** 某场会话的全部记录（含归属校验），按级别、id 升序 */
    private List<AssessmentRecord> sessionRecords(String sessionNo, Long userId) {
        return recordMapper.selectList(Wrappers.<AssessmentRecord>lambdaQuery()
                .eq(AssessmentRecord::getSessionNo, sessionNo)
                .eq(AssessmentRecord::getUserId, userId)
                .orderByAsc(AssessmentRecord::getLevel)
                .orderByAsc(AssessmentRecord::getId));
    }

    /** 会话的最高级别；无记录时返回 null */
    private Integer maxLevel(List<AssessmentRecord> rows) {
        Integer max = null;
        for (AssessmentRecord row : rows) {
            if (row.getLevel() != null && (max == null || row.getLevel() > max)) {
                max = row.getLevel();
            }
        }
        return max;
    }

    private Long firstRecordIdOf(String sessionNo, Long userId) {
        List<AssessmentRecord> rows = sessionRecords(sessionNo, userId);
        return rows.isEmpty() ? null : rows.get(0).getId();
    }

    /** 一批记录各自命中的反向计分题数 —— 一次分组统计，不是每条记录一次查询 */
    private Map<Long, Integer> reverseCounts(List<Long> recordIds) {
        if (recordIds.isEmpty()) {
            return Map.of();
        }
        List<Map<String, Object>> rows = answerMapper.selectMaps(Wrappers.<AssessmentAnswer>query()
                .select("record_id AS recordId", "COUNT(*) AS cnt")
                .in("record_id", recordIds)
                .eq("is_reverse", true)
                .groupBy("record_id"));

        Map<Long, Integer> counts = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            Object id = row.get("recordId");
            Object cnt = row.get("cnt");
            if (id instanceof Number n && cnt instanceof Number c) {
                counts.put(n.longValue(), c.intValue());
            }
        }
        return counts;
    }

    /** 按级别加载量表定义与题目（首次测评：不参考历史，纯主卷） */
    private List<PaperVO> loadPapers(List<String> codes) {
        return loadPapers(codes, Map.of(), false, false);
    }

    /**
     * 加载下一级题目，并按"上一轮的维度困扰分布"决定出哪些题、怎么排。
     *
     * <p>题包（paper_code）里的题号固定、内容固定 —— 换题会让不同学生的分数不可比。
     * 能变的是三件事：
     * <ul>
     *   <li><b>包内顺序</b>：同一份题，顺序随机。防的是"记住第 12 题选 B"这种跨轮次的
     *       机械作答，而不影响任何人的分数。</li>
     *   <li><b>包的先后</b>：把上一轮困扰更重的维度所在的包往前排。二级 70 题要答
     *       7~12 分钟（窗口 5~16 分钟），人注意力最好的前三分之一应该落在最需要说清楚的维度上。</li>
     *   <li><b>抽哪 10 题</b>（优化10③）：首次测评这一级用主卷；再次测评时，
     *       上次困扰重的维度优先抽备用题。题量始终是 60/70/80。</li>
     * </ul>
     *
     * @param dims      上一轮（含更早各级）的维度困扰分；空表时退化为"全员同题"
     * @param crisis    是否已命中危机条目；命中时危机包无条件排第一
     * @param retake    true 表示这一级做过至少一次 → 启用备用题池
     */
    private List<PaperVO> loadPapers(List<String> codes,
                                     Map<Dimension, DimensionScore> dims,
                                     boolean crisis,
                                     boolean retake) {
        return loadPapers(codes, dims, crisis, retake, 0);
    }

    /**
     * @param cheatRound 本轮出第几套防伪题（见 {@link #antiCheatRound}）。
     *                   只有防伪包用它；计分题不看这个参数。
     */
    private List<PaperVO> loadPapers(List<String> codes,
                                     Map<Dimension, DimensionScore> dims,
                                     boolean crisis,
                                     boolean retake,
                                     int cheatRound) {
        return loadPapers(codes, dims, crisis, retake, cheatRound, null);
    }

    /**
     * @param trace 本轮选题决策的收集器（可为 null）。收集的结果会变成
     *              {@link AssessmentStartVO.Strategy} 下发给学生。
     */
    private List<PaperVO> loadPapers(List<String> codes,
                                     Map<Dimension, DimensionScore> dims,
                                     boolean crisis,
                                     boolean retake,
                                     int cheatRound,
                                     PickTrace trace) {
        Map<String, ScaleInfo> infos = infosOf(codes);
        List<String> ordered = orderPapers(codes, dims, crisis);
        List<PaperVO> papers = new ArrayList<>(ordered.size());
        for (String code : ordered) {
            ScaleInfo info = infos.get(code);
            List<ScaleQuestion> bank = questionsOf(info.getId());
            if (ScaleDefs.isAntiCheatPaper(code)) {
                // 防伪题不搬运：学生看到的永远是"是/否"或四个并列选项。
                // 它们会被 mixQuestions 插进计分题中间，不再独占一整块。
                //
                // ⚠️ 库里每个防伪包有 3 套题（题号 1~3 / 11~13 / 21~23），
                //    一轮只能下发其中一套 —— 全下发的话学生要多答 6 道题，
                //    而且会把"同一个常识问两遍"答成前后矛盾。
                List<ScaleQuestion> oneSet = pickAntiCheatSet(bank, cheatRound, code);
                for (ScaleQuestion q : oneSet) {
                    q.setBankRound(ALTERNATE_BANK_ROUND);
                }
                if (trace != null) {
                    trace.antiCheatSet(cheatRound);
                }
                List<QuestionVO> vos = oneSet.stream().map(scaleService::toVo).toList();
                papers.add(PaperVO.of(info, new ArrayList<>(vos)));
                continue;
            }
            List<ScaleQuestion> picked = pickQuestions(bank, dims, retake, code, trace);
            // 只在内存里把这批题标成"备用轮次"：库里 bank_round 仍然区分主卷/备用池，
            // 卷面需要的是"这批题本轮是必答的"。students 中间态不允许出现未抽中的题，
            // 否则 submit 会把它们当成"漏答"。这一改动不会回写数据库（不调 update）。
            for (ScaleQuestion q : picked) {
                q.setBankRound(ALTERNATE_BANK_ROUND);
            }
            List<QuestionVO> questions = new ArrayList<>(picked.stream().map(scaleService::toVo).toList());
            Collections.shuffle(questions, RANDOM);
            papers.add(PaperVO.of(info, questions));
        }
        return papers;
    }

    /**
     * 从题库里给这一包抽 10 题（优化10③）。
     *
     * <p>规则：
     * <ol>
     *   <li>首次测评这一级（{@code retake == false}）→ 主卷原样，全员同题；</li>
     * <p>实现上改成了"能用满就先用满测到过的维度"：只要这一维困扰 ≥ 35 就换一道，
     * 不一定先挑最重的那一维 —— 抑郁和焦虑都到了 60 的人，两维各问细一道，
     * 比抑郁问两道、焦虑一道都不问更接近"按上次结果找题"的本意。
     * 每包换掉的题数仍是"主卷题数 - 8"（一级 10 题换 2、三级 6 题的包换 0，不再细拆）。
     *   <li>危机条目一律保留在主卷里（不能因为抽到备用题就把主卷的危机题挤掉，
     *       危机灵敏度优先于"题目新鲜感"）。</li>
     * </ol>
     *
     * <p>⚠️ 抽出来的题数必须正好是主卷题数。多一道会让时长上限判定偏严，
     * 少一道会让"X 尚有题目未作答"的校验失效。
     */
    /**
     * CAT 式动态选题：按"上次困扰到什么程度"决定这一包换几道、换哪几道（优化10③）。
     *
     * <h3>为什么不是"每题都问"</h3>
     * <p>测量学上，一个人对某个维度已经答得很明确（比如抑郁上轮 90 分），再问十道同一件事
     * 只增加答题负担、不增加信息量；而在"说不清"的区间（40~70）多问一道，信息增益最大。
     * 所以题量固定 60/70/80 不变，变的是这 80 道里"哪些维度问得更细"。
     *
     * <h3>换几道（按困扰度分三档）</h3>
     * <ul>
     *   <li>{@code pct >= 70}（明显）：本维度换 <b>3 道</b>；</li>
     *   <li>{@code 40 <= pct < 70}（轻度~中度）：换 <b>2 道</b>；</li>
     *   <li>{@code pct < 40}（状态良好）：只换 <b>1 道</b>；</li>
     *   <li>完全没测过该维度：换 <b>0 道</b>，留在主卷 —— 不能凭空给它加权。</li>
     * </ul>
     * <p>全包合计夹在 {@code [2, 主卷题数 - 5]}：至少 2 道（否则"再测换题"形同虚设），
     * 至多留 5 道主卷题作锚（跨轮次还要能比）。同时不超过备用池里的题数。
     *
     * <h3>换哪几道</h3>
     * <p>按上面档位算出每个维度该换几道，依次从备用池里按"同维度优先、不重复维度用尽后再补"
     * 取题，再逐条对应地把主卷里<b>同维度</b>的某一题换掉。
     * ⚠️ 同维度对应是硬约束：{@code dimension_scores} 存的是"本包内该维度百分比"
     * （分母 = 本包该维度题数 × 3），跨维度换题会让比例失真、分数不可比。
     *
     * <h3>不换的</h3>
     * <ul>
     *   <li>首测（{@code retake == false}）→ 主卷原样，全员同题，保证同级可比；</li>
     *   <li>危机条目永远留在卷面（危机灵敏度优先于"题目新鲜感"）。</li>
     * </ul>
     *
     * <p>⚠️ 返回的题数必须正好等于主卷题数。多一道会让时长上限判定偏严，
     * 少一道会让"X 尚有题目未作答"的校验失效。
     */
    private List<ScaleQuestion> pickQuestions(List<ScaleQuestion> bank,
                                              Map<Dimension, DimensionScore> dims,
                                              boolean retake,
                                              String paperCode) {
        return pickQuestions(bank, dims, retake, paperCode, null);
    }

    /**
     * 同上，并把这轮的换题决策收集到 {@code trace}（可为 null）。
     *
     * <p>收集的东西只有三样：这个维度让系统加权的困扰度、这一包给它换了几道。
     * 它们最终会拼成学生看得懂的"为什么这一轮多问了你焦虑" —— 而不是给他看算法参数。
     */
    private List<ScaleQuestion> pickQuestions(List<ScaleQuestion> bank,
                                              Map<Dimension, DimensionScore> dims,
                                              boolean retake,
                                              String paperCode,
                                              PickTrace trace) {
        List<ScaleQuestion> main = new ArrayList<>();
        List<ScaleQuestion> extra = new ArrayList<>();
        for (ScaleQuestion q : bank) {
            if (q.getBankRound() != null && q.getBankRound() == 1) {
                extra.add(q);
            } else {
                main.add(q);
            }
        }
        if (main.isEmpty() || !retake || extra.isEmpty()) {
            if (trace != null) {
                trace.paper(paperCode, main.size());
            }
            return main;
        }

        // 每个维度这一包该换几道
        Map<String, Integer> plan = new LinkedHashMap<>();
        List<Map.Entry<String, Integer>> ranked = new ArrayList<>();
        for (ScaleQuestion q : extra) {
            String dim = q.getDimension();
            if (dim == null || plan.containsKey(dim)) {
                continue;
            }
            plan.put(dim, 0);
            Integer pct = knownTroubleOf(dim, dims);
            if (pct == null) {
                continue; // 从没测过这一维：不加权，留在主卷
            }
            ranked.add(Map.entry(dim, pct));
        }
        if (plan.isEmpty()) {
            if (trace != null) {
                trace.paper(paperCode, main.size());
            }
            return main;
        }
        // 困扰重的维度先分配额度（并列时按维度名排，保证同一个人两次抽题顺序稳定）
        ranked.sort(Comparator.comparingInt((Map.Entry<String, Integer> e) -> -e.getValue())
                .thenComparing(Map.Entry::getKey));

        int minSwap = Math.min(2, extra.size());
        int maxSwap = Math.min(extra.size(), Math.max(0, main.size() - ANCHOR_MIN));
        int target = Math.max(minSwap, Math.min(maxSwap, swapNeeded(ranked, maxSwap)));

        // 按额度取备用题：第一轮各维度按额度取，第二轮把没取满的名额继续往前推
        Map<String, Integer> quota = new LinkedHashMap<>();
        int left = target;
        for (Map.Entry<String, Integer> e : ranked) {
            if (left <= 0) {
                break;
            }
            int want = Math.min(e.getValue() == null ? 1 : swapQuota(e.getValue()), left);
            quota.put(e.getKey(), want);
            left -= want;
        }
        List<ScaleQuestion> picked = new ArrayList<>(main);
        Set<Integer> dropped = new HashSet<>();
        // 维度 → 这一包实际为它换了几道（用来给学生解释"为什么这轮多问了焦虑"）。
        // 必须在这里逐次累加：quota 是"计划额度"，循环里会被减到 0，
        // 事后读 quota 只会全读到 0 —— 曾经因此把 19 道换题记成"一道没换"。
        Map<String, Integer> swappedByDim = new LinkedHashMap<>();
        int used = 0;
        for (int pass = 0; pass < 3 && used < target; pass++) {
            for (Map.Entry<String, Integer> e : quota.entrySet()) {
                if (used >= target || e.getValue() <= 0) {
                    continue;
                }
                ScaleQuestion fresh = takeFresh(extra, picked, e.getKey());
                if (fresh == null) {
                    continue;
                }
                ScaleQuestion victim = null;
                for (ScaleQuestion m : picked) {
                    if (!dropped.contains(m.getId())
                            && Objects.equals(m.getDimension(), e.getKey())
                            && !Boolean.TRUE.equals(m.getIsCrisisItem())) {
                        victim = m;
                        break;
                    }
                }
                if (victim == null) {
                    continue;
                }
                dropped.add(victim.getId());
                picked.remove(victim);
                picked.add(fresh);
                used++;
                swappedByDim.merge(e.getKey(), 1, Integer::sum);
                e.setValue(e.getValue() - 1);
            }
        }
        log.debug("CAT 抽题 {}：主卷 {} 题、备用池 {} 题、计划换入 {} 题、实际换入 {} 题",
                paperCode, main.size(), extra.size(), target, used);
        if (trace != null) {
            trace.paper(paperCode, main.size());
            for (Map.Entry<String, Integer> e : swappedByDim.entrySet()) {
                Integer pct = knownTroubleOf(e.getKey(), dims);
                if (pct != null) {
                    trace.swap(e.getKey(), pct, e.getValue());
                }
            }
            trace.addUsage(used);
        }
        return picked;
    }

    /** 主卷里至少留几道锚题（跨轮次可比性的下限） */
    private static final int ANCHOR_MIN = 5;

    /**
     * 一轮出卷的决策记录。
     *
     * <p>存在的唯一理由是"让学生看得见为什么"：选题算法必须确定性（否则同一份成绩
     * 换个时间跑两次出的卷子不一样，分数就没法跨人比较），但确定性不等于不可解释 ——
     * 这一圈只记三样东西，够拼出一句人话：哪个维度被看重了、它上轮多少分、
     * 这一包为它多问了几道。
     *
     * <p>不记"哪道题被换了哪道题"：那是实现细节，对学生没有意义，
     * 记下来反而会在日志和响应里暴露题号编排。
     */
    private static final class PickTrace {

        /** 维度 → 上轮困扰度（同一维度在多包里出现时保留第一次的值）。 */
        private final Map<String, Integer> trouble = new LinkedHashMap<>();

        /** 维度 → 本轮实际为它换入的题数（= 它被加权的程度）。 */
        private final Map<String, Integer> swapped = new LinkedHashMap<>();

        /** 本轮总题数（计分题，不含防伪题）。 */
        private int total;

        /** 本轮换入的备用题总数。 */
        private int usage;

        /** 这一轮用第几套防伪题（-1 表示本级没有防伪题）。 */
        private int antiCheatSet = -1;

        void paper(String code, int questionCount) {
            total += questionCount;
        }

        void swap(String dimension, int pct, int used) {
            if (used <= 0) {
                return;
            }
            trouble.putIfAbsent(dimension, pct);
            swapped.merge(dimension, used, Integer::sum);
        }

        void addUsage(int n) {
            usage += n;
        }

        void antiCheatSet(int round) {
            antiCheatSet = Math.max(antiCheatSet, round);
        }
    }

    /**
     * 把决策记录拼成给学生看的策略说明。
     *
     * <p>语气上刻意不写"AI 为你定制"：这套题是规则算出来的，说成智能推荐反而失真。
     * 三条信息按重要性排：① 这轮为谁多问了 → ② 依据是你自己上一次的作答（不是猜的）
     * → ③ 题量没变、分数口径没变。
     */
    static AssessmentStartVO.Strategy strategy(PickTrace trace, int totalWithCheat,
                                              boolean retake, boolean personalized) {
        List<String> reasons = new ArrayList<>();
        if (trace == null) {
            return AssessmentStartVO.Strategy.of(
                    "这一轮是标准卷面。", reasons, 0, totalWithCheat, 0, false);
        }

        // 按"换入题数"降序、同数按困扰度降序，取前三个维度说
        List<Map.Entry<String, Integer>> ranked = new ArrayList<>(trace.swapped.entrySet());
        ranked.sort(Comparator
                .comparingInt((Map.Entry<String, Integer> e) -> -e.getValue())
                .thenComparingInt(e -> -trace.trouble.getOrDefault(e.getKey(), 0)));

        String headline;
        if (!personalized || ranked.isEmpty()) {
            headline = "这一轮是" + (retake ? "标准卷面" : "标准首测卷面")
                    + "：所有人抽到的题一样，方便横向比较。";
            reasons.add("首次测这一级时不出备用题 —— 同一批题、同一把尺子，你的分数才和别人可比。");
        } else {
            StringBuilder who = new StringBuilder();
            for (int i = 0; i < Math.min(3, ranked.size()); i++) {
                if (i > 0) {
                    who.append("、");
                }
                who.append(ranked.get(i).getKey());
            }
            headline = "这一轮按你上次的结果，重点问了" + who + "。";
            reasons.add("依据是你上一次的作答：困扰度高的维度换成更细的问法，困扰度低的换成新的问法。");
            for (int i = 0; i < Math.min(3, ranked.size()); i++) {
                Map.Entry<String, Integer> e = ranked.get(i);
                int pct = trace.trouble.getOrDefault(e.getKey(), 0);
                // "状态不错"和"多问 3 道"放在一起会自相矛盾，所以按档位把话说完：
                // 低困扰的换题理由是"换个新鲜问法"（防记忆），不是"你这里有问题"。
                String why;
                if (pct >= 55) {
                    why = "这一级里为它多问 " + e.getValue() + " 道更细的题。";
                } else if (pct >= 40) {
                    why = "这一级里换了 " + e.getValue() + " 道去问得更具体一点。";
                } else {
                    why = "这一级里换了 " + e.getValue() + " 道新的问法，免得同一句话反复答。";
                }
                reasons.add(e.getKey() + "上轮 " + pct + "%（" + bandOf(pct) + "），" + why);
            }
            reasons.add("换的只是备选题目：题量、" + "计分方式、分档线都和平时一样，跨轮次的分数依然可比。");
        }
        if (trace.swapped.isEmpty() && retake) {
            reasons.add("你之前的记录已经超过一年，这轮按标准卷面出题。");
        }
        reasons.add("卷里有几道常识题和重复表述题，用来确认题目确实被读过；它们不计分，也不会连续出现在结尾。");
        if (trace.antiCheatSet > 0) {
            // 只说"每次换"，不报套号：报出"第 2 套"等于告诉学生这套题见过，
            // 反而会让记得答案的人更有恃无恐。换没换由服务端保证，学生不需要知道编号。
            reasons.add("每次再做这一级，核对题也会换成另一套 —— 不是同一道题反复问。");
        }
        int totalSwap = trace.usage;
        return AssessmentStartVO.Strategy.of(headline, reasons, totalSwap, totalWithCheat,
                trace.antiCheatSet < 0 ? 0 : trace.antiCheatSet + 1, personalized && !ranked.isEmpty());
    }

    /**
     * 困扰度 → 一句给学生看的档位说法。
     *
     * <p>用词刻意不说"严重"：35 分的人被系统叫"中度"，容易被当成诊断，
     * 而这份说明只是解释"为什么这轮多问了你几道题"。
     */
    static String bandOf(int pct) {
        if (pct >= 70) {
            return "比较明显";
        }
        if (pct >= 40) {
            return "有一点";
        }
        return "状态不错";
    }

    /** 每级防伪题备了几套（题库 SENSE_POOL / CONS_POOL 的长度） */
    private static final int ANTI_CHEAT_SETS = 3;

    /**
     * 从某个防伪包的全部题里取出"第 round 套"那 3 道。
     *
     * <p>题号编码了套号：第 0 套 1~3、第 1 套 11~13、第 2 套 21~23
     * （{@code gen_dimension_bank.py} 里按 {@code set_no * 10 + i + 1} 生成）。
     * 这里按题号区间切，而不是读 {@code bank_round}：老数据里防伪题的 bank_round
     * 可能还是 0，题号则是稳定的。
     *
     * <p>找不到对应套时退回第 0 套（题号最小的 3 道），再不行返回原题 ——
     * 宁可多答几道，也不能让一轮测评没有防伪题。
     */
    private static List<ScaleQuestion> pickAntiCheatSet(List<ScaleQuestion> bank, int round, String code) {
        if (bank == null || bank.isEmpty()) {
            return bank;
        }
        int sets = antiCheatSetCount(levelOfPaper(code));
        int want = Math.floorMod(round, Math.max(1, sets));
        int lo = want * 10 + 1;
        int hi = want * 10 + 10;
        List<ScaleQuestion> hit = new ArrayList<>();
        for (ScaleQuestion q : bank) {
            Integer no = q.getQuestionNo();
            if (no != null && no >= lo && no < hi) {
                hit.add(q);
            }
        }
        if (!hit.isEmpty()) {
            return hit;
        }
        // 兜底：按题号排序取最小的一组
        List<ScaleQuestion> sorted = new ArrayList<>(bank);
        sorted.sort(Comparator.comparing(q -> q.getQuestionNo() == null ? 0 : q.getQuestionNo()));
        return sorted.subList(0, Math.min(3, sorted.size()));
    }

    /** 从 "L1-SENSE-常识" 这样的包代码里取出级别 */
    private static int levelOfPaper(String code) {
        if (code == null || code.length() < 2 || code.charAt(0) != 'L') {
            return 0;
        }
        char c = code.charAt(1);
        return c >= '1' && c <= '3' ? c - '0' : 0;
    }

    /**
     * 困扰度 → 该维度在这一包换几道。
     *
     * <p>70 及以上已经说得很清楚了，多问一道只会更累，给 3 道是为"复测要能反映变化"；
     * 40~69 是"说不清"的区间，信息增益最大，给 2 道；
     * 40 以下状态良好，给 1 道保持新鲜感即可。
     */
    private static int swapQuota(int pct) {
        if (pct >= 70) {
            return 3;
        }
        return pct >= 40 ? 2 : 1;
    }

    /**
     * 把"各维度想要的额度"压到上限 maxSwap 以内。
     *
     * <p>额度之和常常超过备用池容量（10 题的包最多换 5 道，而三个维度各要 2 道就是 6 道），
     * 这里按"困扰重的先拿"逐轮减一，直到总量不超过上限 —— 等价于按困扰度排队分配。
     */
    private static int swapNeeded(List<Map.Entry<String, Integer>> ranked, int maxSwap) {
        int[] q = new int[ranked.size()];
        for (int i = 0; i < ranked.size(); i++) {
            q[i] = ranked.get(i).getValue() == null ? 0 : swapQuota(ranked.get(i).getValue());
        }
        int total = 0;
        for (int v : q) {
            total += v;
        }
        while (total > maxSwap) {
            for (int i = q.length - 1; i >= 0 && total > maxSwap; i--) {
                if (q[i] > 0) {
                    q[i]--;
                    total--;
                }
            }
        }
        return total;
    }

    /** 从备用池里取一道该维度、且这轮还没入选的题；取不到返回 null */
    private static ScaleQuestion takeFresh(List<ScaleQuestion> extra,
                                           List<ScaleQuestion> picked,
                                           String dimension) {
        for (ScaleQuestion q : extra) {
            if (!Objects.equals(q.getDimension(), dimension)) {
                continue;
            }
            boolean exists = picked.stream().anyMatch(m -> Objects.equals(m.getId(), q.getId()));
            if (!exists) {
                return q;
            }
        }
        return null;
    }

    /**
     * 该维度上次的困扰度；这一包涉及但历史里没有这个维度时返回 null。
     *
     * <p>与 {@link #troubleOf} 的差别只在返回值：{@code null} 表示"没测过"，
     * 而 {@code 0} 会被当成"状态良好、给 1 道"，两者在选题上含义不同。
     */
    private static Integer knownTroubleOf(String dimensionLabel, Map<Dimension, DimensionScore> dims) {
        Dimension dim = Dimension.ofLabel(dimensionLabel);
        if (dim == null) {
            return null;
        }
        DimensionScore score = dims.get(dim);
        return score == null ? null : score.percent();
    }

    private static int troubleOf(String dimensionLabel, Map<Dimension, DimensionScore> dims) {
        Dimension dim = Dimension.ofLabel(dimensionLabel);
        if (dim == null) {
            return 0;
        }
        DimensionScore score = dims.get(dim);
        return score == null ? 0 : score.percent();
    }

    /**
     * 把防伪题插进计分题中间（优化10①）。
     *
     * <p>原先 6 道防伪题（3 常识 + 3 同源）固定排在卷尾，学生做到最后会明显感觉到
     * "突然全是是/否题和四个同义选项"，一旦被察觉就失去了测谎意义。
     *
     * <p>做法：保持 60/70/80 道计分题的相对顺序不动（维度权重排好的顺序要保留），
     * 把 6 道防伪题均匀插入。间隔按"总分题数 / 6"计算，最后一道防伪题保证
     * 落在倒数第 3 题之前 —— 放在最后一题的位置等同于现在。
     *
     * <p>返回的列表里，每个题目的 {@code paperSeq} 就是最终卷面的题号，
     * {@code antiCheat} 标出哪几道是防伪题（前端据此决定选项渲染方式）。
     */
    private List<QuestionVO> mixQuestions(List<PaperVO> papers) {
        List<QuestionVO> scored = new ArrayList<>();
        List<QuestionVO> anti = new ArrayList<>();
        for (PaperVO paper : papers) {
            boolean isAnti = ScaleDefs.isAntiCheatPaper(paper.getScaleCode());
            for (QuestionVO q : paper.getQuestions()) {
                q.setAntiCheat(isAnti);
                (isAnti ? anti : scored).add(q);
            }
        }
        if (anti.isEmpty()) {
            int seq = 1;
            for (QuestionVO q : scored) {
                q.setPaperSeq(seq++);
            }
            return scored;
        }
        // 插入位置：把总分题数切成 anti.size()+1 段，防伪题落在每段的边界之后
        List<QuestionVO> mixed = new ArrayList<>(scored.size() + anti.size());
        int total = scored.size();
        int gap = Math.max(1, total / (anti.size() + 1));
        int cursor = 0;
        for (int i = 0; i < anti.size(); i++) {
            // 每段多往前推 1 道，避免防伪题总落在区间的同一个相对位置
            int target = Math.min(total - 1, (i + 1) * gap + RANDOM.nextInt(3) - 1);
            target = Math.max(target, cursor);
            while (cursor < target && cursor < total) {
                mixed.add(scored.get(cursor++));
            }
            mixed.add(anti.get(i));
        }
        while (cursor < total) {
            mixed.add(scored.get(cursor++));
        }
        int seq = 1;
        for (QuestionVO q : mixed) {
            q.setPaperSeq(seq++);
        }
        return mixed;
    }

    /**
     * 题目里这些题的"原始作答"还原成计分用的 {@link ScoringAnswer}。
     *
     * <p>不做任何校验：调用点已经走过了 {@link #scoreOne} 的完整性检查，
     * 这里只是把同样的东西再摊平一次，供跨级聚合（{@code allAnswersOf}）使用。
     */
    private List<ScoringAnswer> toAnswers(List<ScaleQuestion> bank,
                                          List<AssessmentSubmitDTO.AnswerItem> items) {
        Map<Integer, Integer> byNo = new LinkedHashMap<>();
        for (AssessmentSubmitDTO.AnswerItem item : items) {
            byNo.put(item.getQuestionNo(), item.getRawScore());
        }
        List<ScoringAnswer> out = new ArrayList<>(bank.size());
        for (ScaleQuestion q : bank) {
            Integer raw = byNo.get(q.getQuestionNo());
            if (raw == null) {
                continue;
            }
            out.add(new ScoringAnswer(q.getQuestionNo(), raw,
                    Boolean.TRUE.equals(q.getIsReverse())
                            ? ScoringEngine.OPTION_MAX - raw : raw,
                    Boolean.TRUE.equals(q.getIsReverse()),
                    q.getDimension(),
                    q.getPaperCode(),
                    Boolean.TRUE.equals(q.getIsCrisisItem()),
                    q.getCrisisThreshold() == null ? 0 : q.getCrisisThreshold()));
        }
        return out;
    }

    /**
     * 包排序：危机包优先，其余按"这一包覆盖的维度里最重的那个"降序。
     *
     * <p>用稳定排序 + 随机兜底，保证同样的困扰分布下不同学生看到的顺序不同 ——
     * 否则"抑郁最重的人前 10 题都是抑郁"会被总结成规律，反而提示了作答者。
     *
     * <p>⚠️ 这里的 {@code crisis} 只会让危机题包**前置**，绝不能用来删包：
     * 下发的题包集合必须和 {@link #paperCodes(int)} 完全一致，否则提交时
     * {@code scoreOne} 会报"X 尚有题目未作答"。（曾经写成 {@code removeIf(... && covers(CRISIS))}，
     * 等于把危机包删掉，二级升级后必有 6 个包漏掉 L2-G。）
     */
    private List<String> orderPapers(List<String> codes, Map<Dimension, DimensionScore> dims, boolean crisis) {
        List<String> ordered = new ArrayList<>(codes);
        ordered.sort(Comparator
                // 危机阳性时把危机题包提到最前：越早问"有没有想过伤害自己"，越早能给出支持
                .comparingInt((String c) -> crisis && covers(c, Dimension.CRISIS) ? 0 : 1)
                // 防伪题包排在最后：它们是"测谎"，放在前面反而让人先意识到在被检测
                .thenComparingInt((String c) -> ScaleDefs.isAntiCheatPaper(c) ? 1 : 0)
                .thenComparing(Comparator.comparingInt((String c) -> weightOf(c, dims)).reversed())
                .thenComparing(c -> RANDOM.nextInt(1 << 16)));
        return ordered;
    }

    /** 这一包题里，学生困扰最重的那个维度的百分比；不含任何被测维度时为 0 */
    private static int weightOf(String paperCode, Map<Dimension, DimensionScore> dims) {
        int best = 0;
        for (Map.Entry<Dimension, DimensionScore> e : dims.entrySet()) {
            DimensionDef def = ScaleDefs.dimensionOf(e.getKey());
            if (def != null && inBanks(def, paperCode)) {
                best = Math.max(best, e.getValue().percent());
            }
        }
        return best;
    }

    private static boolean covers(String paperCode, Dimension dim) {
        DimensionDef def = ScaleDefs.dimensionOf(dim);
        return def != null && inBanks(def, paperCode);
    }

    /**
     * 该维度是否由这个题包承担。
     *
     * <p>⚠️ {@code questBanks} 按级别存，"压力/冲动性/就业"在一级没有题，
     * 对应元素就是 {@code null} —— 直接 {@code .contains} 会 NPE。
     */
    private static boolean inBanks(DimensionDef def, String paperCode) {
        for (List<String> bank : def.questBanks()) {
            if (bank != null && bank.contains(paperCode)) {
                return true;
            }
        }
        return false;
    }

    private Map<String, ScaleInfo> infosOf(List<String> codes) {
        List<ScaleInfo> list = scaleInfoMapper.selectList(Wrappers.<ScaleInfo>lambdaQuery()
                .in(ScaleInfo::getPaperCode, codes));
        Map<String, ScaleInfo> map = new LinkedHashMap<>();
        for (ScaleInfo info : list) {
            map.put(info.getPaperCode(), info);
        }
        for (String code : codes) {
            if (!map.containsKey(code)) {
                throw new BizException("量表 " + code + " 未配置或已停用，请联系管理员");
            }
        }
        return map;
    }

    private List<ScaleQuestion> questionsOf(Integer scaleId) {
        return scaleQuestionMapper.selectList(Wrappers.<ScaleQuestion>lambdaQuery()
                .eq(ScaleQuestion::getScaleId, scaleId)
                .orderByAsc(ScaleQuestion::getQuestionNo));
    }

    private List<com.psy.xinyuzhihu.vo.QuestionVO> questionVos(Integer scaleId) {
        return questionsOf(scaleId).stream().map(scaleService::toVo).toList();
    }

    private Map<Integer, List<AssessmentSubmitDTO.AnswerItem>> groupByScaleId(
            List<AssessmentSubmitDTO.AnswerItem> answers) {
        Map<Integer, List<AssessmentSubmitDTO.AnswerItem>> map = new LinkedHashMap<>();
        for (AssessmentSubmitDTO.AnswerItem item : answers) {
            map.computeIfAbsent(item.getScaleId(), k -> new ArrayList<>()).add(item);
        }
        return map;
    }

    private Map<String, Integer> interimScores(List<ScoreResult> results) {
        Map<String, Integer> map = new LinkedHashMap<>();
        for (ScoreResult result : results) {
            map.put(result.paperCode(), result.score());
        }
        return map;
    }

    private String writeJson(Map<String, Integer> dimensionScores) {
        try {
            return objectMapper.writeValueAsString(dimensionScores);
        } catch (Exception e) {
            // 维度分只用于画图，序列化失败不该让整次提交失败
            return "{}";
        }
    }

    private static String nameOf(RiskLevel level) {
        return level == null ? null : level.name();
    }
}
