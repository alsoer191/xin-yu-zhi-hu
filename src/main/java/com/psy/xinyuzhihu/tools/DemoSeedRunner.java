package com.psy.xinyuzhihu.tools;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.psy.xinyuzhihu.entity.AssessmentAnswer;
import com.psy.xinyuzhihu.entity.AssessmentRecord;
import com.psy.xinyuzhihu.entity.ScaleInfo;
import com.psy.xinyuzhihu.entity.ScaleQuestion;
import com.psy.xinyuzhihu.entity.SysUser;
import com.psy.xinyuzhihu.entity.WarningRecord;
import com.psy.xinyuzhihu.mapper.AssessmentAnswerMapper;
import com.psy.xinyuzhihu.mapper.AssessmentRecordMapper;
import com.psy.xinyuzhihu.mapper.ScaleInfoMapper;
import com.psy.xinyuzhihu.mapper.ScaleQuestionMapper;
import com.psy.xinyuzhihu.mapper.SysUserMapper;
import com.psy.xinyuzhihu.mapper.WarningRecordMapper;
import com.psy.xinyuzhihu.scoring.Dimension;
import com.psy.xinyuzhihu.scoring.DimensionDef;
import com.psy.xinyuzhihu.scoring.RiskLevel;
import com.psy.xinyuzhihu.scoring.ScaleDef;
import com.psy.xinyuzhihu.scoring.ScaleDefs;
import com.psy.xinyuzhihu.scoring.ScoreResult;
import com.psy.xinyuzhihu.scoring.ScoringAnswer;
import com.psy.xinyuzhihu.scoring.ScoringDetail;
import com.psy.xinyuzhihu.scoring.ScoringEngine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.Year;
import java.time.temporal.WeekFields;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * 演示数据重建器 —— **只在 {@code seedtool} profile 下运行**。
 *
 * <p>═══ 它解决什么问题 ═══
 * <p>演示账号换到「计算机学院 / 软件工程」之后，历史测评与预警数据必须重建，
 * 而**不能手写 SQL 编分数**：测评记录里的 total_score / standard_score /
 * risk_level / crisis_flag / dimension_scores，以及逐题明细里的 final_score
 * （反向题换算后的分），全部是 {@link ScoringEngine} 算出来的。
 * 手工编造会造出"总分与逐题分对不上"这类自相矛盾的数据 ——
 * 演示时点开报告页，任何一处对不上都很难解释。
 * <p>所以这里**复用生产代码的评分引擎**：拿目标作答集让引擎打分，
 * 再把引擎的结论原样落库，数据因此天然自洽。
 *
 * <p>═══ v2：剧本改成按 13 维目标分生成 ═══
 * <p>计分体系重构后，一次会话的结论是 13 个维度的困扰百分比 + 最差档位，
 * 不再是"PHQ-9 得 18 分"。所以这里的剧本也改成<strong>给每个维度一个目标困扰度</strong>
 * （0~100），由脚本把它摊回到各级题包的题目上，再让
 * {@link com.psy.xinyuzhihu.scoring.ScaleDefs} 的维度阈值把分数翻回档位 ——
 * 趋势图、雷达图、工单等级都是引擎自己算出来的，不是写死的。
 *
 * <p>═══ 为什么不写成 @SpringBootTest ═══
 * <p>项目的 {@code XinyuZhiHuBackendApplicationTests} 上有一条明确的
 * {@code @Disabled}，注释写明理由：构建不该依赖本机必须有数据库。
 * 把造数写成测试会违背这个既有决定（评委机器上跑不起来）。
 * 改成"按 profile 触发的一次性任务"就不进构建、不碰测试。
 *
 * <p>═══ 怎么跑 ═══
 * <pre>
 *   mvnw.cmd spring-boot:run -Dspring-boot.run.profiles=seedtool
 * </pre>
 * 跑完即可 Ctrl+C（它是一次性任务，不是常驻服务）。
 *
 * <p>═══ ⚠️ 它会删数据 ═══
 * <p>启动时清空业务表 + 全部账号 + 学籍名册，然后重建。
 * 这是"换掉旧数据"这个需求本身要求的，运行前务必先备份。
 */
