/* ============================================================================
   心语智护 —— 演示账号与学籍名单种子（SQL Server）　40_demo_seed.sql

   执行顺序：00 → 10 → 20 → 30 → **40**

   内容：
     sys_student_info   学籍名单（注册校验源）
     sys_user           登录账号（学生 2 个 + 辅导员 2 个）
     invite_code        辅导员激活码

   ⚠️ 本脚本**只造账号，不造测评数据**。
      学生的历史测评记录、预警工单由真实的测评流程产生（跑一遍三级筛查即可），
      这样演示时点进趋势图看到的每一条都对应一次真实作答，
      而不是一堆随机数。大规模造数（10 万学生 / 30 万记录）走
      BulkSeedRunner（@Profile("seed")），不在这个文件里。

   ⚠️ 演示密码统一 123456，库里存的是 BCrypt 哈希：
        $2a$10$pUJXw01Pg0D6nQLYW5JuSO/8eOv3wGEztBKd6ej2dj3SIMHJulOei
      BCrypt 自带随机盐，同一密码每次哈希都不同，**无法用肉眼核对**。
      这串值与 SeedHashTest.SEED_HASH 一致，该测试会断言它确实匹配 123456；
      改了这里而没改测试，构建就会失败。要换密码时用该测试重新生成。

   ⚠️ sys_student_info.gender 是 NVARCHAR(20) 而不是 INT（既有表结构如此），
      所以下面写成 '1'/'2' 字符串。后端 VO 会把它转成数字再下发 ——
      前端 StudentList.vue 用的是 `row.gender === 1` 严格比较，
      直接下发字符串会让所有学生都显示成"女"。
   ============================================================================ */

USE [db_xinyu_zhi_hu];
GO

SET NOCOUNT ON;
GO

/* ── 学籍名单 ──────────────────────────────────────────────────────────────
   两个演示账号的学号固定，不能改（前端 LoginView 的"一键填入"按钮与
   答辩剧本都写死了这两个值）。
   账号 A：大一新生，无任何测评记录 → 展示 el-empty 空状态与完整答题流程
   账号 B：大四学生，将产生历史测评与高危预警 → 展示趋势折线与干预闭环
   -------------------------------------------------------------------------- */

IF NOT EXISTS (SELECT 1 FROM sys_student_info WHERE student_no = N'20260101001')
INSERT INTO sys_student_info (student_no, real_name, college, major, grade, class_name, gender, status, create_time)
VALUES (N'20260101001', N'张明', N'临床医学院', N'临床医学', N'2026', N'临床医学2601班', N'1', 1, GETDATE());

IF NOT EXISTS (SELECT 1 FROM sys_student_info WHERE student_no = N'20230101001')
INSERT INTO sys_student_info (student_no, real_name, college, major, grade, class_name, gender, status, create_time)
VALUES (N'20230101001', N'李婷', N'临床医学院', N'临床医学', N'2023', N'临床医学2301班', N'2', 1, GETDATE());

-- 其余名单：用于演示"注册"流程（需学号 + 姓名一致）与辅导员的管辖范围
IF NOT EXISTS (SELECT 1 FROM sys_student_info WHERE student_no = N'20260101002')
INSERT INTO sys_student_info (student_no, real_name, college, major, grade, class_name, gender, status, create_time) VALUES
 (N'20260101002', N'王浩',   N'临床医学院',   N'临床医学',   N'2026', N'临床医学2601班', N'1', 1, GETDATE()),
 (N'20260101003', N'陈雨欣', N'临床医学院',   N'临床医学',   N'2026', N'临床医学2602班', N'2', 1, GETDATE()),
 (N'20230101002', N'刘子轩', N'临床医学院',   N'临床医学',   N'2023', N'临床医学2301班', N'1', 1, GETDATE()),
 (N'20230101003', N'赵思远', N'临床医学院',   N'临床医学',   N'2023', N'临床医学2302班', N'1', 1, GETDATE()),
 (N'20230201001', N'孙嘉怡', N'护理学院',     N'护理学',     N'2023', N'护理学2301班',   N'2', 1, GETDATE()),
 (N'20250201001', N'周梦琪', N'护理学院',     N'护理学',     N'2025', N'护理学2501班',   N'2', 1, GETDATE()),
 (N'20250301001', N'吴俊杰', N'公共卫生学院', N'预防医学',   N'2025', N'预防医学2501班', N'1', 1, GETDATE()),
 (N'20250401001', N'郑欣怡', N'药学院',       N'药学',       N'2025', N'药学2501班',     N'2', 1, GETDATE()),
 (N'20250501001', N'冯泽宇', N'医学影像学院', N'医学影像学', N'2025', N'影像2501班',     N'1', 1, GETDATE());
GO

