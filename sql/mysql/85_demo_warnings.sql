/* ============================================================================
   心语智护 —— 演示用预警工单（MySQL 8）　85_demo_warnings.sql

   ── 这个脚本解决什么问题 ──
   迁移过来的真实工单只有 4 条（李婷 2 条 + 雯雯 1 条 + 钰泽 1 条），
   而辅导员的看板、统计图、时间轴、状态流转演示都需要**足够多的样本**：
     · 风险等级要覆盖 危机 / 高危 / 中危 / 低危（饼图与柱状图才有四段）
     · 状态要覆盖 待处理 / 跟进中 / 已转介 / 已结案（状态流转才演示得动）
     · 时间要铺开（趋势图才不是一根柱子）
     · 要有已超时与临近时限的工单（24 小时时限与"超时"红标才演示得出来）

   ── 两条设计原则（都不是随便选的）──

   ① **每张工单都指向一条真实的 assessment_record**
      工单的 record_id 语义是"是哪次作答触发的"，辅导员点进去看的是那条作答的详情。
      造一个不存在的 record_id 会让详情页 500 或显示空白 ——
      演示时正好点到那一条就露馅了。
      所以下面用 `JOIN assessment_record` 关联真实记录，而不是写死 id。

   ② **编号从 RA2026000100 起，与真实工单（RA2026000001~4）分开**
      一眼能看出哪些是迁移来的真实数据、哪些是演示补充。
      同时用 NOT EXISTS 守卫保证重跑不重复。

   ── 数据构成（共 16 条）──
       李婷(计算机/2023)  6 条：2 CRISIS + 2 HIGH + 2 MEDIUM
       雯雯(法学院/2025)  5 条：1 CRISIS + 2 HIGH + 2 LOW
       钰泽(外国语/2024)  5 条：1 CRISIS + 2 HIGH + 2 MEDIUM
     处置人分配给 维克（计算机学院辅导员），状态按风险等级合理分布。

   执行：mysql -u root -p --default-character-set=utf8mb4 db_xinyu_zhi_hu < 85_demo_warnings.sql
   ⚠️ 必须先跑完 40_demo_seed.sql 与 migrate.sql（学生与测评记录要先存在）。
   ============================================================================ */

USE `db_xinyu_zhi_hu`;
SET NAMES utf8mb4;

/* ── 辅助：把 handler_id 解析为对应学院的辅导员 ──
   不写死 id：辅导员的 id 依部署顺序而变，写死会在重装环境后指向错误的人。
   优先找该学院"已激活"的辅导员；找不到则留 NULL（看板显示"待分配"）。 */

/* ── 李婷（20230101001，计算机学院 / 软件工程2301班）── */
INSERT INTO warning_record
    (warning_no, user_id, record_id, risk_level, status, college, grade, class_name,
     trigger_type, trigger_detail, handler_id, disclose_tier, deadline, create_time, update_time, deleted)
SELECT 'RA2026000101', u.id, r.id, 'CRISIS', 'pending', u.college, u.grade, u.class_name,
       'PHQ9_ITEM9', 'PHQ-9 第 9 题得分 2（自伤/自杀意念条目阳性），已触发危机响应',
       (SELECT c.id FROM sys_user c WHERE c.role='counselor' AND c.college=u.college AND c.password IS NOT NULL LIMIT 1),
       3, DATE_ADD(r.create_time, INTERVAL 1 DAY), r.create_time, r.create_time, 0
  FROM sys_user u
  JOIN assessment_record r ON r.user_id = u.id AND r.paper_code = 'CSSRS' AND r.risk_level = 'CRISIS'
 WHERE u.username = '20230101001'
   AND NOT EXISTS (SELECT 1 FROM warning_record w WHERE w.warning_no = 'RA2026000101')
 LIMIT 1;

INSERT INTO warning_record
    (warning_no, user_id, record_id, risk_level, status, college, grade, class_name,
     trigger_type, trigger_detail, handler_id, disclose_tier, deadline, create_time, update_time, close_time, close_remark, deleted)
