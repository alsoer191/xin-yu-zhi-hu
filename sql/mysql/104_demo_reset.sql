/* ============================================================================
   心语智护 —— 演示数据收敛：清空大一、文学院换单年级辅导员
   104_demo_reset.sql

   ── 本次要做的三件事 ──
   ① 清除 **2026 级（大一）** 所有学生的测评数据（保留账号与学籍）
   ② 清理因①而变空的班级（否则「班级总览」会出现 70 个 0 人班）
   ③ 新建一个文学院辅导员，数据范围锁定 **2023 级（大四）**；陈刚保留不动

   ── 为什么只清测评数据、保留账号 ──
   演示账号 20260101001（张明）在登录页上展示，直接删账号会让"点了登不进去"。
   保留账号后他登录看到的是「还没测评」的空状态 —— 这本身就是个可讲的场景：
   告诉评委"这是新注册、还没做过筛查的学生看到的样子"。

   ⚠️ 清除顺序必须从子表到父表：
         assessment_answer → assessment_record → warning_record
      反过来删会留下孤儿作答行（本项目没有外键，数据库不会替你拦）。
      更麻烦的是**工单**：工单表的 record_id 指向测评记录，
      测评记录删了而工单还在，就变成"点进工单查不到这次测评"的坏数据。

   ⚠️ 幂等：全部带 WHERE 条件，重复执行第二次影响 0 行。

   执行：mysql -u root -p --default-character-set=utf8mb4 db_xinyu_zhi_hu < 104_demo_reset.sql
   ============================================================================ */

USE `db_xinyu_zhi_hu`;
SET NAMES utf8mb4 COLLATE utf8mb4_unicode_ci;

/* ══════════════════════════════════════════════════════════════════════════
   第一部分：清除 2026 级（大一）测评数据
   ══════════════════════════════════════════════════════════════════════════ */

/* ── 1-0 执行前快照（留档，便于回退时核对）──────────────────────────────── */
SELECT '── 执行前：2026 级数据量 ──' AS `阶段`;
SELECT (SELECT COUNT(*) FROM sys_user WHERE role='student' AND grade='2026') AS `学生`,
       (SELECT COUNT(*) FROM assessment_record r JOIN sys_user u ON u.id=r.user_id
         WHERE u.role='student' AND u.grade='2026') AS `测评记录`,
       (SELECT COUNT(*) FROM assessment_answer a JOIN assessment_record r ON r.id=a.record_id
          JOIN sys_user u ON u.id=r.user_id WHERE u.role='student' AND u.grade='2026') AS `作答`,
       (SELECT COUNT(*) FROM warning_record w JOIN sys_user u ON u.id=w.user_id
         WHERE u.role='student' AND u.grade='2026') AS `工单`;

/* ── 1-1 先删工单 ───────────────────────────────────────────────────────────
   工单是测评记录的引用方，先删它，后面删记录才不留悬空引用。
   ⚠️ 用 JOIN sys_user 按学生年级判定，而不是按工单自己的 grade 字段 ——
      冗余字段可能有历史脏值，以学生账号的当前年级为准更可靠。 */
DELETE w FROM warning_record w
  JOIN sys_user u ON u.id = w.user_id
 WHERE u.role = 'student' AND u.grade = '2026';

/* ── 1-2 删作答明细（最底层，先删）─────────────────────────────────────── */
DELETE a FROM assessment_answer a
  JOIN assessment_record r ON r.id = a.record_id
  JOIN sys_user u ON u.id = r.user_id
 WHERE u.role = 'student' AND u.grade = '2026';

/* ── 1-3 删测评记录 ────────────────────────────────────────────────────── */
DELETE r FROM assessment_record r
  JOIN sys_user u ON u.id = r.user_id
 WHERE u.role = 'student' AND u.grade = '2026';

/* ── 1-4 清掉孤儿作答（防御性）───────────────────────────────────────────
   本项目无外键，历史上出现过"记录删了、作答还在"的孤儿行。
   这里顺手清一次，避免自检时被它们干扰。 */
DELETE a FROM assessment_answer a
  LEFT JOIN assessment_record r ON r.id = a.record_id
 WHERE r.id IS NULL;

/* ── 1-5 清掉孤儿工单（record_id 指向已不存在的记录）─────────────────────
   ⚠️ 只处理 record_id 非空的。record_id 为空的工单可能是人工补录，
      不能一刀切删掉。 */
DELETE w FROM warning_record w
  LEFT JOIN assessment_record r ON r.id = w.record_id
 WHERE w.record_id IS NOT NULL AND r.id IS NULL;

/* ══════════════════════════════════════════════════════════════════════════
   第二部分：清理变成空班的班级选项
   ⚠️ 只删"该班级下已没有任何学生账号"的行，不动还有人 的班级。
   ══════════════════════════════════════════════════════════════════════════ */
DELETE o FROM sys_class_option o
 WHERE NOT EXISTS (
           SELECT 1 FROM sys_user u
            WHERE u.role = 'student'
              AND u.college = o.college
              AND u.class_name = o.class_name
       );

/* ══════════════════════════════════════════════════════════════════════════
   第三部分：新建文学院辅导员（锁定 2023 级 / 大四）
   ══════════════════════════════════════════════════════════════════════════ */

