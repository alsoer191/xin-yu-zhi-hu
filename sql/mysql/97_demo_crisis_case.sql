/* ============================================================================
   心语智护 —— 补一个「危机」演示案例（MySQL 8）　97_demo_crisis_case.sql

   ── 为什么需要 ──
   生成器造的那 69 个演示学生只有 4 档分数（NONE/LOW/MEDIUM/HIGH），**没有危机档案**。
   于是本机全库 CRISIS 级别的测评 = 0 条、CRISIS 工单 = 0 条，
   辅导员端的「值班通道」（条件：风险=危机 且 状态=待处理）永远是空的 ——
   而这条通道恰恰是「危机即时响应」这个核心卖点要演示的地方。

   本脚本给文学院的一名学生造一个完整的危机案例：
     · C-SSRS 测评（第 2、6 题阳性）
     · 该会话所有量表统一标 CRISIS / main_tag='危机'
       （会话级结论：一次测评要么是危机、要么不是，不能只有一张量表是危机）
     · 一条 CRISIS + pending 的工单，触发类型 CSSRS、披露层级 3、24 小时时限

   ── 数据自洽的关键点（不是随便插几行）──
   ① C-SSRS 阳性 → crisis_flag=1、risk_level='CRISIS'
      ScaleDefs 里 C-SSRS 的判定是"任一条目得分 > crisis_threshold（默认 0）即阳性"，
      所以第 2 题得 1 分就触发 —— 不能只把 risk_level 写成 CRISIS 而分数还是 0。
   ② main_tag 回填到**整个会话**：ScoringEngine.deriveMainTag 第一条规则就是
      "任一会话内量表 crisisHit → 危机"，是会话级结论。
   ③ 工单 deadline = create_time + 1 天：危机工单有 24 小时首次接触时限，
      看板靠它算超时红标。
   ④ handler_id 取该学院已激活的辅导员。

   ⚠️ 幂等：用固定 session_no 判重，重跑不会重复插入。
   ⚠️ 只影响周子轩（13900200004）这一个学生，不动其它数据。

   执行：mysql -u root -p --default-character-set=utf8mb4 db_xinyu_zhi_hu < 97_demo_crisis_case.sql
   ============================================================================ */

USE `db_xinyu_zhi_hu`;

/* ⚠️⚠️ 必须连**排序规则一起**设，不能只写 SET NAMES utf8mb4。
   踩过的坑：本脚本第 ②、④ 步用派生表（UNION ALL）生成题号，再与
   assessment_record.paper_code 比较，报：
       ERROR 1267: Illegal mix of collations
       (utf8mb4_unicode_ci,IMPLICIT) and (utf8mb4_0900_ai_ci,IMPLICIT) for operation '='
   原因是：`SET NAMES utf8mb4` 只把字符集设为 utf8mb4，
   **collation 用服务器/连接的默认值** —— MySQL 8.0 的默认是 utf8mb4_0900_ai_ci，
   而本项目的库与表都是 utf8mb4_unicode_ci。
   于是 SQL 里的字符串字面量（'CSSRS'）与表列比较时两边排序规则不同，直接报错。
   写成 `SET NAMES utf8mb4 COLLATE utf8mb4_unicode_ci` 后连接排序规则与库一致，
   字面量也就跟着用 unicode_ci，不再冲突。
   （只写 SET NAMES 在 MySQL 5.7 上碰巧能过，因为那时默认就是 unicode_ci ——
     这类"换个 MySQL 版本就炸"的写法要在脚本里一次性堵掉。） */
SET NAMES utf8mb4 COLLATE utf8mb4_unicode_ci;

SET @stu := (SELECT id FROM sys_user WHERE username = '13900200004');   -- 周子轩 · 文学院 2026
SET @sess := 'XZDEMO-002-01-CRISIS';                                    -- 独立会话，与已有会话区分

/* ── ① C-SSRS 测评记录：第 2、6 题阳性（各 1 分，总分 2）────────────────── */
INSERT INTO assessment_record
    (user_id, scale_id, total_score, dimension_scores, risk_level, create_time,
     session_no, paper_code, level, standard_score, crisis_flag, crisis_reason,
     main_tag, college, grade, class_name, deleted)
