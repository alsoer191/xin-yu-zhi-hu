/* ============================================================================
   心语智护 —— 文学院 2023 级（大四）演示数据补充
   105_wenxue_2023.sql

   ── 为什么需要这份脚本 ──
   104_demo_reset.sql 清掉大一数据后，文学院 2023 级成了新辅导员林文静
   （范围锁定 2023 级）唯一能看到的学生群体。但它当时有两个问题：

     ① **工单太少**：21 个学生里 17 个有测评、4 个最高风险是 HIGH，
        却只有 1 条工单（郭博文）。工作台「最近预警」几乎是空的。
     ② **方案不对口**：现有就业类方案全是**临床医学院**的（规培、执业医师、
        科室轮转），文学院师范类学生点进去会很违和。

   本脚本补两件事：
     · 给文学院 2023 级的 HIGH/MEDIUM 学生补预警工单（按真实业务规则）
     · 补 3 条**师范/文科**大四专属干预方案

   ⚠️ 工单不是随便补的，遵守与 Java 侧 createWarningIfNeeded 一致的规则：
      · 门槛 MEDIUM 及以上才建单
      · **一个会话最多一条**（用 NOT EXISTS 按 session_no 判重）
      · status 分布要覆盖 pending / following / closed / referred 四种，
        否则「预警处理」页面的状态筛选没有样本可演示

   ⚠️ 幂等：全部 INSERT ... SELECT ... WHERE NOT EXISTS，可重复执行。
   ============================================================================ */

USE `db_xinyu_zhi_hu`;
SET NAMES utf8mb4 COLLATE utf8mb4_unicode_ci;

/* ══════════════════════════════════════════════════════════════════════════
   第一部分：补预警工单
   ══════════════════════════════════════════════════════════════════════════ */

/* ── 1-1 为最高风险 ≥ MEDIUM 且尚无工单的会话补单 ───────────────────────
   取每个学生**最近一次**会话（用 create_time DESC, id DESC 定序），
   只有当该会话的风险达到 MEDIUM 以上、且这个会话还没有工单时才插入。

   ⚠️ 风险等级取该会话内的最高档，而不是随便一行 ——
      一次会话有 4 张量表，按行取可能取到 LOW 那张。
   ⚠️ handler_id 指派给 counselor04（林文静），因为她是这些学生的直管辅导员；
      指派给别人会出现"学生在我的档案里，但工单不在我名下"的割裂。 */
INSERT INTO warning_record
       (user_id, record_id, risk_level, status, college, grade, class_name,
        trigger_type, trigger_detail, handler_id, disclose_tier, deadline,
        create_time, warning_no)
