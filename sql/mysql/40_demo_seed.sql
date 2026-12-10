/* ============================================================================
   心语智护 —— 演示账号与学籍名单种子（MySQL 8）　40_demo_seed.sql

   执行顺序：00 → 20 → 30 → 40 → 70_class_option → 70_knowledge_schema → 80
   字符集要求：库与表必须是 utf8mb4（见 00_base_tables.sql 的建库语句）

   ⚠️⚠️ 本文件是**手工改写**的，不在 scripts/convert-sql-to-mysql.ps1 的
        自动转换范围内（已加入该脚本的 $manualFiles 列表）。
        重跑那个转换器**不应**覆盖它；若发现它被覆盖成机械版本，
        说明 $manualFiles 列表被改动过 —— 机械版在 MySQL 上跑不通，
        原因见下面三处差异。

   ── 与 SQL Server 版的差异（三处，都不是简单替换能解决的）──

   ① 守卫式 INSERT 要改写
      SQL Server 支持：
          IF NOT EXISTS (SELECT 1 FROM t WHERE k = 'v') INSERT INTO t ... VALUES (...);
      MySQL **不支持** IF 作为独立语句（只能在存储过程/函数里用）。
      等价的 MySQL 写法有两种，本文件按情况分别使用：
        · 纯常量插入 → INSERT ... SELECT ... FROM DUAL WHERE NOT EXISTS (...)
        · 从别的表查数据插入 → 把 NOT EXISTS 直接并进原有 WHERE（更自然，也少一次扫描）

   ② 变量声明要去掉
      SQL Server:  DECLARE @pwd VARCHAR(200) = '...';
      MySQL 的 DECLARE 同样只能在存储过程里用。
      这里把密码哈希写成字面量重复使用。虽然是重复，但比为了一个变量
      包一层存储过程更简单 —— 而且这个脚本只在部署时跑一次。

   ③ DATE_ADD 的参数顺序与 SQL Server 的 DATEADD 相反
      SQL Server:  DATEADD(YEAR, 1, GETDATE())       —— (单位, 数量, 日期)
      MySQL:       DATE_ADD(NOW(), INTERVAL 1 YEAR)  —— (日期, INTERVAL 数量 单位)
      照抄会语法错误。转换器处理不了这种"参数换位"，所以必须手工写。

   ⚠️ 自检 SELECT 要给别名：MySQL 不允许中文列名不加反引号，
      且 UNION 的列名以第一段为准。本文件统一用 AS `...`。

   ⚠️ 本脚本**只造账号，不造测评数据**。
      学生的历史测评记录、预警工单由真实的测评流程产生（跑一遍三级筛查即可），
      这样演示时点进趋势图看到的每一条都对应一次真实作答，而不是一堆随机数。

   ⚠️ 演示密码统一 123456，库里存的是 BCrypt 哈希：
        $2a$10$pUJXw01Pg0D6nQLYW5JuSO/8eOv3wGEztBKd6ej2dj3SIMHJulOei
      BCrypt 自带随机盐，同一密码每次哈希都不同，**无法用肉眼核对**。
      这串值与 SeedHashTest.SEED_HASH 一致，该测试会断言它确实匹配 123456；
      改了这里而没改测试，构建就会失败。要换密码时用该测试重新生成。

   ⚠️ sys_student_info.gender 是 VARCHAR(20) 而不是 INT（既有表结构如此），
      所以下面写成 '1'/'2' 字符串。后端 VO 会把它转成数字再下发 ——
      前端 StudentList.vue 用的是 `row.gender === 1` 严格比较，
      直接下发字符串会让所有学生都显示成"女"。
   ============================================================================ */

/* ── 学籍名单 ──────────────────────────────────────────────────────────────
   两个演示账号的学号固定，不能改（前端 LoginView 的"一键填入"按钮与
   答辩剧本都写死了这两个值）。
   账号 A：大一新生，无任何测评记录 → 展示 el-empty 空状态与完整答题流程
   账号 B：大四学生，将产生历史测评与高危预警 → 展示趋势折线与干预闭环
   -------------------------------------------------------------------------- */

INSERT INTO sys_student_info (student_no, real_name, college, major, grade, class_name, gender, status, create_time)
SELECT '20260101001', '张明', '计算机学院', '软件工程', '2026', '软件工程2601班', '1', 1, NOW() FROM DUAL
 WHERE NOT EXISTS (SELECT 1 FROM sys_student_info WHERE student_no = '20260101001');

INSERT INTO sys_student_info (student_no, real_name, college, major, grade, class_name, gender, status, create_time)
SELECT '20230101001', '李婷', '计算机学院', '软件工程', '2023', '软件工程2301班', '2', 1, NOW() FROM DUAL
 WHERE NOT EXISTS (SELECT 1 FROM sys_student_info WHERE student_no = '20230101001');

