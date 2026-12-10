/* ============================================================================
   心语智护 —— 收窄「可注册范围」到真的有学生的学院（MySQL 8）
   90_prune_empty_scopes.sql

   ── 这个脚本解决什么问题 ──
   新注册的辅导员登录后可能看到一个**全空的系统**：
   数据大屏学生总数 0、学院分布空、风险分布空、趋势空，工作台与学生档案也是空的。
   原因不是 bug，而是他注册时选的 (学院, 年级) 范围里**没有任何学生账号**，
   而辅导员的全部可见数据都靠这个范围过滤（ScopeHelper）。

   实测：服务器上有 7 个「学院/年级」组合是"学籍库里有名册、但一个账号都没有"：
       临床医学院 2023 / 2026、护理学院 2023 / 2025、
       公共卫生学院 2025、医学影像学院 2025、药学院 2025

   其中「临床医学院」那 4 行是**换院系之前的遗留**：项目后来把演示账号整体
   从「临床医学院 / 临床医学」换到了「计算机学院 / 软件工程」，
   sql/40_demo_seed.sql 也跟着改了，但 sys_student_info 里旧行没被清理。

   ── 这个脚本做两件事 ──
     ① 删除 sys_student_info 中「该学院+年级下没有任何学生账号」的行
     ② 删除 sys_class_option 中「该学院下没有任何学生账号」的行
        （它是注册页三级联动的数据源，23 个学院里有 20 个没有学生）

   两件事用同一条判据：**这个学院下有没有学生账号**。

   ⚠️ 为什么要一起改 sys_class_option ──
   只看 sys_student_info 是不够的：辅导员注册校验只查学籍库，而**注册表单的
   学院选项来自 sys_class_option**。只删学籍行的话，表单仍会列出 20 个必然
   踩空的学院，问题只是从"能选到空范围"变成"选了才被拒"。
   两张表都收窄后，表单上能选的学院与真有学生的学院一致。

   ⚠️⚠️ 这是**破坏性操作**，会删掉 9 行学籍 + 672 行班级选项。
        执行前请确认已有备份（部署时用的是）：
            mysqldump ... db_xinyu_zhi_hu sys_student_info sys_class_option > backup.sql
        脚本本身是幂等的（用 NOT EXISTS 判据，删过再跑不会多删），
        但它**不会**帮你恢复。

   ── 删掉之后哪些范围还能注册 ──
        计算机学院  2023 / 2024 / 2025 / 2026
        外国语学院  2024
        法学院      2025
   即"真有学生账号的 3 个学院"。这也让注册页的学院下拉从 23 项变成 3 项 ——
   对一个只有 6 个真实学生的演示环境来说，这个数字才是诚实的。

   执行：mysql -u root -p --default-character-set=utf8mb4 db_xinyu_zhi_hu < 90_prune_empty_scopes.sql
   ============================================================================ */

USE `db_xinyu_zhi_hu`;
SET NAMES utf8mb4;

/* ── 执行前的现状 ────────────────────────────────────────────────────────── */
SELECT '── 改动前 ──' AS `阶段`;
SELECT s.college AS `学院`, s.grade AS `年级`, COUNT(*) AS `学籍行数`,
       (SELECT COUNT(*) FROM sys_user u
         WHERE u.role = 'student' AND u.college = s.college AND u.grade = s.grade) AS `学生账号数`
  FROM sys_student_info s
 GROUP BY s.college, s.grade
 ORDER BY `学生账号数`, s.college, s.grade;

SELECT COUNT(DISTINCT college) AS `class_option 学院数`, COUNT(*) AS `班级数` FROM sys_class_option;