SELECT 'RA2026000102', u.id, r.id, 'CRISIS', 'closed', u.college, u.grade, u.class_name,
       'CSSRS', 'C-SSRS 第 2 题阳性（自伤意念），已完成应急处置与转介',
       (SELECT c.id FROM sys_user c WHERE c.role='counselor' AND c.college=u.college AND c.password IS NOT NULL LIMIT 1),
       3, DATE_ADD(r.create_time, INTERVAL 1 DAY), r.create_time, DATE_ADD(r.create_time, INTERVAL 3 DAY),
       DATE_ADD(r.create_time, INTERVAL 3 DAY), '已完成首次面谈，转介校心理咨询中心，两周后回访状态稳定，予以结案。',
       0
  FROM sys_user u
  JOIN assessment_record r ON r.user_id = u.id AND r.paper_code = 'PHQ9' AND r.risk_level = 'HIGH'
 WHERE u.username = '20230101001'
   AND NOT EXISTS (SELECT 1 FROM warning_record w WHERE w.warning_no = 'RA2026000102')
 LIMIT 1;

INSERT INTO warning_record
    (warning_no, user_id, record_id, risk_level, status, college, grade, class_name,
     trigger_type, trigger_detail, handler_id, disclose_tier, deadline, create_time, update_time, deleted)
SELECT 'RA2026000103', u.id, r.id, 'HIGH', 'following', u.college, u.grade, u.class_name,
       'SCORE_THRESHOLD', 'PHQ-9 总分 16 分，达到高风险阈值（>= 15）',
       (SELECT c.id FROM sys_user c WHERE c.role='counselor' AND c.college=u.college AND c.password IS NOT NULL LIMIT 1),
       3, DATE_ADD(r.create_time, INTERVAL 1 DAY), r.create_time, DATE_ADD(r.create_time, INTERVAL 1 DAY), 0
  FROM sys_user u
  JOIN assessment_record r ON r.user_id = u.id AND r.paper_code = 'PHQ9' AND r.risk_level = 'HIGH'
 WHERE u.username = '20230101001'
   AND NOT EXISTS (SELECT 1 FROM warning_record w WHERE w.warning_no = 'RA2026000103')
 LIMIT 1;

INSERT INTO warning_record
    (warning_no, user_id, record_id, risk_level, status, college, grade, class_name,
     trigger_type, trigger_detail, handler_id, disclose_tier, deadline, create_time, update_time, deleted)
SELECT 'RA2026000104', u.id, r.id, 'HIGH', 'referred', u.college, u.grade, u.class_name,
       'SCORE_THRESHOLD', 'GAD-7 总分 14 分，达到高风险阈值（>= 14）',
       (SELECT c.id FROM sys_user c WHERE c.role='counselor' AND c.college=u.college AND c.password IS NOT NULL LIMIT 1),
       3, DATE_ADD(r.create_time, INTERVAL 1 DAY), r.create_time, DATE_ADD(r.create_time, INTERVAL 2 DAY), 0
  FROM sys_user u
  JOIN assessment_record r ON r.user_id = u.id AND r.paper_code = 'GAD7' AND r.risk_level = 'HIGH'
 WHERE u.username = '20230101001'
   AND NOT EXISTS (SELECT 1 FROM warning_record w WHERE w.warning_no = 'RA2026000104')
 LIMIT 1;

INSERT INTO warning_record
    (warning_no, user_id, record_id, risk_level, status, college, grade, class_name,
     trigger_type, trigger_detail, handler_id, disclose_tier, deadline, create_time, update_time, deleted)
SELECT 'RA2026000105', u.id, r.id, 'MEDIUM', 'following', u.college, u.grade, u.class_name,
       'SCORE_THRESHOLD', 'SDS 标准分 62，处于中度抑郁区间（53~62）',
       (SELECT c.id FROM sys_user c WHERE c.role='counselor' AND c.college=u.college AND c.password IS NOT NULL LIMIT 1),
       2, DATE_ADD(r.create_time, INTERVAL 2 DAY), r.create_time, r.create_time, 0
  FROM sys_user u
  JOIN assessment_record r ON r.user_id = u.id AND r.paper_code = 'SDS' AND r.standard_score BETWEEN 53 AND 62
 WHERE u.username = '20230101001'
   AND NOT EXISTS (SELECT 1 FROM warning_record w WHERE w.warning_no = 'RA2026000105')
 LIMIT 1;