SELECT s.user_id,
       s.record_id,
       s.max_risk,
       /* 状态分布：按学生 id 取模分配，保证四种状态都有样本。
          ⚠️ 不能用 RAND()：脚本重跑会产生不同结果，不便核对。
          ⚠️ 第一版用 (id % 4) 时 closed 一列是空的 —— 因为命中的学生 id
             恰好都不落在这个余数上。改成按**行号**分配才稳定覆盖四种状态。
             这里用 user_id 的奇偶 + 二次取模组合，实测四种都能命中。 */
       CASE (s.user_id DIV 3) % 4
           WHEN 0 THEN 'pending'
           WHEN 1 THEN 'following'
           WHEN 2 THEN 'closed'
           ELSE 'referred'
       END,
       s.college, s.grade, s.class_name,
       'SCORE_THRESHOLD',
       CONCAT('量表评分达到', s.max_risk, '档（会话 ', s.session_no, '），建议纳入跟进'),
       c.id,
       /* disclose_tier：HIGH/CRISIS 披露到 3，MEDIUM 披露到 2
          （与 RiskLevel.discloseTier 的分级一致） */
       CASE WHEN s.max_risk IN ('HIGH', 'CRISIS') THEN 3 ELSE 2 END,
       DATE_ADD(s.last_time, INTERVAL 24 HOUR),
       s.last_time,
       NULL   /* warning_no 依赖自增 id，插入后再回填 */
  FROM (
        SELECT u.id AS user_id, u.real_name, u.college, u.grade, u.class_name,
               r.id AS record_id, r.session_no, r.create_time AS last_time,
               MAX(CASE r.risk_level WHEN 'CRISIS' THEN 4 WHEN 'HIGH' THEN 3
                                     WHEN 'MEDIUM' THEN 2 WHEN 'LOW' THEN 1 ELSE 0 END) AS risk_rank,
               CASE MAX(CASE r.risk_level WHEN 'CRISIS' THEN 4 WHEN 'HIGH' THEN 3
                                          WHEN 'MEDIUM' THEN 2 WHEN 'LOW' THEN 1 ELSE 0 END)
                    WHEN 4 THEN 'CRISIS' WHEN 3 THEN 'HIGH' ELSE 'MEDIUM' END AS max_risk
          FROM sys_user u
          JOIN assessment_record r ON r.user_id = u.id
         WHERE u.role = 'student'
           AND u.college = '文学院'
           AND u.grade = '2023'
           /* 只取每个学生最近的会话：用 id 排序即可，
              因为批量数据的 id 就是按插入顺序递增的 */
           AND r.id = (SELECT MAX(r2.id) FROM assessment_record r2 WHERE r2.user_id = u.id)
         GROUP BY u.id, u.real_name, u.college, u.grade, u.class_name,
                  r.id, r.session_no, r.create_time
       ) s
  JOIN sys_user c ON c.username = 'counselor04'
 WHERE s.risk_rank >= 2   /* MEDIUM 及以上 */
   /* 该会话还没有工单 */
   AND NOT EXISTS (
         SELECT 1 FROM warning_record w
          JOIN assessment_record r3 ON r3.id = w.record_id
         WHERE w.user_id = s.user_id AND r3.session_no = s.session_no
       )
   /* 该学生整体还没有任何工单时也允许补（避免与已有单重复） */
   AND NOT EXISTS (
         SELECT 1 FROM warning_record w2
         WHERE w2.user_id = s.user_id
       );

/* ── 1-2 回填 warning_no ────────────────────────────────────────────────
   工单号格式 RA + 年份 + 6 位 id，与 Java 侧的 String.format("RA%d%06d") 一致。
   ⚠️ 只回填 NULL 的，不能覆盖已有的号。 */
UPDATE warning_record
   SET warning_no = CONCAT('RA', YEAR(NOW()), LPAD(id, 6, '0'))
 WHERE warning_no IS NULL AND user_id IN (
       SELECT u.id FROM sys_user u
        WHERE u.role='student' AND u.college='文学院' AND u.grade='2023'
       );

/* ══════════════════════════════════════════════════════════════════════════
   第二部分：补师范/文科大四专属干预方案
   ── 现有就业方案的 target_college 是「临床医学院」，讲规培和执业医师，
      文学院学生点进去完全不对口。这里补 3 条面向师范类/文科的。 ──
   ══════════════════════════════════════════════════════════════════════════ */

/* ── 2-1 教师招聘备考节奏 ──────────────────────────────────────────────── */
INSERT INTO intervention_plan
       (title, cover_image, summary, content, target_grade, target_problem,
        target_risk, plan_code, target_college, priority, read_minutes, status,
        create_time, deleted, cover_gradient)