/* ── 登录账号 ──────────────────────────────────────────────────────────────
   学生的 college/grade/class_name 是从学籍名单复制过来的快照。
   注册流程（AuthService.register）也是同样的复制逻辑。
   -------------------------------------------------------------------------- */

DECLARE @pwd NVARCHAR(200) = N'$2a$10$pUJXw01Pg0D6nQLYW5JuSO/8eOv3wGEztBKd6ej2dj3SIMHJulOei';

-- 演示学生 A：大一，空状态
IF NOT EXISTS (SELECT 1 FROM sys_user WHERE username = N'20260101001')
INSERT INTO sys_user (username, real_name, role, college, grade, class_name, password, student_no, major, status, create_time)
SELECT s.student_no, s.real_name, N'student', s.college, s.grade, s.class_name, @pwd, s.student_no, s.major, 1, GETDATE()
  FROM sys_student_info s WHERE s.student_no = N'20260101001';

-- 演示学生 B：大四，将产生历史数据
IF NOT EXISTS (SELECT 1 FROM sys_user WHERE username = N'20230101001')
INSERT INTO sys_user (username, real_name, role, college, grade, class_name, password, student_no, major, status, create_time)
SELECT s.student_no, s.real_name, N'student', s.college, s.grade, s.class_name, @pwd, s.student_no, s.major, 1, GETDATE()
  FROM sys_student_info s WHERE s.student_no = N'20230101001';

/* 预置辅导员：**password 留 NULL、status = 0**（未激活）。
   这是刻意的设计 —— SQL 脚本里不出现任何明文初始密码，
   要登录必须凭邀请码自设密码（POST /auth/counselor/activate）。
   答辩时这一点可以直接讲："预置账号也没有默认弱密码。" */
IF NOT EXISTS (SELECT 1 FROM sys_user WHERE username = N'counselor01')
INSERT INTO sys_user (username, real_name, role, college, grade, class_name, password, phone, status, create_time)
VALUES (N'counselor01', N'王静', N'counselor', N'临床医学院', NULL, NULL, NULL, N'13800000001', 0, GETDATE());

IF NOT EXISTS (SELECT 1 FROM sys_user WHERE username = N'counselor02')
INSERT INTO sys_user (username, real_name, role, college, grade, class_name, password, phone, status, create_time)
VALUES (N'counselor02', N'陈刚', N'counselor', N'护理学院', NULL, NULL, NULL, N'13800000002', 0, GETDATE());
GO

/* ── 邀请码 ────────────────────────────────────────────────────────────────
   grade 为 NULL = 该码激活的辅导员管辖全学院各年级（ScopeHelper 只在非空时才追加年级条件）。
   max_use 给 10 而不是 1：答辩现场可能要演示多次激活，用一次就废的码会在第二次演示时卡住。
   -------------------------------------------------------------------------- */

IF NOT EXISTS (SELECT 1 FROM invite_code WHERE code = N'XYZH-COUNSELOR-2026')
INSERT INTO invite_code (code, college, grade, max_use, used_count, expire_time, status, remark, create_time)
VALUES (N'XYZH-COUNSELOR-2026', N'临床医学院', NULL, 10, 0, DATEADD(YEAR, 1, GETDATE()), 1,
        N'演示用辅导员激活码（临床医学院，全年级）', GETDATE());

IF NOT EXISTS (SELECT 1 FROM invite_code WHERE code = N'XYZH-NURSE-2026')
INSERT INTO invite_code (code, college, grade, max_use, used_count, expire_time, status, remark, create_time)
VALUES (N'XYZH-NURSE-2026', N'护理学院', NULL, 10, 0, DATEADD(YEAR, 1, GETDATE()), 1,
        N'演示用辅导员激活码（护理学院，全年级）', GETDATE());
GO

/* ── 自检 ──────────────────────────────────────────────────────────────────
   期望：学籍 10 人；账号 4 个（2 学生已激活 + 2 辅导员待激活）；邀请码 2 条。
   -------------------------------------------------------------------------- */
SELECT N'学籍名单' AS 项, COUNT(*) AS 数量 FROM sys_student_info WHERE deleted = 0
UNION ALL SELECT N'登录账号', COUNT(*) FROM sys_user WHERE deleted = 0
UNION ALL SELECT N'　其中待激活辅导员', COUNT(*) FROM sys_user WHERE role = N'counselor' AND password IS NULL
UNION ALL SELECT N'邀请码', COUNT(*) FROM invite_code WHERE deleted = 0;

SELECT username AS 账号, real_name AS 姓名, role AS 角色, college AS 学院,
       CASE WHEN password IS NULL THEN N'待激活' ELSE N'已设密码' END AS 密码状态,
       status AS 状态
  FROM sys_user WHERE deleted = 0 ORDER BY role, username;
GO