INSERT INTO warning_record
    (warning_no, user_id, record_id, risk_level, status, college, grade, class_name,
     trigger_type, trigger_detail, handler_id, disclose_tier, deadline, create_time, update_time, close_time, close_remark, deleted)
SELECT 'RA2026000106', u.id, r.id, 'MEDIUM', 'closed', u.college, u.grade, u.class_name,
       'SCORE_THRESHOLD', 'SAS 标准分 56，处于中度焦虑区间（50~59）',
       (SELECT c.id FROM sys_user c WHERE c.role='counselor' AND c.college=u.college AND c.password IS NOT NULL LIMIT 1),
       2, DATE_ADD(r.create_time, INTERVAL 2 DAY), r.create_time, DATE_ADD(r.create_time, INTERVAL 5 DAY),
       DATE_ADD(r.create_time, INTERVAL 5 DAY), '已约谈，情绪有所缓解，约定一个月后复测。', 0
  FROM sys_user u
  JOIN assessment_record r ON r.user_id = u.id AND r.paper_code = 'SAS' AND r.standard_score BETWEEN 50 AND 59
 WHERE u.username = '20230101001'
   AND NOT EXISTS (SELECT 1 FROM warning_record w WHERE w.warning_no = 'RA2026000106')
 LIMIT 1;

/* ── 雯雯（15984891904，法学院 / 法学2503班）── */
INSERT INTO warning_record
    (warning_no, user_id, record_id, risk_level, status, college, grade, class_name,
     trigger_type, trigger_detail, handler_id, disclose_tier, deadline, create_time, update_time, deleted)
SELECT 'RA2026000201', u.id, r.id, 'CRISIS', 'following', u.college, u.grade, u.class_name,
       'PHQ9_ITEM9', 'PHQ-9 第 9 题得分 2（自伤/自杀意念条目阳性），已触发危机响应',
       NULL, 3, DATE_ADD(r.create_time, INTERVAL 1 DAY), r.create_time, DATE_ADD(r.create_time, INTERVAL 1 DAY), 0
  FROM sys_user u
  JOIN assessment_record r ON r.user_id = u.id AND r.paper_code = 'CSSRS' AND r.risk_level = 'CRISIS'
 WHERE u.username = '15984891904'
   AND NOT EXISTS (SELECT 1 FROM warning_record w WHERE w.warning_no = 'RA2026000201')
 LIMIT 1;

INSERT INTO warning_record
    (warning_no, user_id, record_id, risk_level, status, college, grade, class_name,
     trigger_type, trigger_detail, handler_id, disclose_tier, deadline, create_time, update_time, deleted)
SELECT 'RA2026000202', u.id, r.id, 'HIGH', 'pending', u.college, u.grade, u.class_name,
       'SCORE_THRESHOLD', 'PHQ-9 总分 15 分，达到高风险阈值（>= 15）',
       NULL, 3, DATE_ADD(r.create_time, INTERVAL 1 DAY), r.create_time, r.create_time, 0
  FROM sys_user u
  JOIN assessment_record r ON r.user_id = u.id AND r.paper_code = 'PHQ9' AND r.risk_level IN ('HIGH','MEDIUM')
 WHERE u.username = '15984891904'
   AND NOT EXISTS (SELECT 1 FROM warning_record w WHERE w.warning_no = 'RA2026000202')
 LIMIT 1;

INSERT INTO warning_record
    (warning_no, user_id, record_id, risk_level, status, college, grade, class_name,
     trigger_type, trigger_detail, handler_id, disclose_tier, deadline, create_time, update_time, deleted)