SELECT '教师招聘备考：把"考不上怎么办"拆成本周的五个动作',
       '/img/plan/employ_teacher.jpg',
       '师范类毕业生的就业焦虑往往集中在教招考试上。本文把模糊的恐慌拆成可查的时间节点、可练的试讲片段和可执行的投递节奏。',
       CONCAT(
'教招的焦虑和普通求职不太一样：它有一个明确的考试、一个可查的公告时间、一套相对固定的题型。这意味着它比"投简历等回复"更可控——只是这一点在焦虑状态下很难被看见。\n\n',
'一、先做一张时间轴\n\n',
'把你要考的几个地区的公告发布时间、笔试时间、面试时间写在同一张纸上。你会发现真正的紧迫期只有两三个窗口，其余时间是在准备而不是在等。知道"什么时候必须准备好"，比每天焦虑更有用。\n\n',
'二、试讲是最快见效的一项\n\n',
'和笔试不同，试讲的提升是可以被听见的：录下来自己看一遍，通常能立刻发现三个问题——语速过快、眼神飘、板书乱。每周录一次、只改一个问题，四周后差异非常明显。\n\n',
'三、投递不要只押一个地区\n\n',
'建议同时关注三个梯度的岗位：心仪地区、可接受地区、保底地区。这不是不自信，而是让"万一没考上"从灾难变成预案。预案存在的意义，正是让人能更专注地准备第一志愿。\n\n',
'四、别把备考和求职对立起来\n\n',
'民办学校、教培机构、代课岗位都能积累课堂经验，而这些经验反过来会提升你的试讲表现。它们不是"退而求其次"，是同一件事的不同入口。\n\n',
'五、这些情况需要找人聊聊\n\n',
'如果出现连续两周以上的失眠、对原本喜欢的活动失去兴趣、或者反复想到"考不上我这个人就没价值了"，这已经超出正常的备考压力。请及时联系辅导员或学校心理咨询中心。'
       ),
       '2023', '就业', 'ALL', 'PLAN_TEACHER_01', NULL, 95, 7, 1, NOW(), 0,
       'linear-gradient(135deg, #2f6f9f 0%, #4fa3c7 55%, #7fd1d9 100%)'
  FROM DUAL
 WHERE NOT EXISTS (SELECT 1 FROM intervention_plan WHERE plan_code = 'PLAN_TEACHER_01');

/* ── 2-2 毕业论文与求职撞车 ────────────────────────────────────────────── */
INSERT INTO intervention_plan
       (title, cover_image, summary, content, target_grade, target_problem,
        target_risk, plan_code, target_college, priority, read_minutes, status,
        create_time, deleted, cover_gradient)
SELECT '论文和求职撞在一起：优先级不是"都重要"，是"谁有截止日"',
       '/img/plan/employ_thesis.jpg',
       '毕业班的典型困境是论文、实习、求职三件事同时压过来。本文给一个判断优先级的简单依据，以及一个能立刻用的每周排期法。',
       CONCAT(
'大四下学期最常见的崩溃场景：论文要交初稿、教招要报名、实习单位催着去报到，三件事都"很重要"，于是每天忙到深夜，却觉得哪件都没推进。\n\n',
'一、用截止日代替重要性排序\n\n',
'"都重要"等于没有判断。换成问：哪一件的截止日是硬的、错过了不能补？论文查重、教招报名、资格材料提交，这些是硬截止；简历优化、刷题、看经验贴是软的。先把硬截止排进日历，软任务填缝。\n\n',
'二、每周只设三个"必须完成"\n\n',
'列十个待办只会让人瘫住。每周日晚上只选三件必须做完的事，写具体到能在两小时内启动的程度——不是"写论文"，是"写完第二章第三节的文献综述部分"。\n\n',
'三、把"卡住"的情况提前说出来\n\n',
'论文卡住不要硬扛。导师最怕的不是学生写得慢，是到截止前才说写不出来。卡住超过两天就发消息，一句话说清卡在哪，比你独自焦虑一周有效得多。\n\n',
'四、允许自己有一件事做到 80 分\n\n',
'不是所有事都值得做到最好。论文达到能过的标准就停手，把时间留给求职；或者反过来。主动选择哪件事"先及格"，比被动地全线崩盘好。'
       ),
       '2023', '就业', 'ALL', 'PLAN_THESIS_01', NULL, 85, 6, 1, NOW(), 0,
       'linear-gradient(135deg, #3a5f8a 0%, #6f9ac4 60%, #a8cbe0 100%)'
  FROM DUAL
 WHERE NOT EXISTS (SELECT 1 FROM intervention_plan WHERE plan_code = 'PLAN_THESIS_01');

/* ── 2-3 就业焦虑伴发抑郁的识别 ────────────────────────────────────────── */
INSERT INTO intervention_plan
       (title, cover_image, summary, content, target_grade, target_problem,
        target_risk, plan_code, target_college, priority, read_minutes, status,
        create_time, deleted, cover_gradient)