SELECT @stu, 7, 2, NULL, 'CRISIS', DATE_SUB(NOW(), INTERVAL 6 HOUR),
       @sess, 'CSSRS', 3, 2, 1, 'C-SSRS 第 2、6 题阳性（自杀意念条目），已触发危机响应',
       '危机', u.college, u.grade, u.class_name, 0
  FROM sys_user u
 WHERE u.id = @stu
   AND NOT EXISTS (SELECT 1 FROM assessment_record r
                    WHERE r.user_id = @stu AND r.session_no = @sess AND r.paper_code = 'CSSRS');

/* ── ② C-SSRS 逐题作答：6 题，第 2、6 题得 1 分，其余 0 ─────────────────── */
INSERT INTO assessment_answer
    (record_id, question_id, question_no, dimension, is_reverse, raw_score, final_score,
     is_crisis_item, create_time)
SELECT r.id, NULL, q.n, NULL, 0, q.s, q.s, 1, r.create_time
  FROM assessment_record r
  JOIN (
        SELECT 1 AS n, 0 AS s UNION ALL
        SELECT 2, 1 UNION ALL      -- 阳性：有过结束生命的念头
        SELECT 3, 0 UNION ALL
        SELECT 4, 0 UNION ALL
        SELECT 5, 0 UNION ALL
        SELECT 6, 1                -- 阳性：此刻仍有伤害自己的念头
       ) q
 WHERE r.user_id = @stu AND r.session_no = @sess AND r.paper_code = 'CSSRS'
   AND NOT EXISTS (SELECT 1 FROM assessment_answer a
                    WHERE a.record_id = r.id AND a.question_no = q.n);

/* ── ③ 该会话内的其它量表也标 CRISIS / 危机 ────────────────────────────────
   ⚠️ 会话级结论：同一会话里不能"只有一张量表是危机、其余还是 HIGH"。
      前端按会话展示结论，混着会自相矛盾。
   这里给会话补 PHQ9/GAD7/SDS/SAS 四张，分数取"高危"档，
   但风险等级与标签统一为 CRISIS/危机（因为会话已被 C-SSRS 判定为危机）。 */
INSERT INTO assessment_record
    (user_id, scale_id, total_score, dimension_scores, risk_level, create_time,
     session_no, paper_code, level, standard_score, crisis_flag, crisis_reason,
     main_tag, college, grade, class_name, deleted)
SELECT @stu, s.scale_id, s.raw, NULL, 'CRISIS', DATE_SUB(NOW(), INTERVAL 6 HOUR),
       @sess, s.code, 2, s.std, 0, '本会话 C-SSRS 已判定危机，随会话统一标记',
       '危机', u.college, u.grade, u.class_name, 0
  FROM sys_user u
  JOIN (
        SELECT 3 AS scale_id, 'PHQ9' AS code, 18 AS raw, 18 AS std UNION ALL
        SELECT 4, 'GAD7', 15, 15 UNION ALL
        SELECT 5, 'SDS',  60, 75 UNION ALL
        SELECT 6, 'SAS',  58, 72
       ) s
 WHERE u.id = @stu
   AND NOT EXISTS (SELECT 1 FROM assessment_record r
                    WHERE r.user_id = @stu AND r.session_no = @sess AND r.paper_code = s.code);

/* ── ④ 逐题作答：把各量表粗分摊到题目上 ──────────────────────────────────── */
INSERT INTO assessment_answer
    (record_id, question_id, question_no, dimension, is_reverse, raw_score, final_score,
     is_crisis_item, create_time)
