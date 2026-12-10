/* ============================================================================
   心语智护 —— 各学院危机案例（MySQL 8）　99_demo_crisis_all_colleges.sql

   ── 为什么需要 ──
   生成器造的那批演示学生只有 NONE/LOW/MEDIUM/HIGH 四档，**没有危机档案**。
   结果是辅导员端的「值班通道」（条件：risk_level='CRISIS' 且 status='pending'）
   只在有真实迁移数据的学院（计算机学院、法学院）有内容，
   其余学院的辅导员看到的永远是"当前没有待处理的危机工单" ——
   而这条通道正是"危机即时响应"这个核心卖点要演示的地方。

   本脚本给**每个还没有危机案例的学院**各造一个，覆盖 23 个学院。

   ── 每一步都按真实规则来，不是随便插几行 ──
   ① C-SSRS 阳性 → crisis_flag=1、risk_level='CRISIS'
      ScaleDefs 规定 C-SSRS 是"任一条目得分 > crisis_threshold（默认 0）即阳性"，
      所以第 2 题得 1 分就触发。不能只把 risk_level 写成 CRISIS 而分数还是 0 ——
      那样点进量表详情会看到"分数 0 / 危机"，自相矛盾。
   ② main_tag 回填到**整个会话**：ScoringEngine.deriveMainTag 第一条规则就是
      "任一会话内量表 crisisHit → 危机"，这是会话级结论。
      若只标 C-SSRS 那一条，同一会话其余量表还是旧标签，前端按会话展示就会矛盾。
   ③ 工单 deadline = create_time + 24 小时：危机工单有 24 小时首次接触时限，
      看板靠它算"剩余时间/已超时"。
   ④ 工单 record_id 指向**触发它的那条 C-SSRS 记录**，不是随便一条，
      这样点进工单详情看到的就是危机量表本身。
   ⑤ handler_id 取该学院已激活的辅导员（grade 为 NULL 的全年级辅导员优先）。

   ⚠️ 时间刻意设为"6 小时前"，让 24 小时时限还剩 18 小时 ——
      若设成几天前，工单一进去就是"已超时"，演示时不好看。
   ⚠️ 幂等：按固定 session_no 与 warning_no 判重，重跑不会重复。
   ⚠️ 跳过已有危机工单的学院（计算机学院、法学院），不制造重复案例。

   执行：mysql -u root -p --default-character-set=utf8mb4 db_xinyu_zhi_hu < 99_demo_crisis_all_colleges.sql
   ============================================================================ */

USE `db_xinyu_zhi_hu`;
/* ⚠️ 必须连排序规则一起设。只写 SET NAMES utf8mb4 时，连接 collation 会取
   MySQL 8.0 的默认值 utf8mb4_0900_ai_ci，而库表是 utf8mb4_unicode_ci，
   字符串字面量与表列比较时报 ERROR 1267 Illegal mix of collations。 */
SET NAMES utf8mb4 COLLATE utf8mb4_unicode_ci;

/* ── 选每个学院的案例学生：取该学院第一个学生（已激活）─────────────────────
   用临时表固定下来，后面几步都引用它，保证四步作用在同一个学生身上。 */
