/* ============================================================================
   心语智护 —— 一个测评会话只保留一条预警工单　100_dedupe_warnings.sql

   ── 背景 ──
   早期实现是「每次 /submit 就新建一条工单」，而 /submit 是**每级调用一次**的，
   于是一次走到三级危机的测评会在同一天产出 2 条（二级 HIGH + 三级 CRISIS）。
   叠加种子数据（40_demo_seed 与 85_demo_warnings 两批都往同一会话写单），
   实测出现过一个会话 5~6 条、同一学生同一时间好几行的情况。

   Java 侧已改为「先查本会话已有工单，有就升级、没有才新建」
   （见 AssessmentService.createWarningIfNeeded）。本脚本清理**历史遗留**的重复行。

   ── 保留规则 ──
   每个会话保留**风险最高**的那一条；同风险时保留 **id 最小**（最早产生）的那条。
   风险高低用 FIELD() 显式排序，不依赖字符串比较的字典序
   （'CRISIS' < 'HIGH' < 'LOW' < 'MEDIUM' < 'NONE' 的字典序是**错的**）。

   ── 为什么"保留最高的"而不是"保留最新的" ──
   工单代表"这次测评需要人工关注"，等级只会随筛查深入而升高。
   保留最高等级 = 保留这次测评最终的真实严重程度；
   保留最新一条会让某些会话退回到较低等级（例如把 CRISIS 换成 HIGH）。

   ⚠️ 只删 record_id 能关联到会话的行。record_id 为空或指向已删记录的工单
      （会话号无从判断）**一律不动** —— 宁可留着，也不要误删。

   ⚠️ 幂等：重复执行结果相同（已经只剩一条的会话不会再被删）。

   执行：mysql -u root -p --default-character-set=utf8mb4 db_xinyu_zhi_hu < 100_dedupe_warnings.sql
   ============================================================================ */

USE `db_xinyu_zhi_hu`;
/* ⚠️ 连排序规则一起设：只写 SET NAMES utf8mb4 时，MySQL 8.0 的连接 collation
   是 utf8mb4_0900_ai_ci，而库表是 utf8mb4_unicode_ci，两者比较会抛
   ERROR 1267 Illegal mix of collations。 */
SET NAMES utf8mb4 COLLATE utf8mb4_unicode_ci;

/* ── 0. 先看清要删什么 ──────────────────────────────────────────────────── */
SELECT '── 清理前：一个会话有多条工单的（这就是要删的）──' AS `阶段`;
SELECT r.session_no AS `会话`, u.real_name AS `学生`, COUNT(*) AS `工单数`,
       GROUP_CONCAT(w.warning_no ORDER BY w.id) AS `单号`
  FROM warning_record w
  JOIN assessment_record r ON r.id = w.record_id
  LEFT JOIN sys_user u ON u.id = w.user_id
 WHERE r.session_no IS NOT NULL
 GROUP BY r.session_no, u.real_name
HAVING COUNT(*) > 1
 ORDER BY r.session_no;

/* ── 1. 删重复：每会话只留最高风险、同分留最早 ──────────────────────────── */
DELETE w FROM warning_record w
  JOIN (
        SELECT w2.id AS keep_id,
               ROW_NUMBER() OVER (
                   PARTITION BY r2.session_no
                   ORDER BY FIELD(w2.risk_level, 'CRISIS', 'HIGH', 'MEDIUM', 'LOW', 'NONE'),
                            w2.id
               ) AS rn
          FROM warning_record w2
          JOIN assessment_record r2 ON r2.id = w2.record_id
         WHERE r2.session_no IS NOT NULL
       ) t ON t.keep_id = w.id
 WHERE t.rn > 1;

/* ── 2. 自检：不应再有 >1 条的会话 ──────────────────────────────────────── */
SELECT '── 清理后：多条的会话（应为空）──' AS `阶段`;
SELECT r.session_no AS `会话`, COUNT(*) AS `工单数`
  FROM warning_record w
  JOIN assessment_record r ON r.id = w.record_id
 WHERE r.session_no IS NOT NULL
 GROUP BY r.session_no
HAVING COUNT(*) > 1;

SELECT '── 清理后：状态分布（四种状态都应有样本）──' AS `阶段`;
SELECT status AS `状态`, COUNT(*) AS `条数`
  FROM warning_record GROUP BY status ORDER BY status;

SELECT '── 清理后：风险分布 ──' AS `阶段`;
SELECT risk_level AS `风险`, COUNT(*) AS `条数`
  FROM warning_record
 GROUP BY risk_level
 ORDER BY FIELD(risk_level, 'CRISIS', 'HIGH', 'MEDIUM', 'LOW', 'NONE');

SELECT '── 清理后：工单总数 ──' AS `阶段`;
SELECT COUNT(*) AS `工单总数` FROM warning_record;