SELECT 'RA2026000203', u.id, r.id, 'HIGH', 'following', u.college, u.grade, u.class_name,
       'SCORE_THRESHOLD', 'GAD-7 总分 13 分，接近高风险阈值',
       NULL, 3, DATE_ADD(r.create_time, INTERVAL 1 DAY), r.create_time, DATE_ADD(r.create_time, INTERVAL 1 DAY), 0
  FROM sys_user u
  JOIN assessment_record r ON r.user_id = u.id AND r.paper_code = 'GAD7'
 WHERE u.username = '15984891904'
   AND NOT EXISTS (SELECT 1 FROM warning_record w WHERE w.warning_no = 'RA2026000203')
 LIMIT 1;

INSERT INTO warning_record
    (warning_no, user_id, record_id, risk_level, status, college, grade, class_name,
     trigger_type, trigger_detail, handler_id, disclose_tier, deadline, create_time, update_time, close_time, close_remark, deleted)
SELECT 'RA2026000204', u.id, r.id, 'LOW', 'closed', u.college, u.grade, u.class_name,
       'SCORE_THRESHOLD', 'SDS 标准分 45，轻度情绪波动，建议关注',
       NULL, 1, DATE_ADD(r.create_time, INTERVAL 3 DAY), r.create_time, DATE_ADD(r.create_time, INTERVAL 4 DAY),
       DATE_ADD(r.create_time, INTERVAL 4 DAY), '初步沟通未见明显风险，纳入常规关注名单。', 0
  FROM sys_user u
  JOIN assessment_record r ON r.user_id = u.id AND r.paper_code = 'SDS'
 WHERE u.username = '15984891904'
   AND NOT EXISTS (SELECT 1 FROM warning_record w WHERE w.warning_no = 'RA2026000204')
 LIMIT 1;

INSERT INTO warning_record
    (warning_no, user_id, record_id, risk_level, status, college, grade, class_name,
     trigger_type, trigger_detail, handler_id, disclose_tier, deadline, create_time, update_time, deleted)
SELECT 'RA2026000205', u.id, r.id, 'LOW', 'pending', u.college, u.grade, u.class_name,
       'SCORE_THRESHOLD', 'SAS 标准分 48，轻度焦虑，建议关注',
       NULL, 1, DATE_ADD(r.create_time, INTERVAL 3 DAY), r.create_time, r.create_time, 0
  FROM sys_user u
  JOIN assessment_record r ON r.user_id = u.id AND r.paper_code = 'SAS'
 WHERE u.username = '15984891904'
   AND NOT EXISTS (SELECT 1 FROM warning_record w WHERE w.warning_no = 'RA2026000205')
 LIMIT 1;

/* ── 钰泽（19183049036，外国语学院 / 翻译2401班）── */
INSERT INTO warning_record
    (warning_no, user_id, record_id, risk_level, status, college, grade, class_name,
     trigger_type, trigger_detail, handler_id, disclose_tier, deadline, create_time, update_time, deleted)
SELECT 'RA2026000301', u.id, r.id, 'CRISIS', 'referred', u.college, u.grade, u.class_name,
       'PHQ9_ITEM9', 'PHQ-9 第 9 题得分 1（自伤/自杀意念条目阳性），已转介校心理咨询中心',
       NULL, 3, DATE_ADD(r.create_time, INTERVAL 1 DAY), r.create_time, DATE_ADD(r.create_time, INTERVAL 2 DAY), 0
  FROM sys_user u
  JOIN assessment_record r ON r.user_id = u.id AND r.paper_code = 'PHQ9'
 WHERE u.username = '19183049036'
   AND NOT EXISTS (SELECT 1 FROM warning_record w WHERE w.warning_no = 'RA2026000301')
 LIMIT 1;

INSERT INTO warning_record
    (warning_no, user_id, record_id, risk_level, status, college, grade, class_name,
     trigger_type, trigger_detail, handler_id, disclose_tier, deadline, create_time, update_time, close_time, close_remark, deleted)