SELECT r.id, NULL, q.n, NULL, 0,
       CASE
         WHEN r.paper_code = 'PHQ9' THEN (CASE WHEN q.n <= 9  THEN 2 ELSE 0 END)
         WHEN r.paper_code = 'GAD7' THEN (CASE WHEN q.n <= 7  THEN 2 ELSE 0 END)
         WHEN r.paper_code = 'SDS'  THEN 3
         WHEN r.paper_code = 'SAS'  THEN 3
         ELSE 0
       END,
       CASE
         WHEN r.paper_code = 'PHQ9' THEN (CASE WHEN q.n <= 9  THEN 2 ELSE 0 END)
         WHEN r.paper_code = 'GAD7' THEN (CASE WHEN q.n <= 7  THEN 2 ELSE 0 END)
         WHEN r.paper_code = 'SDS'  THEN 3
         WHEN r.paper_code = 'SAS'  THEN 3
         ELSE 0
       END,
       0, r.create_time
  FROM assessment_record r
  JOIN (
        SELECT 1 AS n UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4
        UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8
        UNION ALL SELECT 9 UNION ALL SELECT 10 UNION ALL SELECT 11 UNION ALL SELECT 12
        UNION ALL SELECT 13 UNION ALL SELECT 14 UNION ALL SELECT 15 UNION ALL SELECT 16
        UNION ALL SELECT 17 UNION ALL SELECT 18 UNION ALL SELECT 19 UNION ALL SELECT 20
       ) q
 WHERE r.user_id = @stu AND r.session_no = @sess
   AND r.paper_code IN ('PHQ9', 'GAD7', 'SDS', 'SAS')
   AND q.n <= (CASE r.paper_code WHEN 'PHQ9' THEN 9 WHEN 'GAD7' THEN 7 ELSE 20 END)
   AND NOT EXISTS (SELECT 1 FROM assessment_answer a
                    WHERE a.record_id = r.id AND a.question_no = q.n);

/* ── ⑤ 预警工单：CRISIS + pending，触发类型 CSSRS ─────────────────────────
   record_id 指向**触发它的那条 C-SSRS 记录**（不是随便一条），
   这样点进工单详情看到的就是危机量表本身。 */
INSERT INTO warning_record
    (warning_no, user_id, record_id, risk_level, status, college, grade, class_name,
     trigger_type, trigger_detail, handler_id, disclose_tier, deadline,
     create_time, update_time, deleted)
SELECT 'RA2026C000001', @stu, r.id, 'CRISIS', 'pending', u.college, u.grade, u.class_name,
       'CSSRS', 'C-SSRS 第 2、6 题阳性（自杀意念条目），已触发危机响应',
       (SELECT c.id FROM sys_user c
         WHERE c.role = 'counselor' AND c.college = u.college AND c.password IS NOT NULL
         ORDER BY c.id LIMIT 1),
       3, DATE_ADD(r.create_time, INTERVAL 24 HOUR), r.create_time, r.create_time, 0
  FROM assessment_record r
  JOIN sys_user u ON u.id = r.user_id
 WHERE r.user_id = @stu AND r.session_no = @sess AND r.paper_code = 'CSSRS'
   AND NOT EXISTS (SELECT 1 FROM warning_record w WHERE w.warning_no = 'RA2026C000001');

/* ── 自检 ─────────────────────────────────────────────────────────────────── */
SELECT '── 危机案例已建立 ──' AS `阶段`;
SELECT r.session_no AS `会话`, r.paper_code AS `量表`, r.total_score AS `粗分`,
       r.standard_score AS `标准分`, r.risk_level AS `风险`, r.crisis_flag AS `危机`,
       r.main_tag AS `标签`
  FROM assessment_record r
 WHERE r.user_id = @stu AND r.session_no = @sess
 ORDER BY FIELD(r.paper_code, 'CSSRS', 'PHQ9', 'GAD7', 'SDS', 'SAS');

SELECT '── 值班通道应能查到它（危机 + 待处理）──' AS `阶段`;
SELECT w.warning_no AS `单号`, u.real_name AS `学生`, u.college AS `学院`,
       w.risk_level AS `风险`, w.status AS `状态`, w.trigger_type AS `触发类型`,
       w.disclose_tier AS `披露层级`, w.deadline AS `24小时时限`
  FROM warning_record w JOIN sys_user u ON u.id = w.user_id
 WHERE w.risk_level = 'CRISIS' AND w.status = 'pending';

SELECT '── C-SSRS 逐题得分（第2、6题应为1）──' AS `阶段`;
SELECT a.question_no AS `题号`, a.raw_score AS `得分`, a.is_crisis_item AS `危机条目`
  FROM assessment_answer a
  JOIN assessment_record r ON r.id = a.record_id
 WHERE r.user_id = @stu AND r.session_no = @sess AND r.paper_code = 'CSSRS'
 ORDER BY a.question_no;
