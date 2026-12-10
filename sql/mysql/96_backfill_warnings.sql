/* ============================================================================
   心语智护 —— 按测评结果补齐预警工单（自动生成，勿手工编辑）

   由 scripts/gen-warnings-from-assessments.ps1 生成。

   ── 解决的问题 ──
   系统设计是「测评超阈值 → 自动建工单」，但演示数据是直接插库造的，
   只写了测评记录、没建工单。结果是：学生档案显示「高风险」，
   而同一个辅导员的大屏显示「累计预警 0」—— 两处数据源不同导致的矛盾。

   ── 生成规则 ──
   每个「测评会话」一条工单（一次测评触发一次处置，不是每个量表一条）。
   风险等级取该会话最高档；触发类型与详情按实际分数反推：
     crisis_flag=1 → CSSRS；GAD7>=15 → GAD7 条目；
     PHQ9>=15 → SCORE_THRESHOLD；SDS/SAS 重度区间 → SCORE_THRESHOLD
   ⚠️ trigger_type 只用现有工单已出现过的三种取值，不引入新值 ——
      编一个新取值会让前端的图标/文案映射落到未验证的默认分支。

   ⚠️ 幂等：按 (user_id, record_id) 判重，重跑不会重复生成。
   ============================================================================ */

USE `db_xinyu_zhi_hu`;
SET NAMES utf8mb4;

INSERT INTO warning_record
    (warning_no, user_id, record_id, risk_level, status, college, grade, class_name,
     trigger_type, trigger_detail, handler_id, disclose_tier, deadline, create_time, update_time, deleted)
SELECT
    CONCAT('RA2026D', LPAD(t.rn, 6, '0')),
    t.user_id,
    t.record_id,
    t.risk_level,
    'pending',
    t.college,
    t.grade,
    t.class_name,
    CASE WHEN t.crisis_flag = 1 THEN 'CSSRS' ELSE 'SCORE_THRESHOLD' END,
    CASE
        WHEN t.crisis_flag = 1
            THEN 'C-SSRS 阳性（危机条目），已触发危机响应'
        WHEN t.paper_code = 'GAD7'
            THEN CONCAT('GAD-7 总分 ', t.total_score, ' 分，达到高风险阈值（>= 15）')
        WHEN t.paper_code = 'PHQ9'
            THEN CONCAT('PHQ-9 总分 ', t.total_score, ' 分，达到高风险阈值（>= 15）')
        WHEN t.paper_code = 'SDS'
            THEN CONCAT('SDS 标准分 ', t.standard_score, '，处于重度抑郁区间（>= 73）')
        WHEN t.paper_code = 'SAS'
            THEN CONCAT('SAS 标准分 ', t.standard_score, '，处于重度焦虑区间（>= 70）')
        ELSE '测评结果超出阈值'
    END,
    (SELECT c.id FROM sys_user c
      WHERE c.role = 'counselor' AND c.college = t.college AND c.password IS NOT NULL
        AND (c.grade IS NULL OR c.grade = t.grade)
      ORDER BY (c.grade IS NOT NULL) DESC, c.id LIMIT 1),
    CASE WHEN t.risk_level = 'CRISIS' THEN 3 ELSE 3 END,
    DATE_ADD(t.create_time, INTERVAL 1 DAY),
    t.create_time,
    t.create_time,
    0
  FROM (
        SELECT ROW_NUMBER() OVER (ORDER BY s.user_id, s.session_no) AS rn,
               r.id AS record_id, r.user_id, r.risk_level, r.college, r.grade, r.class_name,
               r.paper_code, r.total_score, r.standard_score, r.crisis_flag, r.create_time
          FROM (
                SELECT DISTINCT r0.user_id, r0.session_no
                  FROM assessment_record r0
                  JOIN sys_user u0 ON u0.id = r0.user_id
                 WHERE u0.role = 'student'
                   AND r0.risk_level IN ('CRISIS', 'HIGH')
                   AND r0.session_no IS NOT NULL
                   -- 该会话还没有工单（按会话级判重）
                   AND NOT EXISTS (
                        SELECT 1 FROM warning_record w0
                         JOIN assessment_record rr ON rr.id = w0.record_id
                         WHERE w0.user_id = r0.user_id AND rr.session_no = r0.session_no
                   )
               ) s
          JOIN assessment_record r
            ON r.user_id = s.user_id AND r.session_no = s.session_no
           AND r.risk_level IN ('CRISIS', 'HIGH')
           AND r.id = (
                SELECT r3.id FROM assessment_record r3
                 WHERE r3.user_id = s.user_id AND r3.session_no = s.session_no
                   AND r3.risk_level IN ('CRISIS', 'HIGH')
                 ORDER BY FIELD(r3.risk_level, 'CRISIS', 'HIGH'), r3.id
                 LIMIT 1
           )
       ) t
 WHERE t.college IS NOT NULL;

/* ── 自检：各学院工单数（应每个学院都有）── */
SELECT college AS `学院`, COUNT(*) AS `工单数`,
       SUM(status='pending') AS `待处理`, SUM(status='following') AS `跟进中`
  FROM warning_record GROUP BY college ORDER BY `工单数` DESC, college;

/* ── 自检：全库工单风险分布 ── */
SELECT risk_level AS `风险等级`, COUNT(*) AS `工单数` FROM warning_record GROUP BY risk_level ORDER BY FIELD(risk_level,'CRISIS','HIGH','MEDIUM','LOW');
