/*
 * 把某个演示学生的测评数据清空，恢复"从未测评"的空状态。
 *
 * 用途：演示账号「张明 20260101001」在计划里是"大一新生 · 空状态"角色，
 * 用来演示 el-empty 空状态与完整答题流程。但只要有东西写过它的测评数据
 * ——联调时的手工点击、回归脚本、造数——首页就不再是空状态，
 * 演示剧本的第一步就演不出来了。答辩彩排前跑一遍这个脚本即可复位。
 *
 * ⚠️ 执行前先确认下面 @student_no 是要清的那个账号。
 * 回归脚本（scripts/e2e_assessment.py）已改用专用测试学号，
 * 正常跑回归**不会**再动演示账号 —— 本脚本只用于手工复位。
 *
 * 恢复方式：备份表里存着删除前的数据，按注释末尾的语句插回即可。
 */

SET NOCOUNT ON;

DECLARE @student_no NVARCHAR(32) = N'20260101001';   -- ← 要复位的学生学号

DECLARE @user_id BIGINT = (SELECT id FROM sys_user WHERE username = @student_no);
IF @user_id IS NULL
BEGIN
    RAISERROR(N'sys_user 里没有这个学号，脚本什么也没做。', 16, 1);
    RETURN;
END

/* ── 备份（只备份一次）─────────────────────────────────────────────
 * 用 IF OBJECT_ID(...) IS NULL 而不是每次重建：
 * 第一次执行时的快照才是"被删掉的那份数据"，重复执行若覆盖，
 * 备份会变成空的，反而失去恢复能力。
 */
IF OBJECT_ID('bak_assessment_answer_sm') IS NULL
    SELECT * INTO bak_assessment_answer_sm
    FROM assessment_answer
    WHERE record_id IN (SELECT id FROM assessment_record WHERE user_id = @user_id);

IF OBJECT_ID('bak_assessment_record_sm') IS NULL
    SELECT * INTO bak_assessment_record_sm
    FROM assessment_record WHERE user_id = @user_id;

IF OBJECT_ID('bak_warning_record_sm') IS NULL
    SELECT * INTO bak_warning_record_sm
    FROM warning_record WHERE user_id = @user_id;

IF OBJECT_ID('bak_intervention_log_sm') IS NULL
    SELECT * INTO bak_intervention_log_sm
    FROM intervention_log
    WHERE warning_id IN (SELECT id FROM warning_record WHERE user_id = @user_id);

/* ── 删除前计数 ─────────────────────────────────────────────────── */
SELECT N'删除前' AS 阶段,
       (SELECT COUNT(*) FROM assessment_record WHERE user_id = @user_id)  AS 测评记录,
       (SELECT COUNT(DISTINCT session_no) FROM assessment_record WHERE user_id = @user_id) AS 会话数,
       (SELECT COUNT(*) FROM assessment_answer
         WHERE record_id IN (SELECT id FROM assessment_record WHERE user_id = @user_id)) AS 逐题作答,
       (SELECT COUNT(*) FROM warning_record WHERE user_id = @user_id)     AS 预警工单;

BEGIN TRAN;

/* 先删子表再删父表。本库当前没有任何外键（已核对 sys.foreign_keys 为空），
   所以顺序不影响能否删掉，但按依赖顺序写可以避免将来加了外键后这里静默失败。 */
DELETE FROM intervention_log
 WHERE warning_id IN (SELECT id FROM warning_record WHERE user_id = @user_id);

DELETE FROM warning_record WHERE user_id = @user_id;

DELETE FROM assessment_answer
 WHERE record_id IN (SELECT id FROM assessment_record WHERE user_id = @user_id);

DELETE FROM assessment_record WHERE user_id = @user_id;

COMMIT;

SELECT N'删除后' AS 阶段,
       (SELECT COUNT(*) FROM assessment_record WHERE user_id = @user_id)  AS 测评记录,
       (SELECT COUNT(DISTINCT session_no) FROM assessment_record WHERE user_id = @user_id) AS 会话数,
       (SELECT COUNT(*) FROM assessment_answer
         WHERE record_id IN (SELECT id FROM assessment_record WHERE user_id = @user_id)) AS 逐题作答,
       (SELECT COUNT(*) FROM warning_record WHERE user_id = @user_id)     AS 预警工单;

/* ── 如需恢复（在备份表还在的前提下）─────────────────────────────
 *
 * SET IDENTITY_INSERT assessment_record ON;
 * INSERT INTO assessment_record SELECT * FROM bak_assessment_record_sm;
 * SET IDENTITY_INSERT assessment_record OFF;
 *
 * SET IDENTITY_INSERT assessment_answer ON;
 * INSERT INTO assessment_answer SELECT * FROM bak_assessment_answer_sm;
 * SET IDENTITY_INSERT assessment_answer OFF;
 *
 * SET IDENTITY_INSERT warning_record ON;
 * INSERT INTO warning_record SELECT * FROM bak_warning_record_sm;
 * SET IDENTITY_INSERT warning_record OFF;
 *
 * SET IDENTITY_INSERT intervention_log ON;
 * INSERT INTO intervention_log SELECT * FROM bak_intervention_log_sm;
 * SET IDENTITY_INSERT intervention_log OFF;
 *
 * ⚠️ IDENTITY_INSERT 是必须的：主键是 IDENTITY 列，不显式插入就会重新分配 id，
 *    于是 assessment_answer.record_id 会指向错误的记录 —— 数据"恢复"了但对不上号。
 */