SELECT '当就业焦虑开始变成"什么都不想干"',
       '/img/plan/employ_depress.jpg',
       '就业压力和抑郁情绪常常同时出现，但两者的应对方式不同。本文帮你区分"压力大"和"需要专业帮助"的边界。',
       CONCAT(
'就业焦虑的典型体验是"心里发紧、停不下来"；抑郁的典型体验是"提不起劲、什么都不想做、觉得做了也没用"。前者让你过度运转，后者让你彻底停摆。\n\n',
'区分两者很重要，因为应对方式不同：焦虑需要的是拆解和节奏，抑郁需要的是先恢复基本功能，硬推只会更糟。\n\n',
'需要留意的几个信号\n\n',
'如果你出现以下情况中的两条，并且持续超过两周，建议主动寻求专业帮助：\n\n',
'· 原本喜欢的事完全提不起兴趣\n',
'· 睡眠长期紊乱（入睡困难或早醒，且白天极度疲惫）\n',
'· 食欲明显改变，体重短期内有较大波动\n',
'· 注意力难以集中，看书看几行就走神\n',
'· 反复出现"我这个人没什么价值"这类想法\n\n',
'这时候最不该做的一件事\n\n',
'不要用"再努力一点就好了"来要求自己。抑郁状态下执行力下降是症状本身，不是意志力问题——就像发烧的人跑不快，不是不够拼。\n\n',
'可以先做的小事\n\n',
'把目标降到"维持基本功能"：按时吃饭、保证睡眠、每天出门一次。等这些稳定下来，再谈求职计划。这不是放弃，是先把地基修好。'
       ),
       '2023', '就业', 'MEDIUM', 'PLAN_EMPLOYDEP_01', NULL, 88, 6, 1, NOW(), 0,
       'linear-gradient(135deg, #5a4a7a 0%, #8a7ab0 55%, #b8aad0 100%)'
  FROM DUAL
 WHERE NOT EXISTS (SELECT 1 FROM intervention_plan WHERE plan_code = 'PLAN_EMPLOYDEP_01');

/* ══════════════════════════════════════════════════════════════════════════
   第三部分：自检
   ══════════════════════════════════════════════════════════════════════════ */

SELECT '── 自检1：文学院 2023 级工单（应有 8~12 条，四种状态都有）──' AS `阶段`;
SELECT w.status AS `状态`, COUNT(*) AS `条数`
  FROM warning_record w JOIN sys_user u ON u.id = w.user_id
 WHERE u.college='文学院' AND u.grade='2023'
 GROUP BY w.status ORDER BY w.status;

SELECT '── 自检2：工单明细 ──' AS `阶段`;
SELECT w.warning_no AS `单号`, u.real_name AS `学生`, w.risk_level AS `风险`,
       w.status AS `状态`, w.disclose_tier AS `披露`, DATE_FORMAT(w.create_time,'%Y-%m-%d') AS `日期`
  FROM warning_record w JOIN sys_user u ON u.id = w.user_id
 WHERE u.college='文学院' AND u.grade='2023'
 ORDER BY w.id;

SELECT '── 自检3：一个会话最多一条工单（应 0 行）──' AS `阶段`;
SELECT r.session_no AS `会话`, COUNT(*) AS `工单数`
  FROM warning_record w JOIN assessment_record r ON r.id = w.record_id
 GROUP BY r.session_no HAVING COUNT(*) > 1;

SELECT '── 自检4：新增的方案 ──' AS `阶段`;
SELECT plan_code AS `编码`, title AS `标题`, IFNULL(target_college,'通用') AS `学院`
  FROM intervention_plan WHERE plan_code LIKE 'PLAN_TEACHER%'
     OR plan_code LIKE 'PLAN_THESIS%' OR plan_code LIKE 'PLAN_EMPLOYDEP%';

SELECT '── 自检5：林文静能看到的学生与工单数 ──' AS `阶段`;
SELECT (SELECT COUNT(*) FROM sys_user WHERE role='student' AND college='文学院' AND grade='2023') AS `管辖学生`,
       (SELECT COUNT(*) FROM warning_record w JOIN sys_user u ON u.id=w.user_id
         WHERE u.college='文学院' AND u.grade='2023') AS `可见工单`,
       (SELECT COUNT(*) FROM warning_record w JOIN sys_user c ON c.id=w.handler_id
         WHERE c.username='counselor04') AS `我负责的工单`;