DROP TEMPORARY TABLE IF EXISTS tmp_crisis_students;
CREATE TEMPORARY TABLE tmp_crisis_students (
    college    VARCHAR(100) NOT NULL,
    user_id    BIGINT       NOT NULL,
    session_no VARCHAR(60)  NOT NULL,
    warning_no VARCHAR(40)  NOT NULL,
    PRIMARY KEY (college)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT INTO tmp_crisis_students (college, user_id, session_no, warning_no)
SELECT t.college,
       t.user_id,
       CONCAT('XZCRISIS-', LPAD(t.rn, 3, '0')),
       CONCAT('RA2026X', LPAD(t.rn, 6, '0'))
  FROM (
        SELECT u.college,
               (SELECT u2.id FROM sys_user u2
                 WHERE u2.role = 'student' AND u2.college = u.college AND u2.status = 1
                 ORDER BY u2.id LIMIT 1) AS user_id,
               ROW_NUMBER() OVER (ORDER BY u.college) AS rn
          FROM (SELECT DISTINCT college FROM sys_user
                 WHERE role = 'student' AND college IS NOT NULL) u
       ) t
 WHERE t.user_id IS NOT NULL
   -- 跳过已经有危机工单的学院，不制造重复案例
   AND NOT EXISTS (
        SELECT 1 FROM warning_record w
         WHERE w.college = t.college AND w.risk_level = 'CRISIS'
   );

/* ── ① C-SSRS 测评记录：第 2、6 题阳性（各 1 分，总分 2）────────────────── */
INSERT INTO assessment_record
    (user_id, scale_id, total_score, dimension_scores, risk_level, create_time,
     session_no, paper_code, level, standard_score, crisis_flag, crisis_reason,
     main_tag, college, grade, class_name, deleted)
SELECT s.user_id, 7, 2, NULL, 'CRISIS', DATE_SUB(NOW(), INTERVAL 6 HOUR),
       s.session_no, 'CSSRS', 3, 2, 1,
       'C-SSRS 第 2、6 题阳性（自杀意念条目），已触发危机响应',
       '危机', u.college, u.grade, u.class_name, 0
  FROM tmp_crisis_students s
  JOIN sys_user u ON u.id = s.user_id
 WHERE NOT EXISTS (
        SELECT 1 FROM assessment_record r
         WHERE r.user_id = s.user_id AND r.session_no = s.session_no AND r.paper_code = 'CSSRS'
 );

/* ── ② 该会话的其余量表也标 CRISIS / 危机 ───────────────────────────────────
   会话级结论：不能只有 C-SSRS 一条是危机、其它还是 HIGH。
   分数取"高危"档（真实）但等级与标签统一为危机（因为会话已被判定为危机）。 */
INSERT INTO assessment_record
    (user_id, scale_id, total_score, dimension_scores, risk_level, create_time,
     session_no, paper_code, level, standard_score, crisis_flag, crisis_reason,
     main_tag, college, grade, class_name, deleted)
SELECT s.user_id, p.scale_id, p.raw, NULL, 'CRISIS', DATE_SUB(NOW(), INTERVAL 6 HOUR),
       s.session_no, p.code, 2, p.std, 0,
       '本会话 C-SSRS 已判定危机，随会话统一标记',
       '危机', u.college, u.grade, u.class_name, 0
  FROM tmp_crisis_students s
  JOIN sys_user u ON u.id = s.user_id
  JOIN (
        SELECT 3 AS scale_id, 'PHQ9' AS code, 18 AS raw, 18 AS std UNION ALL
        SELECT 4, 'GAD7', 15, 15 UNION ALL
        SELECT 5, 'SDS',  60, 75 UNION ALL
        SELECT 6, 'SAS',  58, 72
       ) p
 WHERE NOT EXISTS (
        SELECT 1 FROM assessment_record r
         WHERE r.user_id = s.user_id AND r.session_no = s.session_no AND r.paper_code = p.code
 );

/* ── ③ 逐题作答（求和必须等于粗分，否则详情页显示的总分与逐题对不上）─────── */
INSERT INTO assessment_answer
    (record_id, question_id, question_no, dimension, is_reverse, raw_score, final_score,
     is_crisis_item, create_time)
SELECT r.id, NULL, q.n, NULL, 0,
       CASE
         WHEN r.paper_code = 'CSSRS' THEN (CASE WHEN q.n IN (2, 6) THEN 1 ELSE 0 END)
         WHEN r.paper_code = 'PHQ9'  THEN 2      -- 9 题 × 2 = 18
         WHEN r.paper_code = 'GAD7'  THEN (CASE WHEN q.n <= 6 THEN 2 ELSE 3 END)   -- 6×2+1×3=15
         WHEN r.paper_code = 'SDS'   THEN 3      -- 20 × 3 = 60
         WHEN r.paper_code = 'SAS'   THEN (CASE WHEN q.n <= 19 THEN 3 ELSE 1 END)  -- 19×3+1=58
         ELSE 0
       END,
       CASE
         WHEN r.paper_code = 'CSSRS' THEN (CASE WHEN q.n IN (2, 6) THEN 1 ELSE 0 END)
         WHEN r.paper_code = 'PHQ9'  THEN 2
         WHEN r.paper_code = 'GAD7'  THEN (CASE WHEN q.n <= 6 THEN 2 ELSE 3 END)
         WHEN r.paper_code = 'SDS'   THEN 3
         WHEN r.paper_code = 'SAS'   THEN (CASE WHEN q.n <= 19 THEN 3 ELSE 1 END)
         ELSE 0
       END,
       CASE WHEN r.paper_code = 'CSSRS' THEN 1 ELSE 0 END,
       r.create_time
  FROM assessment_record r
  JOIN tmp_crisis_students s
    ON s.user_id = r.user_id AND s.session_no = r.session_no
  JOIN (
        SELECT 1 AS n UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4
        UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8
        UNION ALL SELECT 9 UNION ALL SELECT 10 UNION ALL SELECT 11 UNION ALL SELECT 12
        UNION ALL SELECT 13 UNION ALL SELECT 14 UNION ALL SELECT 15 UNION ALL SELECT 16
        UNION ALL SELECT 17 UNION ALL SELECT 18 UNION ALL SELECT 19 UNION ALL SELECT 20
       ) q
 WHERE r.paper_code IN ('CSSRS', 'PHQ9', 'GAD7', 'SDS', 'SAS')
   AND q.n <= (CASE r.paper_code WHEN 'CSSRS' THEN 6 WHEN 'PHQ9' THEN 9 WHEN 'GAD7' THEN 7 ELSE 20 END)
   AND NOT EXISTS (
        SELECT 1 FROM assessment_answer a
         WHERE a.record_id = r.id AND a.question_no = q.n
   );

/* ── ④ 预警工单：CRISIS + pending ─────────────────────────────────────────── */
INSERT INTO warning_record
    (warning_no, user_id, record_id, risk_level, status, college, grade, class_name,
     trigger_type, trigger_detail, handler_id, disclose_tier, deadline,
     create_time, update_time, deleted)
SELECT s.warning_no, s.user_id, r.id, 'CRISIS', 'pending',
       u.college, u.grade, u.class_name,
       'CSSRS', 'C-SSRS 第 2、6 题阳性（自杀意念条目），已触发危机响应',
       (SELECT c.id FROM sys_user c
         WHERE c.role = 'counselor' AND c.college = u.college AND c.password IS NOT NULL
         ORDER BY (c.grade IS NOT NULL), c.id LIMIT 1),
       3, DATE_ADD(DATE_SUB(NOW(), INTERVAL 6 HOUR), INTERVAL 24 HOUR),
       DATE_SUB(NOW(), INTERVAL 6 HOUR), DATE_SUB(NOW(), INTERVAL 6 HOUR), 0
  FROM tmp_crisis_students s
  JOIN sys_user u ON u.id = s.user_id
  JOIN assessment_record r
    ON r.user_id = s.user_id AND r.session_no = s.session_no AND r.paper_code = 'CSSRS'
 WHERE NOT EXISTS (SELECT 1 FROM warning_record w WHERE w.warning_no = s.warning_no);

/* ── 自检 ─────────────────────────────────────────────────────────────────── */
SELECT '── 各学院危机待处理（值班通道的数据源）──' AS `阶段`;
SELECT college AS `学院`, COUNT(*) AS `危机待处理`
  FROM warning_record
 WHERE risk_level = 'CRISIS' AND status = 'pending'
 GROUP BY college ORDER BY college;

SELECT '── 汇总：覆盖了多少个学院 ──' AS `阶段`;
SELECT COUNT(DISTINCT college) AS `有危机案例的学院数`,
       (SELECT COUNT(DISTINCT college) FROM sys_user WHERE role='student' AND college IS NOT NULL) AS `有学生的学院数`
  FROM warning_record WHERE risk_level = 'CRISIS';

SELECT '── 抽查：粗分与逐题求和是否一致（应为 0 行不一致）──' AS `阶段`;
SELECT r.id, r.paper_code AS `量表`, r.total_score AS `存储粗分`, SUM(a.final_score) AS `逐题求和`
  FROM assessment_record r
  JOIN assessment_answer a ON a.record_id = r.id
  JOIN tmp_crisis_students s ON s.user_id = r.user_id AND s.session_no = r.session_no
 GROUP BY r.id, r.paper_code, r.total_score, r.session_no
HAVING `存储粗分` <> `逐题求和` LIMIT 10;