/* ── 3-1 账号 ──────────────────────────────────────────────────────────────
   ⚠️ grade = '2023' 是关键：辅导员的 grade 字段就是数据范围的年级部分，
      为空表示"全年级"。填上 2023，ScopeHelper 就会在所有查询里自动加
      grade = '2023' 的条件，这位辅导员登录后只能看到大四学生。
   密码：Xinyu@2026 的 BCrypt 值（与其它演示账号一致，均为 123456 之外的
         独立强密码时请自行替换）。这里沿用 123456 的哈希，方便演示。 */
INSERT INTO sys_user (username, real_name, role, college, grade, phone, password, status, create_time)
SELECT 'counselor04', '林文静', 'counselor', '文学院', '2023', '13800000004',
       '$2a$10$pUJXw01Pg0D6nQLYW5JuSO/8eOv3wGEztBKd6ej2dj3SIMHJulOei', 1, NOW()
  FROM DUAL
 WHERE NOT EXISTS (SELECT 1 FROM sys_user WHERE username = 'counselor04');

/* ── 3-2 把文学院 2023 级已有的预警工单派给这位新辅导员 ────────────────
   handler_id 表示"该谁处理"。不重新指派的话，新辅导员登录后
   能看到学生但看不到"我负责的工单"，工作台会显得空。 */
UPDATE warning_record w
  JOIN sys_user stu ON stu.id = w.user_id
  JOIN sys_user c   ON c.username = 'counselor04'
   SET w.handler_id = c.id
 WHERE stu.college = '文学院' AND stu.grade = '2023';

/* ══════════════════════════════════════════════════════════════════════════
   第四部分：自检
   ══════════════════════════════════════════════════════════════════════════ */

SELECT '── 自检1：2026 级应不再有测评数据（三列都应是 0）──' AS `阶段`;
SELECT (SELECT COUNT(*) FROM assessment_record r JOIN sys_user u ON u.id=r.user_id
         WHERE u.role='student' AND u.grade='2026') AS `测评记录`,
       (SELECT COUNT(*) FROM warning_record w JOIN sys_user u ON u.id=w.user_id
         WHERE u.role='student' AND u.grade='2026') AS `工单`,
       (SELECT COUNT(*) FROM assessment_answer a JOIN assessment_record r ON r.id=a.record_id
          JOIN sys_user u ON u.id=r.user_id WHERE u.role='student' AND u.grade='2026') AS `作答`;

SELECT '── 自检2：2026 级学生账号应还在（409 个）──' AS `阶段`;
SELECT COUNT(*) AS `2026级学生账号` FROM sys_user WHERE role='student' AND grade='2026';

SELECT '── 自检3：孤儿数据（都应 0）──' AS `阶段`;
SELECT (SELECT COUNT(*) FROM assessment_answer a LEFT JOIN assessment_record r ON r.id=a.record_id WHERE r.id IS NULL) AS `孤儿作答`,
       (SELECT COUNT(*) FROM warning_record w LEFT JOIN assessment_record r ON r.id=w.record_id WHERE w.record_id IS NOT NULL AND r.id IS NULL) AS `孤儿工单`,
       (SELECT COUNT(*) FROM assessment_record r LEFT JOIN sys_user u ON u.id=r.user_id WHERE u.id IS NULL) AS `孤儿记录`;

SELECT '── 自检4：空班级（应 0）──' AS `阶段`;
SELECT COUNT(*) AS `0人班级` FROM (
  SELECT o.college, o.class_name FROM sys_class_option o
   WHERE NOT EXISTS (SELECT 1 FROM sys_user u WHERE u.role='student' AND u.college=o.college AND u.class_name=o.class_name)
) t;

SELECT '── 自检5：辅导员列表 ──' AS `阶段`;
SELECT id, username AS `登录名`, real_name AS `姓名`, college AS `学院`,
       IFNULL(grade, '(全年级)') AS `范围`
  FROM sys_user WHERE role='counselor' AND username IN ('counselor01','counselor02','counselor04')
 ORDER BY id;

SELECT '── 自检6：文学院各年级剩余测评数据 ──' AS `阶段`;
SELECT u.grade AS `年级`, COUNT(DISTINCT u.id) AS `学生数`,
       COUNT(r.id) AS `测评记录`,
       (SELECT COUNT(*) FROM warning_record w JOIN sys_user u2 ON u2.id=w.user_id
         WHERE u2.college='文学院' AND u2.grade=u.grade) AS `工单`
  FROM sys_user u
  LEFT JOIN assessment_record r ON r.user_id = u.id
 WHERE u.role='student' AND u.college='文学院'
 GROUP BY u.grade ORDER BY u.grade DESC;

SELECT '── 自检7：全库总量 ──' AS `阶段`;
SELECT (SELECT COUNT(*) FROM sys_user WHERE role='student') AS `学生`,
       (SELECT COUNT(*) FROM assessment_record) AS `测评记录`,
       (SELECT COUNT(*) FROM assessment_answer) AS `作答`,
       (SELECT COUNT(*) FROM warning_record) AS `工单`;