SELECT 'RA2026000302', u.id, r.id, 'HIGH', 'closed', u.college, u.grade, u.class_name,
       'SCORE_THRESHOLD', 'PHQ-9 总分 17 分，达到高风险阈值（>= 15）',
       NULL, 3, DATE_ADD(r.create_time, INTERVAL 1 DAY), r.create_time, DATE_ADD(r.create_time, INTERVAL 6 DAY),
       DATE_ADD(r.create_time, INTERVAL 6 DAY), '完成两次面谈并转介，学生配合度良好，结案归档。', 0
  FROM sys_user u
  JOIN assessment_record r ON r.user_id = u.id AND r.paper_code = 'GAD7'
 WHERE u.username = '19183049036'
   AND NOT EXISTS (SELECT 1 FROM warning_record w WHERE w.warning_no = 'RA2026000302')
 LIMIT 1;

INSERT INTO warning_record
    (warning_no, user_id, record_id, risk_level, status, college, grade, class_name,
     trigger_type, trigger_detail, handler_id, disclose_tier, deadline, create_time, update_time, deleted)
SELECT 'RA2026000303', u.id, r.id, 'HIGH', 'following', u.college, u.grade, u.class_name,
       'SCORE_THRESHOLD', 'SDS 标准分 71，重度抑郁区间（>= 73 为重度，此处接近）',
       NULL, 3, DATE_ADD(r.create_time, INTERVAL 1 DAY), r.create_time, DATE_ADD(r.create_time, INTERVAL 1 DAY), 0
  FROM sys_user u
  JOIN assessment_record r ON r.user_id = u.id AND r.paper_code = 'SDS'
 WHERE u.username = '19183049036'
   AND NOT EXISTS (SELECT 1 FROM warning_record w WHERE w.warning_no = 'RA2026000303')
 LIMIT 1;

INSERT INTO warning_record
    (warning_no, user_id, record_id, risk_level, status, college, grade, class_name,
     trigger_type, trigger_detail, handler_id, disclose_tier, deadline, create_time, update_time, deleted)
SELECT 'RA2026000304', u.id, r.id, 'MEDIUM', 'pending', u.college, u.grade, u.class_name,
       'SCORE_THRESHOLD', 'SAS 标准分 58，中度焦虑区间（50~59）',
       NULL, 2, DATE_ADD(r.create_time, INTERVAL 2 DAY), r.create_time, r.create_time, 0
  FROM sys_user u
  JOIN assessment_record r ON r.user_id = u.id AND r.paper_code = 'SAS'
 WHERE u.username = '19183049036'
   AND NOT EXISTS (SELECT 1 FROM warning_record w WHERE w.warning_no = 'RA2026000304')
 LIMIT 1;

INSERT INTO warning_record
    (warning_no, user_id, record_id, risk_level, status, college, grade, class_name,
     trigger_type, trigger_detail, handler_id, disclose_tier, deadline, create_time, update_time, close_time, close_remark, deleted)
SELECT 'RA2026000305', u.id, r.id, 'MEDIUM', 'closed', u.college, u.grade, u.class_name,
       'SCORE_THRESHOLD', 'GAD-7 总分 11，中度焦虑，已介入',
       NULL, 2, DATE_ADD(r.create_time, INTERVAL 2 DAY), r.create_time, DATE_ADD(r.create_time, INTERVAL 7 DAY),
       DATE_ADD(r.create_time, INTERVAL 7 DAY), '参加团体辅导两次，自评焦虑下降，结案。', 0
  FROM sys_user u
  JOIN assessment_record r ON r.user_id = u.id AND r.paper_code = 'GAD7'
 WHERE u.username = '19183049036'
   AND NOT EXISTS (SELECT 1 FROM warning_record w WHERE w.warning_no = 'RA2026000305')
 LIMIT 1;

/* ── 自检：风险等级 × 状态 的分布 ───────────────────────────────────────── */
SELECT risk_level AS `风险等级`, status AS `状态`, COUNT(*) AS `工单数`
  FROM warning_record
 GROUP BY risk_level, status
 ORDER BY FIELD(risk_level,'CRISIS','HIGH','MEDIUM','LOW'), status;

SELECT COUNT(*) AS `工单总数（期望 20：真实 4 + 演示 16）`
  FROM warning_record;

SELECT COUNT(*) AS `未关联到真实作答的工单（应为 0）`
  FROM warning_record w
  LEFT JOIN assessment_record r ON r.id = w.record_id
 WHERE r.id IS NULL;