-- 其余名单：用于演示"注册"流程（需学号 + 姓名一致）与辅导员的管辖范围
-- 多行插入要拆成多个 SELECT ... UNION ALL，每行各带自己的 NOT EXISTS 条件
INSERT INTO sys_student_info (student_no, real_name, college, major, grade, class_name, gender, status, create_time)
SELECT '20260101002', '王浩',   '计算机学院',   '软件工程',   '2026', '软件工程2601班', '1', 1, NOW() FROM DUAL
 WHERE NOT EXISTS (SELECT 1 FROM sys_student_info WHERE student_no = '20260101002')
UNION ALL
SELECT '20260101003', '陈雨欣', '计算机学院',   '软件工程',   '2026', '软件工程2602班', '2', 1, NOW() FROM DUAL
 WHERE NOT EXISTS (SELECT 1 FROM sys_student_info WHERE student_no = '20260101003')
UNION ALL
SELECT '20230101002', '刘子轩', '计算机学院',   '软件工程',   '2023', '软件工程2301班', '1', 1, NOW() FROM DUAL
 WHERE NOT EXISTS (SELECT 1 FROM sys_student_info WHERE student_no = '20230101002')
UNION ALL
SELECT '20230101003', '赵思远', '计算机学院',   '软件工程',   '2023', '软件工程2302班', '1', 1, NOW() FROM DUAL
 WHERE NOT EXISTS (SELECT 1 FROM sys_student_info WHERE student_no = '20230101003')
UNION ALL
SELECT '20230201001', '孙嘉怡', '护理学院',     '护理学',     '2023', '护理学2301班',   '2', 1, NOW() FROM DUAL
 WHERE NOT EXISTS (SELECT 1 FROM sys_student_info WHERE student_no = '20230201001')
UNION ALL
SELECT '20250201001', '周梦琪', '护理学院',     '护理学',     '2025', '护理学2501班',   '2', 1, NOW() FROM DUAL
 WHERE NOT EXISTS (SELECT 1 FROM sys_student_info WHERE student_no = '20250201001')
UNION ALL
SELECT '20250301001', '吴俊杰', '公共卫生学院', '预防医学',   '2025', '预防医学2501班', '1', 1, NOW() FROM DUAL
 WHERE NOT EXISTS (SELECT 1 FROM sys_student_info WHERE student_no = '20250301001')
UNION ALL
SELECT '20250401001', '郑欣怡', '药学院',       '药学',       '2025', '药学2501班',     '2', 1, NOW() FROM DUAL
 WHERE NOT EXISTS (SELECT 1 FROM sys_student_info WHERE student_no = '20250401001')
UNION ALL
SELECT '20250501001', '冯泽宇', '医学影像学院', '医学影像学', '2025', '影像2501班',     '1', 1, NOW() FROM DUAL
 WHERE NOT EXISTS (SELECT 1 FROM sys_student_info WHERE student_no = '20250501001');

/* ── 登录账号 ──────────────────────────────────────────────────────────────
   学生的 college/grade/class_name 是从学籍名单复制过来的快照。
   注册流程（AuthService.register）也是同样的复制逻辑。

   NOT EXISTS 直接并进 WHERE：原来的查询已经有 `s.student_no = 'xxx'` 这个条件，
   再叠一个 NOT EXISTS 比套一层 SELECT ... FROM DUAL 更自然，也少扫一次表。
   -------------------------------------------------------------------------- */

INSERT INTO sys_user (username, real_name, role, college, grade, class_name, password, phone, student_no, major, status, create_time)
SELECT s.student_no, s.real_name, 'student', s.college, s.grade, s.class_name,
       '$2a$10$pUJXw01Pg0D6nQLYW5JuSO/8eOv3wGEztBKd6ej2dj3SIMHJulOei',
       '13800000011', s.student_no, s.major, 1, NOW()
  FROM sys_student_info s
 WHERE s.student_no = '20260101001'
   AND NOT EXISTS (SELECT 1 FROM sys_user u WHERE u.username = '20260101001');

INSERT INTO sys_user (username, real_name, role, college, grade, class_name, password, phone, student_no, major, status, create_time)
SELECT s.student_no, s.real_name, 'student', s.college, s.grade, s.class_name,
       '$2a$10$pUJXw01Pg0D6nQLYW5JuSO/8eOv3wGEztBKd6ej2dj3SIMHJulOei',
       '13800000012', s.student_no, s.major, 1, NOW()
  FROM sys_student_info s
 WHERE s.student_no = '20230101001'
   AND NOT EXISTS (SELECT 1 FROM sys_user u WHERE u.username = '20230101001');

/* 预置辅导员：**password 留 NULL、status = 0**（未激活）。
   这是刻意的设计 —— SQL 脚本里不出现任何明文初始密码，
   要登录必须凭邀请码自设密码（POST /auth/counselor/activate）。
   答辩时这一点可以直接讲："预置账号也没有默认弱密码。" */