@Component
@Profile("seedtool")
public class DemoSeedRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoSeedRunner.class);

    /** 大一新生 · 零测评记录（演示 el-empty 空状态与完整答题流程） */
    private static final String STU_FRESHMAN_NO = "20260101001";
    /** 大四 · 完整历史与危机工单（演示趋势折线与干预闭环） */
    private static final String STU_SENIOR_NO = "20230101001";

    private static final String COLLEGE = "计算机学院";
    private static final String MAJOR = "软件工程";
    private static final String CLASS_FRESHMAN = "软件工程2601班";
    private static final String CLASS_SENIOR = "软件工程2301班";

    /** 与 sql/40_demo_seed.sql 里那个哈希同源（明文 123456，由 SeedHashTest 断言） */
    private static final String PWD_HASH =
            "$2a$10$pUJXw01Pg0D6nQLYW5JuSO/8eOv3wGEztBKd6ej2dj3SIMHJulOei";

    /**
     * 一次完整会话的目标<strong>困扰度</strong>（0~100，越大越困扰）。
     *
     * <p>数值按 {@link ScaleDefs} 里的维度阈值反推，让引擎自己算出期望档位：
     * <ul>
     *   <li>负向维度（抑郁/焦虑/压力/自卑/情绪稳定性/孤独感/冲动性/就业）：
     *       &lt;40 NONE ・ 40~54 LOW ・ 55~69 MEDIUM ・ ≥70 HIGH
     *   <li>正向维度（自我效能/正念/乐观/适应）：abnormal 阈值更低，35/50/65
     *   <li>危机评定：20/40/60，且危机条目阳性直接判 CRISIS
     * </ul>
     *
     * <p>曲线刻意**先升后降**：前两次轻微 → 第三次升至中度 →
     * 第四次到峰值并触发危机 → 之后在干预下回落。
     * 这样趋势折线有形状、看板有梯级、干预闭环有前后对比。
     *
     * <p>{@code null} 表示"这一级不测这个维度"——比如一级没有压力与就业题，
     * 三级才补上情绪稳定与复测对照。
     */
    private record SessionPlan(int monthsAgo, Map<Dimension, Integer> trouble,
                               boolean crisisPositive, String note) {

        /** 取某维度的目标困扰度，未设置则返回 -1（表示这级不测） */
        int troubleOf(Dimension dim) {
            Integer v = trouble.get(dim);
            return v == null ? -1 : v;
        }
    }

    private static Map<Dimension, Integer> trouble(int depression, int anxiety, int inferiority,
                                                   int emotion, int efficacy, int loneliness,
                                                   int mindfulness, int optimism, int adaptation,
                                                   int crisis) {
        Map<Dimension, Integer> m = new java.util.EnumMap<>(Dimension.class);
        m.put(Dimension.DEPRESSION, depression);
        m.put(Dimension.ANXIETY, anxiety);
        m.put(Dimension.INFERIORITY, inferiority);
        m.put(Dimension.EMOTION_STABILITY, emotion);
        m.put(Dimension.SELF_EFFICACY, efficacy);
        m.put(Dimension.LONELINESS, loneliness);
        m.put(Dimension.MINDFULNESS, mindfulness);
        m.put(Dimension.OPTIMISM, optimism);
        m.put(Dimension.ADAPTATION, adaptation);
        m.put(Dimension.CRISIS, crisis);
        return java.util.Collections.unmodifiableMap(m);
    }

    private static final List<SessionPlan> PLAN = List.of(
            new SessionPlan(7,
                    trouble(18, 20, 22, 25, 20, 20, 22, 20, 18, 10),
                    false, "入学初筛，各维度平稳"),
            new SessionPlan(5,
                    trouble(35, 38, 40, 45, 40, 38, 40, 35, 32, 18),
                    false, "轻度困扰，列入观察"),
            new SessionPlan(3,
                    trouble(58, 57, 60, 66, 62, 58, 60, 52, 50, 30),
                    false, "升至中度，进入关注名单"),
            new SessionPlan(1,
                    trouble(74, 72, 70, 82, 78, 72, 74, 68, 62, 88),
                    true, "峰值：触发危机工单与干预闭环"),
            new SessionPlan(0,
                    trouble(48, 46, 50, 55, 52, 48, 50, 44, 42, 25),
                    false, "干预后回落至轻度"));

    private final SysUserMapper sysUserMapper;
    private final AssessmentRecordMapper recordMapper;
    private final AssessmentAnswerMapper answerMapper;
    private final WarningRecordMapper warningMapper;
    private final ScaleInfoMapper scaleInfoMapper;
    private final ScaleQuestionMapper scaleQuestionMapper;
    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public DemoSeedRunner(SysUserMapper sysUserMapper,
                          AssessmentRecordMapper recordMapper,
                          AssessmentAnswerMapper answerMapper,
                          WarningRecordMapper warningMapper,
                          ScaleInfoMapper scaleInfoMapper,
                          ScaleQuestionMapper scaleQuestionMapper,
                          JdbcTemplate jdbc,
                          ObjectMapper objectMapper) {
        this.sysUserMapper = sysUserMapper;
        this.recordMapper = recordMapper;
        this.answerMapper = answerMapper;
        this.warningMapper = warningMapper;
        this.scaleInfoMapper = scaleInfoMapper;
        this.scaleQuestionMapper = scaleQuestionMapper;
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @Override
    public void run(ApplicationArguments args) {
        log.warn("========== DemoSeedRunner：将清空账号/名册/测评/工单并重建 ==========");

        wipe();
        createAccounts();

        SysUser freshman = requireUser(STU_FRESHMAN_NO);
        SysUser senior = requireUser(STU_SENIOR_NO);

        // 大一新生刻意零记录：演示剧本第一步要演空状态
        log.info("账号 {}（{}）保持零测评记录 —— 空状态角色", freshman.getRealName(), freshman.getUsername());

        seedHistory(senior);

        summary();
        log.warn("========== DemoSeedRunner 完成，可 Ctrl+C 停止 ==========");
    }

    // ─────────────────────────── 清理 ───────────────────────────

    /**
     * 清空业务数据与账号。
     *
     * <p>⚠️ <b>必须用原生 SQL 物理删除，不能用 mapper.delete()。</b>
     * <p>本项目的 application.yml 配了全局逻辑删除
     * （{@code logic-delete-field: deleted}），于是 {@code mapper.delete(...)}
     * 会被改写成 {@code UPDATE ... SET deleted = 1} —— **行还在表里**。
     * 而 IDENTITY 种子一旦 RESEED 回 0，新插入的行又会拿到 id=1，
     * 直接撞上那条"已删"旧行的主键。
     * <p>这不是假设：第一版就是这么写的，报错原文是
     * {@code 违反 PRIMARY KEY 约束 PK__sys_user__3213E83F，重复键值 (1)}。
     * 表现为"清理看起来执行了（日志打了 16 行受影响），但重建时炸在第二条账号上"。
     *
     * <p>顺带一提，assessment_answer 是唯一**没有** deleted 列的表，
     * 所以它当时反而是被真删的 —— 同一段代码在一张表上物理删、在另一张上逻辑删，
     * 这种不一致正是这个坑难查的原因。
     *
     * <p>顺序按依赖倒序：干预日志 → 工单 → 逐题明细 → 测评记录 → 账号 → 名册。
     * 本库当前没有外键（已核对 sys.foreign_keys 为空），顺序不影响能否删掉，
     * 但按依赖写可以避免将来加了外键后这里静默失败。
     *
     * <p>删的是**全部**账号：需求是"旧数据换掉、测试账号也换"，
     * 联调期留下的 191830xxxx / 回归辅导员xx 都属于要换掉的旧数据。
     * 同时清掉 4 张 bak_* 表 —— 那是 sql/50_reset_demo_student.sql 留下的
     * 旧账号快照，账号换掉后它们只会是孤儿行。
     */
    private void wipe() {
        Map<String, Integer> deleted = new LinkedHashMap<>();
        // invite_code 一并清掉：旧的两张码是「临床医学院 / 护理学院」的，
        // 学院换掉之后它们指向的学院已经不存在，留着只会让激活页出现无效选项。
        // audit_log 也清：演示库的审计留痕应该是这次重建之后的行为，旧日志只会干扰。
        for (String t : List.of("intervention_log", "warning_record", "assessment_answer",
                "assessment_record", "audit_log", "sys_user", "sys_student_info", "invite_code")) {
            deleted.put(t, jdbc.update("DELETE FROM " + t));
        }
        log.info("已物理删除：{}", deleted);

        // 主键自增：删空后把 AUTO_INCREMENT 重置回 1，让新数据 id 从 1 开始，
        // 免得演示时看到 id=347 这种"新库却从中间开始"的怪现象。
        //
        // ⚠️ 这里是 MySQL 方言。旧实现写的是 SQL Server 的
        //    DBCC CHECKIDENT('t', RESEED, 0)，
        // 换库后它必然报语法错 —— 而 wipe() 是重建的第一步，一错就全盘失败。
        // MySQL 的等价写法是 ALTER TABLE ... AUTO_INCREMENT = 1。
        // 表已真空，这条语句只影响下一条插入的 id，不会碰到任何现存数据。
        for (String t : List.of("sys_user", "sys_student_info", "assessment_record",
                "assessment_answer", "warning_record", "intervention_log", "audit_log", "invite_code")) {
            jdbc.execute("ALTER TABLE " + t + " AUTO_INCREMENT = 1");
        }
    }

    // ─────────────────────────── 账号与名册 ───────────────────────────

    private void createAccounts() {
        // 名册（注册校验与辅导员档案的数据源）
        insertRoster(STU_FRESHMAN_NO, "张明", CLASS_FRESHMAN, "1");
        insertRoster(STU_SENIOR_NO, "李婷", CLASS_SENIOR, "2");

        // 学生账号：归属字段是从名册复制的快照，与 AuthService.register 同一逻辑
        insertStudent(STU_FRESHMAN_NO, "张明", CLASS_FRESHMAN, "13800000011");
        insertStudent(STU_SENIOR_NO, "李婷", CLASS_SENIOR, "13800000012");

        /*
         * 辅导员账号。
         *
         * ⚠️ 这里必须**直接激活** counselor01，不能像原种子脚本那样留成"未激活"。
         *
         * 原因：登录页的「演示账号一键填充」把 DEMO_COUNSELORS 的手机号 + 123456
         * 填进表单，它假设这个账号**能直接登录**。原 sql/40_demo_seed.sql 出于
         * "脚本里不出现默认弱密码"的考虑把密码留 NULL、status=0，
         * 靠演示前手工走一次邀请码激活来补齐——备份里 counselor01 确实已是
         * status=1 的已激活态，所以那条路径平时是通的。
         * 但这次重建如果照抄"留 NULL"，一键填充就会一直撞
         * "该账号尚未激活，请使用邀请码完成激活"，演示当场卡住。
         *
         * 折中：演示用的 counselor01/counselor02 直接给演示密码并激活，
         * counselor03 保留未激活态，把"凭邀请码激活"这条流程仍然留在系统里可演。
         */
        insertCounselor("counselor01", "王静", "13800000001", COLLEGE, true);
        insertCounselor("counselor02", "陈刚", "13800000002", "文学院", true);
        insertCounselor("counselor03", "周敏", "13800000003", "数学科学学院", false);

        // 邀请码：每个学院一张，供"凭码激活"这条流程演示。
        // 原种子只给了旧医学院的码，换学院后必须补新的，否则激活页无从下手。
        insertInvite("XYZH-CS-2026", COLLEGE, "演示用辅导员激活码（计算机学院，全年级）");
        insertInvite("XYZH-LIT-2026", "文学院", "演示用辅导员激活码（文学院，全年级）");
        insertInvite("XYZH-MATH-2026", "数学科学学院", "演示用辅导员激活码（数学科学学院，全年级）");
    }

    private void insertInvite(String code, String college, String remark) {
        // ⚠️ MySQL 方言：
        //    DATEADD(YEAR, 1, GETDATE())  →  DATE_ADD(NOW(), INTERVAL 1 YEAR)
        //    两个函数的**参数顺序也不同**：SQL Server 是 (单位, 数量, 日期)，
        //    MySQL 是 (日期, INTERVAL 数量 单位)。照抄会语法错误。
        jdbc.update("""
                INSERT INTO invite_code
                    (code, college, grade, max_use, used_count, expire_time, status, remark, create_time, deleted)
                VALUES (?, ?, NULL, 10, 0, DATE_ADD(NOW(), INTERVAL 1 YEAR), 1, ?, NOW(), 0)
                """, code, college, remark);
        log.info("已建邀请码 {}（{}）", code, college);
    }

    private void insertRoster(String no, String name, String className, String gender) {
        jdbc.update("""
                INSERT INTO sys_student_info
                    (student_no, real_name, college, major, grade, class_name, gender, status, create_time)
                VALUES (?, ?, ?, ?, ?, ?, ?, 1, NOW())
                """, no, name, COLLEGE, MAJOR, gradeOf(no), className, gender);
    }

    private void insertStudent(String no, String name, String className, String phone) {
        SysUser u = new SysUser();
        u.setUsername(no);
        u.setRealName(name);
        u.setRole("student");
        u.setCollege(COLLEGE);
        u.setGrade(gradeOf(no));
        u.setClassName(className);
        u.setPassword(PWD_HASH);
        u.setStudentNo(no);
        u.setMajor(MAJOR);
        u.setPhone(phone);
        u.setStatus(1);
        u.setCreateTime(LocalDateTime.now());
        sysUserMapper.insert(u);
        log.info("已建学生账号 {} / {} / {} / {}", no, name, className, phone);
    }

    /**
     * 建辅导员账号。
     *
     * @param activated true = 直接给演示密码并置 status=1（一键填充要能直接登录）；
     *                  false = 保持原设计：password 留 NULL、status=0，必须凭邀请码激活
     */
    private void insertCounselor(String username, String name, String phone,
                                 String college, boolean activated) {
        SysUser u = new SysUser();
        u.setUsername(username);
        u.setRealName(name);
        u.setRole("counselor");
        u.setCollege(college);
        // 未激活时**刻意留 NULL**：库里不出现任何默认弱密码，
        // "预置账号也没有默认弱密码"这句话在未激活的账号上依然成立
        u.setPassword(activated ? PWD_HASH : null);
        u.setPhone(phone);
        u.setStatus(activated ? 1 : 0);
        u.setCreateTime(LocalDateTime.now());
        sysUserMapper.insert(u);
        log.info("已建辅导员账号 {} / {} / 管辖 {}（{}）", username, name, college,
                activated ? "已激活，密码 123456" : "待激活，需邀请码");
    }

    private SysUser requireUser(String username) {
        SysUser u = sysUserMapper.selectOne(Wrappers.<SysUser>lambdaQuery()
                .eq(SysUser::getUsername, username));
        if (u == null) {
            throw new IllegalStateException("账号未创建成功：" + username);
        }
        return u;
    }

    /** 学号前四位即年级（20260101001 → 2026），学籍与账号共用同一套规则 */
    private static String gradeOf(String studentNo) {
        return studentNo.substring(0, 4);
    }

    // ─────────────────────────── 测评历史 ───────────────────────────

    private void seedHistory(SysUser student) {
        Map<String, List<ScaleQuestion>> bankByPaper = loadBank();
        Random random = new Random(20261002L); // 固定种子：同样输入永远得到同样数据
        LocalDateTime now = LocalDateTime.now();
        int idx = 0;

        for (SessionPlan plan : PLAN) {
            idx++;
            LocalDateTime at = now.minusMonths(plan.monthsAgo())
                    .withHour(13).withMinute(20).withSecond(0).withNano(0);
            String sessionNo = sessionNo(at, idx);

            log.info("会话 {}：{}", sessionNo, plan.note());

            /*
             * 各级题包逐个落库。等级安排刻意与真实流程一致：
             *   ① 一级全员：L1_A ~ L1_F
             *   ② 二级：只有"一级阳性"的那几轮才有（前两轮平稳的会话跳过）
             *   ③ 三级：只有需要危机阳性的那一轮
             *
             * ⚠️ 但趋势图与雷达图需要**每一轮都有 13 维**，否则折线会断。
             *    所以即便某轮跳过二级，一级的 6 个包仍然给了 10 个维度的分数，
             *    缺失的压力/就业/冲动性维度在图上显示为缺测（不连线）——这正是真实行为。
             */
            Persisted firstOfLevel1 = null;
            for (String code : ScaleDefs.papersOfLevel(1)) {
                Persisted p = persistByDimension(student, code, 1, plan, bankByPaper,
                        sessionNo, at, random);
                if (firstOfLevel1 == null) {
                    firstOfLevel1 = p;
                }
            }

            // 一级阳性（任一维度 ≥MEDIUM 或危机）才进二级 —— 与 ScoringEngine.level1Positive 同口径
            RiskLevel level1Worst = worstOfLevel(student.getId(), sessionNo, 1);
            Persisted level2Row = null;
            boolean enterLevel2 = level1Worst.atLeast(RiskLevel.MEDIUM) || plan.crisisPositive();
            if (enterLevel2) {
                for (String code : ScaleDefs.papersOfLevel(2)) {
                    Persisted p = persistByDimension(student, code, 2, plan, bankByPaper,
                            sessionNo, at, random);
                    if (level2Row == null) {
                        level2Row = p;
                    }
                }
            }

            // 三级：危机阳性或二级高危才做
            Persisted level3Row = null;
            if (plan.crisisPositive()) {
                level3Row = persistCrisisLevel(student, plan, bankByPaper, sessionNo, at, random);
            }

            /*
             * 工单：>=MEDIUM 才建，记录 id 挂在该会话第一条达到中度的记录上。
             * ⚠️ warning_record.record_id 是 NOT NULL（它指向"是哪次作答触发的"），
             *    漏传会被数据库直接拒绝，而不是插入一条 record_id 为空的工单。
             */
            RiskLevel sessionLevel = sessionRiskOf(student.getId(), sessionNo);
            if (sessionLevel.atLeast(RiskLevel.MEDIUM)) {
                Persisted anchor = level3Row != null ? level3Row
                        : (level2Row != null ? level2Row : firstOfLevel1);
                ScoreResult crisisResult = level3Row != null ? level3Row.result()
                        : (level2Row != null ? level2Row.result() : firstOfLevel1.result());
                createWarning(student, sessionLevel, crisisResult, plan.crisisPositive(),
                        at, anchor.recordId());
            }
        }
    }

    /**
     * 按"维度目标困扰度"给一个题包的每道题挑分值，然后让引擎打分。
     *
     * <p>题包 → 维度是一对多（L2_B 同时覆盖焦虑与压力），所以每道题的取值由
     * <strong>它自己那个维度</strong>的目标决定：反向题用 {@code OPTION_MAX - raw}
     * 落成最终分，正向维度则直接按目标困扰度换算成"越困扰越低分"。
     */
    private Persisted persistByDimension(SysUser student, String paperCode, int level,
                                         SessionPlan plan,
                                         Map<String, List<ScaleQuestion>> bankByPaper,
                                         String sessionNo, LocalDateTime at, Random random) {
        List<ScaleQuestion> bank = bankByPaper.get(paperCode);
        if (bank == null || bank.isEmpty()) {
            throw new IllegalStateException("题库里没有题包 " + paperCode + " 的题目");
        }
        ScaleDef def = ScaleDefs.get(paperCode);
        if (def == null) {
            throw new IllegalStateException("ScaleDefs 里没有题包定义：" + paperCode);
        }

        List<Integer> raws = new ArrayList<>(bank.size());
        for (ScaleQuestion q : bank) {
            Dimension dim = Dimension.ofLabel(q.getDimension());
            int target = dim == null ? 40 : plan.troubleOf(dim);
            if (target < 0) {
                // 这一级不测这个维度（正常不会发生：包是按级别拼的），给个中性值兜底
                target = 40;
            }
            boolean reverse = Boolean.TRUE.equals(q.getIsReverse());
            // 负向维度：困扰度越高越该多选高分；正向维度：困扰度高反而选低分
            int desire = dim != null && dim.negative() ? target : 100 - target;
            // ±12 的抖动，避免 10 道题一模一样（固定种子所以可复现）
            int jittered = Math.max(0, Math.min(100, desire + random.nextInt(25) - 12));
            int scoreForDesire = Math.round(jittered / 100f * ScoringEngine.OPTION_MAX);
            // 反向题：库里存的是"原始选项分"，引擎会用 OPTION_MAX - raw 翻回来
            int raw = reverse ? ScoringEngine.OPTION_MAX - scoreForDesire : scoreForDesire;
            raws.add(Math.max(0, Math.min(ScoringEngine.OPTION_MAX, raw)));
        }

        ScoreResult result = ScoreResult.of(paperCode, def.paperName(), toAnswers(bank, raws));

        ScaleInfo info = scaleInfoMapper.selectOne(Wrappers.<ScaleInfo>lambdaQuery()
                .eq(ScaleInfo::getPaperCode, paperCode));
        if (info == null) {
            throw new IllegalStateException("scale_info 里找不到题包：" + paperCode);
        }

        Long recordId = saveRecord(student, info, result, paperCode, level, bank, sessionNo, at);
        return new Persisted(result, recordId);
    }

    /**
     * 三级：做危机评估题包（L3_G），并让它至少命中一条危机条目。
     *
     * <p>危机条目阳性 = 该题最终分 &gt; crisis_threshold（阈值 0 时"得 1 分就触发"）。
     */
    private Persisted persistCrisisLevel(SysUser student, SessionPlan plan,
                                         Map<String, List<ScaleQuestion>> bankByPaper,
                                         String sessionNo, LocalDateTime at, Random random) {
        String code = ScaleDefs.L3_G;
        List<ScaleQuestion> bank = bankByPaper.get(code);
        if (bank == null || bank.isEmpty()) {
            throw new IllegalStateException("题库里没有三级危机评估题包 " + code);
        }
        ScaleDef def = ScaleDefs.get(code);
        List<Integer> raws = new ArrayList<>(bank.size());
        for (int i = 0; i < bank.size(); i++) {
            ScaleQuestion q = bank.get(i);
            boolean reverse = Boolean.TRUE.equals(q.getIsReverse());
            boolean crisisItem = Boolean.TRUE.equals(q.getIsCrisisItem());
            // 前两条危机条目阳性（"希望消失 / 希望自己死去"），其余阴性 —— 与剧本说明对得上
            int raw = crisisItem && i < 2 ? 1 : 0;
            raws.add(reverse ? ScoringEngine.OPTION_MAX - raw : raw);
        }
        ScoreResult result = ScoreResult.of(code, def.paperName(), toAnswers(bank, raws));

        ScaleInfo info = scaleInfoMapper.selectOne(Wrappers.<ScaleInfo>lambdaQuery()
                .eq(ScaleInfo::getPaperCode, code));
        saveRecord(student, info, result, code, 3, bank, sessionNo, at);
        return new Persisted(result, null);
    }

    /** 某会话某一级的最差档位（读刚落库的行，避免在内存里重算两套口径） */
    private RiskLevel worstOfLevel(Long userId, String sessionNo, int level) {
        List<String> levels = jdbc.queryForList(
                "SELECT risk_level FROM assessment_record "
                        + "WHERE user_id = ? AND session_no = ? AND level = ? AND deleted = 0",
                String.class, userId, sessionNo, level);
        RiskLevel worst = RiskLevel.NONE;
        for (String name : levels) {
            RiskLevel r = parseRisk(name);
            worst = RiskLevel.worseOf(worst, r);
        }
        return worst;
    }

    /** 整场会话的风险等级：危机优先，否则取全部行的最差档位 */
    private RiskLevel sessionRiskOf(Long userId, String sessionNo) {
        List<String> levels = jdbc.queryForList(
                "SELECT risk_level FROM assessment_record "
                        + "WHERE user_id = ? AND session_no = ? AND deleted = 0",
                String.class, userId, sessionNo);
        RiskLevel worst = RiskLevel.NONE;
        for (String name : levels) {
            worst = RiskLevel.worseOf(worst, parseRisk(name));
        }
        return worst;
    }

    private static RiskLevel parseRisk(String name) {
        if (name == null) {
            return RiskLevel.NONE;
        }
        try {
            return RiskLevel.valueOf(name);
        } catch (IllegalArgumentException e) {
            return RiskLevel.NONE;
        }
    }

    private Map<String, List<ScaleQuestion>> loadBank() {
        List<ScaleQuestion> all = scaleQuestionMapper.selectList(
                Wrappers.<ScaleQuestion>lambdaQuery().orderByAsc(ScaleQuestion::getScaleId)
                        .orderByAsc(ScaleQuestion::getQuestionNo));
        Map<String, List<ScaleQuestion>> map = new LinkedHashMap<>();
        for (ScaleQuestion q : all) {
            // 题库自带 paperCode，不需要按 id 区间猜归属
            map.computeIfAbsent(q.getPaperCode(), k -> new ArrayList<>()).add(q);
        }
        return map;
    }

    /** 落库结果：引擎的评分结论 + 落库后那条记录的 id（工单要挂在这个 id 上） */
    private record Persisted(ScoreResult result, Long recordId) {}

    /** 按题序把原始分装配成引擎输入；反向题的最终分在这里换算，raw 与 final 都要落库 */
    private List<ScoringAnswer> toAnswers(List<ScaleQuestion> bank, List<Integer> raws) {
        List<ScoringAnswer> answers = new ArrayList<>(bank.size());
        for (int i = 0; i < bank.size(); i++) {
            ScaleQuestion q = bank.get(i);
            boolean reverse = Boolean.TRUE.equals(q.getIsReverse());
            int raw = raws.get(i);
            answers.add(new ScoringAnswer(q.getQuestionNo(), raw,
                    reverse ? ScoringEngine.OPTION_MAX - raw : raw,
                    reverse,
                    q.getDimension(),
                    q.getPaperCode(),
                    Boolean.TRUE.equals(q.getIsCrisisItem()),
                    q.getCrisisThreshold() == null ? 0 : q.getCrisisThreshold()));
        }
        return answers;
    }

    /** 落一行测评 + 逐题明细，返回新建记录的 id */
    private Long saveRecord(SysUser student, ScaleInfo info, ScoreResult result, String paperCode,
                            int level, List<ScaleQuestion> bank, String sessionNo, LocalDateTime at) {
        AssessmentRecord record = new AssessmentRecord();
        record.setUserId(student.getId());
        record.setScaleId(info.getId());
        record.setTotalScore(result.rawScore());
        record.setStandardScore(result.standardScore());
        record.setDimensionScores(writeJson(result.dimensionScores()));
        record.setRiskLevel(result.level().name());
        record.setCrisisFlag(result.crisisHit());
        record.setCrisisReason(result.crisisReason());
        record.setSessionNo(sessionNo);
        record.setPaperCode(paperCode);
        record.setLevel(level);
        // 归属快照：与学生账号当前归属一致
        record.setCollege(student.getCollege());
        record.setGrade(student.getGrade());
        record.setClassName(student.getClassName());
        record.setCreateTime(at);
        record.setUpdateTime(at);
        record.setDeleted(false);
        recordMapper.insert(record);
        Map<Integer, ScaleQuestion> byNo = new LinkedHashMap<>();
        for (ScaleQuestion q : bank) {
            byNo.put(q.getQuestionNo(), q);
        }
        for (ScoringDetail d : result.details()) {
            ScaleQuestion q = byNo.get(d.questionNo());
            AssessmentAnswer a = new AssessmentAnswer();
            a.setRecordId(record.getId());
            a.setQuestionId(q == null ? null : q.getId());
            a.setQuestionNo(d.questionNo());
            a.setDimension(d.dimension());
            // raw 与 final 同时入库：这是"反向计分确实生效"的可视化证据
            a.setIsReverse(d.reverseScored());
            a.setRawScore(d.rawScore());
            a.setFinalScore(d.finalScore());
            a.setIsCrisisItem(d.isCrisisItem());
            a.setCreateTime(at);
            answerMapper.insert(a);
        }
        // 行的风险等级用**整场会话**的口径覆盖题包级最差档：
        // 题包只含 10 道题，单独看容易偏轻；趋势图与看板读的都是行上的 risk_level，
        // 若与 AssessmentService 回查时的 sessionRiskLevel 不一致，页面之间会互相打架。
        RiskLevel sessionRisk = sessionRiskOf(student.getId(), sessionNo);
        if (sessionRisk != result.level()) {
            recordMapper.update(null, Wrappers.<AssessmentRecord>lambdaUpdate()
                    .eq(AssessmentRecord::getId, record.getId())
                    .set(AssessmentRecord::getRiskLevel, sessionRisk.name()));
        }
        return record.getId();
    }

    /**
     * 建一张预警工单。
     *
     * @param crisisResult 该会话里触发工单的那条测评结论（危机文案从它取）
     * @param crisis       true = 危机条目阳性触发（细分为危机访谈阳性），false = 分数触阈
     */
    private void createWarning(SysUser student, RiskLevel level, ScoreResult crisisResult,
                               boolean crisis, LocalDateTime at, Long recordId) {
        WarningRecord w = new WarningRecord();
        w.setUserId(student.getId());
        // record_id 指向"是哪次作答触发的"，NOT NULL —— 漏传会被数据库直接拒绝
        w.setRecordId(recordId);
        w.setRiskLevel(level.name());
        w.setStatus("pending");
        w.setCollege(student.getCollege());
        w.setGrade(student.getGrade());
        w.setClassName(student.getClassName());
        w.setTriggerType(crisis ? "CRISIS_ITEM" : "SCORE_THRESHOLD");
        w.setTriggerDetail(crisis
                ? crisisResult.crisisReason()
                : "多个维度超过关注阈值，建议安排一次面谈");
        // 披露层级在生成时固化，不随后续等级调整而变（见 RiskLevel.discloseTier）
        w.setDiscloseTier(level.discloseTier());
        w.setDeadline(at.plusHours(24));
        w.setCreateTime(at);
        w.setUpdateTime(at);
        w.setDeleted(false);
        warningMapper.insert(w);

        // 工单号要用自增 id 才唯一，所以先插再回填（与生产代码同一手法）
        w.setWarningNo(String.format("RA%d%06d", Year.now().getValue(), w.getId()));
        warningMapper.updateById(w);
        log.info("  已建工单 {}（{}，时限 {}）", w.getWarningNo(), level, w.getDeadline());
    }

    // ─────────────────────────── 工具 ───────────────────────────

    private static String sessionNo(LocalDateTime at, int idx) {
        WeekFields wf = WeekFields.of(Locale.CHINA);
        int week = at.get(wf.weekOfWeekBasedYear());
        return String.format("XZ%s-W%02d-%02d",
                at.toLocalDate().toString().replace("-", ""), week, idx);
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            log.warn("维度分序列化失败，留空", e);
            return null;
        }
    }

    private void summary() {
        log.warn("重建完成 —— 账号 {} / 名册 {} / 测评 {} / 逐题 {} / 工单 {} / 干预 {} / 邀请码 {}",
                count("sys_user"), count("sys_student_info"), count("assessment_record"),
                count("assessment_answer"), count("warning_record"), count("intervention_log"),
                count("invite_code"));
        log.warn("按角色拆分：学生 {} / 辅导员 {}（其中已激活 {}）",
                countWhere("sys_user", "role='student'"),
                countWhere("sys_user", "role='counselor'"),
                countWhere("sys_user", "role='counselor' AND status=1"));
    }

    private Integer count(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }

    private Integer countWhere(String table, String where) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE " + where, Integer.class);
    }
}
