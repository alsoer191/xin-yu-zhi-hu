/*
 * 手机号成为登录标识 —— 回填 + 唯一性约束。
 *
 * 背景：注册与登录从「学号」改为「手机号」。
 *   新账号落 username = phone（username 本来就是唯一列，也是 JWT 的 subject），
 *   老账号（username 仍是学号）靠登录时的 phone 回退分支继续可用。
 *   所以本脚本只做两件事：给存量学生补上手机号、把手机号的唯一性交给数据库。
 *
 * 为什么非要加唯一索引（三个理由，都不是理论问题）：
 *   1. 注册是「先 exists 再 insert」的 check-then-act，并发下两个请求会双双插入。
 *      代码侧会捕 DuplicateKeyException 翻成人话，但裁决者必须是数据库。
 *   2. 登录的 phone 回退分支如果查出两行，selectOne 会抛 TooManyResultsException，
 *      而这个异常发生在**登录成功之后的下一个请求校验 token 时**——
 *      表现为「登录成功、下一页 500」，属于最难查的一类故障。
 *   3. 过滤掉 NULL：对没有手机号的账号零成本，索引也小。
 *
 * deleted = 0 也进过滤条件：软删之后手机号应当可以被重新注册。
 *
 * 幂等：两段都用 IF NOT EXISTS / ... AND phone IS NULL 包住，可重复执行。
 */

SET NOCOUNT ON;
SET ANSI_NULLS ON;
SET QUOTED_IDENTIFIER ON;

/* ── 0. 前置检查 ──────────────────────────────────────────────────────
 * 建唯一索引前必须确认没有重复的非空手机号，否则 CREATE INDEX 会直接失败。
 * 期望：0 行。有输出就先手工处理掉再往下跑。
 */
SELECT N'重复的非空手机号（期望 0 行）' AS 检查项, phone, COUNT(*) AS 出现次数
FROM sys_user
WHERE phone IS NOT NULL AND deleted = 0
GROUP BY phone
HAVING COUNT(*) > 1;

/* ── 1. 手机号过滤唯一索引 ────────────────────────────────────────────
 * 注意：是**过滤**唯一索引（WHERE phone IS NOT NULL），
 * 普通唯一索引会让多行 NULL 互相冲突（SQL Server 的唯一索引把 NULL 视为相等），
 * 那样 7 个还没补手机号的账号一个都插不进去。
 */
IF NOT EXISTS (SELECT 1 FROM sys.indexes
               WHERE name = N'uk_user_phone' AND object_id = OBJECT_ID(N'sys_user'))
BEGIN
    CREATE UNIQUE INDEX uk_user_phone ON sys_user(phone)
        WHERE phone IS NOT NULL AND deleted = 0;
    PRINT N'已创建 uk_user_phone';
END
ELSE
    PRINT N'uk_user_phone 已存在，跳过';

/* ── 2. 回填演示学生的手机号 ──────────────────────────────────────────
 * 学籍库 sys_student_info 里没有 phone 列，学号→手机号无法推导，只能造。
 * 用 138 段、后 8 位按顺序排列，好记、便于答辩时手敲；
 * 两位辅导员的 13800000001 / 13800000002 已经存在，不冲突。
 *
 * 每条都带 AND phone IS NULL：重复执行是空操作，也不会覆盖手工改过的值。
 * 张明的手机号是演示剧本第一步要用的（大一新生 · 空状态），改动前先确认。
 */
UPDATE sys_user SET phone = N'13800000011' WHERE username = N'20260101001' AND phone IS NULL;  -- 张明 · 空状态
UPDATE sys_user SET phone = N'13800000012' WHERE username = N'20230101001' AND phone IS NULL;  -- 李婷 · 高危历史
UPDATE sys_user SET phone = N'13800000013' WHERE username = N'20230101002' AND phone IS NULL;  -- 刘子轩 · 回归
UPDATE sys_user SET phone = N'13800000014' WHERE username = N'20230101003' AND phone IS NULL;
UPDATE sys_user SET phone = N'13800000015' WHERE username = N'20250201001' AND phone IS NULL;
UPDATE sys_user SET phone = N'13800000016' WHERE username = N'20250301001' AND phone IS NULL;  -- 吴俊杰 · 回归
UPDATE sys_user SET phone = N'13800000017' WHERE username = N'20250401001' AND phone IS NULL;  -- 郑欣怡 · 回归

/* 刻意**不**加「其余学生按 id 派生手机号」的兜底 UPDATE：
 * 派生规则（RIGHT(...) 截断）在大 id 下会撞号（id=11 与 id=100000011 派生出同一个号），
 * 加了唯一索引之后会让整个脚本失败。存量只有上面 7 个学生，显式列出来就够了；
 * 将来新增的账号走注册流程自带手机号。
 */

/* ── 3. 自检 ──────────────────────────────────────────────────────────*/
SELECT N'学生账号总数'     AS 项, COUNT(*) AS 数量 FROM sys_user WHERE role = N'student' AND deleted = 0
UNION ALL
SELECT N'　其中仍有空手机号', COUNT(*) FROM sys_user WHERE role = N'student' AND phone IS NULL AND deleted = 0
UNION ALL
SELECT N'辅导员账号总数',     COUNT(*) FROM sys_user WHERE role = N'counselor' AND deleted = 0
UNION ALL
SELECT N'uk_user_phone 索引', (SELECT COUNT(*) FROM sys.indexes
                              WHERE name = N'uk_user_phone' AND object_id = OBJECT_ID(N'sys_user'));

/* 逐个列出学生的登录标识，便于确认回填结果（用户名仍是学号，手机号是新的登录方式）*/
SELECT username AS 学号, phone AS 手机号, real_name AS 姓名, college AS 学院,
       grade AS 年级, class_name AS 班级
FROM sys_user
WHERE role = N'student' AND deleted = 0
ORDER BY username;