INSERT INTO sys_user (username, real_name, role, college, grade, class_name, password, phone, status, create_time)
SELECT 'counselor01', '王静', 'counselor', '计算机学院', NULL, NULL, NULL, '13800000001', 0, NOW() FROM DUAL
 WHERE NOT EXISTS (SELECT 1 FROM sys_user WHERE username = 'counselor01');

INSERT INTO sys_user (username, real_name, role, college, grade, class_name, password, phone, status, create_time)
SELECT 'counselor02', '陈刚', 'counselor', '文学院', NULL, NULL, NULL, '13800000002', 0, NOW() FROM DUAL
 WHERE NOT EXISTS (SELECT 1 FROM sys_user WHERE username = 'counselor02');


/* ── 手机号回填（存量账号）─────────────────────────────────────────────────
   ⚠️ 这一段对应原先的 sql/60_phone_identity.sql。
   作用：给学生账号补上 phone，让「手机号或学号」两种方式都能登录。
   登录逻辑是「先按 username 查，查不到再按 phone 回退」（AuthService.login），
   所以 phone 为 NULL 时手机号登录会得到"该账号尚未注册" —— 实测踩过。

   写成幂等：只在该行 phone 仍为 NULL 时写入，重跑不会覆盖已改过的值。
   ────────────────────────────────────────────────────────────────────────── */
UPDATE sys_user SET phone = '13800000011' WHERE username = '20260101001' AND phone IS NULL;
UPDATE sys_user SET phone = '13800000012' WHERE username = '20230101001' AND phone IS NULL;
UPDATE sys_user SET college = '计算机学院', major = '软件工程', class_name = '软件工程2601班' WHERE username = '20260101001';
UPDATE sys_user SET college = '计算机学院', major = '软件工程', class_name = '软件工程2301班' WHERE username = '20230101001';
UPDATE sys_student_info SET college = '计算机学院', major = '软件工程', class_name = '软件工程2601班' WHERE student_no = '20260101001';
UPDATE sys_student_info SET college = '计算机学院', major = '软件工程', class_name = '软件工程2301班' WHERE student_no = '20230101001';

/* ⚠️ 辅导员也要一起改。
   上面那两条 INSERT 带 NOT EXISTS 守卫，在**已有数据的库上会被跳过** ——
   于是新装时是计算机学院、而把本脚本重跑到一个旧库上时辅导员仍是临床医学院。
   实测就是这样漏掉的（学生改对了、辅导员没改），所以补这两条无条件 UPDATE：
   它们的语义是"把预置账号校正到目标状态"，重复执行结果相同。 */
UPDATE sys_user SET college = '计算机学院' WHERE username = 'counselor01';
UPDATE sys_user SET college = '文学院'     WHERE username = 'counselor02';

/* ── 邀请码 ────────────────────────────────────────────────────────────────
   grade 为 NULL = 该码激活的辅导员管辖全学院各年级（ScopeHelper 只在非空时才追加年级条件）。
   max_use 给 10 而不是 1：答辩现场可能要演示多次激活，用一次就废的码会在第二次演示时卡住。
   -------------------------------------------------------------------------- */

INSERT INTO invite_code (code, college, grade, max_use, used_count, expire_time, status, remark, create_time)
SELECT 'XYZH-COUNSELOR-2026', '计算机学院', NULL, 10, 0, DATE_ADD(NOW(), INTERVAL 1 YEAR), 1,
       '演示用辅导员激活码（计算机学院，全年级）', NOW() FROM DUAL
 WHERE NOT EXISTS (SELECT 1 FROM invite_code WHERE code = 'XYZH-COUNSELOR-2026');

INSERT INTO invite_code (code, college, grade, max_use, used_count, expire_time, status, remark, create_time)
SELECT 'XYZH-NURSE-2026', '护理学院', NULL, 10, 0, DATE_ADD(NOW(), INTERVAL 1 YEAR), 1,
       '演示用辅导员激活码（护理学院，全年级）', NOW() FROM DUAL
 WHERE NOT EXISTS (SELECT 1 FROM invite_code WHERE code = 'XYZH-NURSE-2026');

/* ── 自检 ──────────────────────────────────────────────────────────────────
   期望：学籍 10 人；账号 4 个（2 学生已激活 + 2 辅导员待激活）；邀请码 2 条。
   -------------------------------------------------------------------------- */
SELECT '学籍名单' AS `项`, COUNT(*) AS `数量` FROM sys_student_info WHERE deleted = 0
UNION ALL SELECT '登录账号', COUNT(*) FROM sys_user WHERE deleted = 0
UNION ALL SELECT '　其中待激活辅导员', COUNT(*) FROM sys_user WHERE role = 'counselor' AND password IS NULL
UNION ALL SELECT '邀请码', COUNT(*) FROM invite_code WHERE deleted = 0;

SELECT username AS `账号`, real_name AS `姓名`, role AS `角色`, college AS `学院`,
       CASE WHEN password IS NULL THEN '待激活' ELSE '已设密码' END AS `密码状态`,
       status AS `状态`
  FROM sys_user WHERE deleted = 0 ORDER BY role, username;
