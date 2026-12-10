/* ============================================================================
   心语智护 —— 把演示学生重新分班，让"每个班只有 1 个人"消失　102_regroup_classes.sql

   ── 问题 ──
   前两批演示学生（95_seed 与 101_more）都是"一个学生一个班号"：
     classNo = k（1,2,3…），于是 10 个学生就有 10 个班，每班 1 人。
   实测：237 个班级，其中 236 个只有 1 名学生。
   辅导员端的「班级总览」是按 (学院, 年级, 班级) 分组的，
   每班 1 人会让人一眼看出数据是拼出来的。

   ── 改法 ──
   只动**演示学生**（登录名以 139 开头的 11 位手机号），
   按 (学院, 年级) 重新编号：每 3 人一个班。
     · 学院 + 年级下 1~3 人 → 01 班
     ·                     4~6 人 → 02 班
   班级名格式与现有数据一致：专业 + 年级后两位 + 两位班号 + "班"
     例：计算机科学与技术 + 23 + 01 + 班 = 计算机科学与技术2301班

   ⚠️ 三张表要一起改，否则会不一致：
     · sys_user.class_name           —— 学生档案、班级总览的数据源
     · sys_student_info.class_name   —— 学籍名册
     · assessment_record.class_name  —— 测评记录上的**归属快照**
       历史快照理论上不该改，但这里改的是"演示数据本身的班级归属"，
       不改会出现"学生档案显示 01 班、测评详情显示 11 班"的自相矛盾。

   ⚠️ 不动的数据：
     · 学号型账号（20260101001、20230101001 等）—— 那是原始演示数据，
       本来就在"软件工程2301班"这类像样的班里
     · 非演示账号（自助注册的 191xxxx、159xxxx 等）

   ⚠️ 幂等：按 (学院,年级) 的 id 排序重新编号，重复执行结果相同。
       ⚠️ 但**新增学生后重跑会改变已有学生的班号** —— 这是有意的：
          目标是"分布均匀"，不是"稳定不变"。

   执行：mysql -u root -p --default-character-set=utf8mb4 db_xinyu_zhi_hu < 102_regroup_classes.sql
   ============================================================================ */

USE `db_xinyu_zhi_hu`;
/* ⚠️ 连排序规则一起设（不只是 SET NAMES utf8mb4）：
   MySQL 8.0 的连接默认 collation 是 utf8mb4_0900_ai_ci，库表是 utf8mb4_unicode_ci，
   两者比较会抛 ERROR 1267 Illegal mix of collations。 */
SET NAMES utf8mb4 COLLATE utf8mb4_unicode_ci;

/* ── 0. 改前：每班人数的分布 ────────────────────────────────────────────── */
SELECT '── 改前：每班人数分布 ──' AS `阶段`;
SELECT cnt AS `每班人数`, COUNT(*) AS `班级数`
  FROM (SELECT college, class_name, COUNT(*) AS cnt
          FROM sys_user
         WHERE role = 'student' AND class_name IS NOT NULL
         GROUP BY college, class_name) t
 GROUP BY cnt ORDER BY cnt;

/* ── 1. 重算演示学生的班名 ────────────────────────────────────────────────
   用窗口函数按 (学院, 年级) 分区、按 id 排序编号，每 3 人换一个班。 */
UPDATE sys_user u
  JOIN (
        SELECT id,
               CONCAT(
                   IFNULL(major, ''),
                   SUBSTRING(grade, 3, 2),
                   LPAD(1 + ((ROW_NUMBER() OVER (PARTITION BY college, grade ORDER BY id) - 1) DIV 3), 2, '0'),
                   '班'
               ) AS new_class
          FROM sys_user
         WHERE role = 'student'
           AND username LIKE '139%'
           AND CHAR_LENGTH(username) = 11
           AND college IS NOT NULL
           AND grade IS NOT NULL
       ) t ON t.id = u.id
   SET u.class_name = t.new_class;

/* ── 2. 同步学籍名册 ────────────────────────────────────────────────────── */
UPDATE sys_student_info s
  JOIN sys_user u ON u.student_no = s.student_no
   SET s.class_name = u.class_name
 WHERE u.role = 'student'
   AND u.username LIKE '139%'
   AND CHAR_LENGTH(u.username) = 11;

/* ── 3. 同步测评记录上的归属快照 ────────────────────────────────────────── */
UPDATE assessment_record r
  JOIN sys_user u ON u.id = r.user_id
   SET r.class_name = u.class_name
 WHERE u.role = 'student'
   AND u.username LIKE '139%'
   AND CHAR_LENGTH(u.username) = 11;

/* ── 4. 自检 ────────────────────────────────────────────────────────────── */
SELECT '── 改后：每班人数分布（应集中在 2~3 人）──' AS `阶段`;
SELECT cnt AS `每班人数`, COUNT(*) AS `班级数`
  FROM (SELECT college, class_name, COUNT(*) AS cnt
          FROM sys_user
         WHERE role = 'student' AND class_name IS NOT NULL
         GROUP BY college, class_name) t
 GROUP BY cnt ORDER BY cnt;

SELECT '── 抽样：计算机学院的班级 ──' AS `阶段`;
SELECT class_name AS `班级`, COUNT(*) AS `人数`
  FROM sys_user
 WHERE role = 'student' AND college = '计算机学院' AND class_name IS NOT NULL
 GROUP BY class_name ORDER BY class_name;

SELECT '── 一致性：三张表的班级是否对得上（应为 0）──' AS `阶段`;
SELECT COUNT(*) AS `不一致数`
  FROM sys_user u
  JOIN sys_student_info s ON s.student_no = u.student_no
 WHERE u.role = 'student'
   AND u.username LIKE '139%'
   AND CHAR_LENGTH(u.username) = 11
   AND IFNULL(u.class_name, '') <> IFNULL(s.class_name, '');