/* ── ① 删除「整行所属学院+年级没有任何学生账号」的学籍行 ──────────────────── */
/*
   ⚠️ 判据是"该学院+年级下有没有学生账号"，而不是"这一行有没有对应账号"。
      两者的差别很关键：同一个年级下只要有一个学生注册了，
      这个年级的名册就该完整保留（其余同学还要用它来注册）。
      按行判定会把"还没注册的同学"一并删掉，那些人就再也注册不了了。

   ⚠️ 用 NOT EXISTS 而不是 NOT IN：子查询若返回 NULL，NOT IN 的结果是
      NULL（不是 true），会**一行都删不掉且不报错**。
      NOT EXISTS 没有这个陷阱。
*/
DELETE s FROM sys_student_info s
 WHERE NOT EXISTS (
        SELECT 1 FROM sys_user u
         WHERE u.role = 'student'
           AND u.college = s.college
           AND u.grade = s.grade
 );

/* ── ② 删除「该学院下没有任何学生账号」的班级选项 ────────────────────────── */
/*
   学院粒度的判据（不带年级）：班级选项是按"学院 + 年级 + 班级"三级联动用的，
   若学院整体没有学生，它的所有年级都不该出现在表单里。
   若只按 (学院, 年级) 删，同一个学院会既出现在表单里（有的年级有学生）
   又不出现（有的年级没有），三级联动会表现得很怪异。

   同样用 NOT EXISTS 而非 NOT IN。
*/
DELETE o FROM sys_class_option o
 WHERE NOT EXISTS (
        SELECT 1 FROM sys_user u
         WHERE u.role = 'student'
           AND u.college = o.college
 );

/* ── 执行后的结果 ────────────────────────────────────────────────────────── */
SELECT '' AS ``;
SELECT '── 改动后：可注册的学院/年级 ──' AS `阶段`;
SELECT s.college AS `学院`, s.grade AS `年级`, COUNT(*) AS `学籍行数`,
       (SELECT COUNT(*) FROM sys_user u
         WHERE u.role = 'student' AND u.college = s.college AND u.grade = s.grade) AS `学生账号数`
  FROM sys_student_info s
 GROUP BY s.college, s.grade
 ORDER BY s.college, s.grade;

SELECT COUNT(DISTINCT college) AS `class_option 学院数`, COUNT(*) AS `班级数` FROM sys_class_option;

/* ── 一致性自检：三张表的学院应当完全对齐 ────────────────────────────────── */
/*
   期望：下面三条都返回 0 行。
   任何一条非空都说明还有"表单能选、但选了会空"或"学籍里有、表单里没有"的范围。
*/
SELECT '⚠️ 有学籍但无账号的学院（应为空）' AS `检查项`;
SELECT DISTINCT s.college AS `学院`
  FROM sys_student_info s
 WHERE NOT EXISTS (SELECT 1 FROM sys_user u WHERE u.role = 'student' AND u.college = s.college);

SELECT '⚠️ 有班级选项但无账号的学院（应为空）' AS `检查项`;
SELECT DISTINCT o.college AS `学院`
  FROM sys_class_option o
 WHERE NOT EXISTS (SELECT 1 FROM sys_user u WHERE u.role = 'student' AND u.college = o.college);

SELECT '⚠️ 有账号但学籍库没有对应学院的（应为空）' AS `检查项`;
SELECT DISTINCT u.college AS `学院`
  FROM sys_user u
 WHERE u.role = 'student'
   AND NOT EXISTS (SELECT 1 FROM sys_student_info s WHERE s.college = u.college);

/* ── 第三步：保住已有学生的班级不被删掉 ──────────────────────────────────── */
/*
   ⚠️ 这一条是**防御性检查**，不是修改：删 class_option 用的是"学院整体没学生"
   的判据，理论上不会删掉有学生的班级。但学生会话档案里的 class_name 必须能在
   class_option 中找到，否则注册表单的三级联动会出现"班级在学籍里、但下拉选不到"。
   这里显式列出"学生所在班级但不在 class_option 里"的情况，非空就要手工补。
*/
SELECT '⚠️ 学生所在班级不在 class_option 中的（应为空）' AS `检查项`;
SELECT DISTINCT u.college AS `学院`, u.grade AS `年级`, u.class_name AS `班级`
  FROM sys_user u
 WHERE u.role = 'student'
   AND u.class_name IS NOT NULL
   AND NOT EXISTS (
        SELECT 1 FROM sys_class_option o
         WHERE o.college = u.college AND o.class_name = u.class_name
   );
