/* ============================================================================
   心语智护 —— 演示账号可用化（MySQL 8）　98_activate_demo_accounts.sql

   ── 这个脚本做什么 ──
   把演示要用的账号统一设成**口令 123456、状态可用**，让本机/比赛的演示
   不需要现场走激活流程就能直接登录每一个角色。

   涉及两类账号：
     ① 预置辅导员（counselor01 王静 / counselor02 陈刚）
        种子里他们是 password=NULL + status=0，设计上要凭邀请码激活。
        演示时若要逐个激活太啰嗦，这里直接设好密码。
        ⚠️ counselor03 周敏**保持不动** —— 留着她演示"凭邀请码激活"这条流程，
           否则那条功能在演示里就没有对象可用。
     ② 服务器上那些"注册时自设了密码"的账号（予以/雯雯/钰泽等）
        他们的密码不是 123456，比赛要统一口令，也一并重置。
        （经 BCrypt 扫描确认其原密码不在常见口令之列，无法反推，只能重置。）

   ── 口令哈希说明 ──
   下面这串 BCrypt 哈希与 sql/mysql/40_demo_seed.sql 用的是同一个值，
   已由 SeedHashTest 断言它匹配 "123456"：
       $2a$10$pUJXw01Pg0D6nQLYW5JuSO/8eOv3wGEztBKd6ej2dj3SIMHJulOei
   BCrypt 自带随机盐，所以同一口令的哈希每次都不同、无法肉眼比对 ——
   改这里要同步改 SeedHashTest，否则测试会失败。

   ── 幂等 ──
   直接 UPDATE，重复执行结果相同。

   ⚠️ 这是**演示专用**脚本。真正上线前必须：
     1. 删掉/停用所有演示账号；
     2. 给真实账号设强口令；
     3. 把 .env.production 的 VITE_SHOW_DEMO 改回 false。
   只改前端开关不够 —— 账号本身仍存在于库里。

   执行：mysql -u root -p --default-character-set=utf8mb4 db_xinyu_zhi_hu < 98_activate_demo_accounts.sql
   ============================================================================ */

USE `db_xinyu_zhi_hu`;
/* ⚠️ 连排序规则一起设（不只是 SET NAMES utf8mb4）：
   本机 MySQL 8.0 的连接默认 collation 是 utf8mb4_0900_ai_ci，
   而库表是 utf8mb4_unicode_ci；两者混用会在比较字符串时抛
   ERROR 1267 Illegal mix of collations。见 97_demo_crisis_case.sql 的同类说明。 */
SET NAMES utf8mb4 COLLATE utf8mb4_unicode_ci;

SET @pwd := '$2a$10$pUJXw01Pg0D6nQLYW5JuSO/8eOv3wGEztBKd6ej2dj3SIMHJulOei';

/* ── ① 预置辅导员：设口令并置为可用 ──────────────────────────────────────────
   排除 counselor03（周敏）—— 她是"待激活"演示的样本。 */
UPDATE sys_user
   SET password = @pwd, status = 1
 WHERE role = 'counselor'
   AND username IN ('counselor01', 'counselor02');

/* ── ② 服务器/本机注册时自设密码的学生账号：统一成 123456 ────────────────────
   只针对"用户名不是学号开头"的注册类账号（学号账号本来就是 123456）。 */
UPDATE sys_user
   SET password = @pwd, status = 1
 WHERE role = 'student'
   AND username IN ('19183049030', '15984891904', '19183049036', '15984891903', '19611966666');

/* ── ③ 自助注册的辅导员（如 维克 19183049031、温馨 19183049099）──────────── */
UPDATE sys_user
   SET password = @pwd, status = 1
 WHERE role = 'counselor'
   AND username NOT IN ('counselor03');

/* ── 自检：所有账号应都可登录（counselor03 除外，它应保持待激活）──────────── */
SELECT username AS `登录名`, real_name AS `姓名`, role AS `角色`,
       IFNULL(college, '-') AS `学院`,
       CASE WHEN password IS NULL THEN '待激活（预期只有 counselor03）'
            ELSE '可登录（口令 123456）' END AS `状态`
  FROM sys_user
 ORDER BY role, id;

SELECT COUNT(*) AS `仍待激活的账号数（应为 1，即周敏）`
  FROM sys_user WHERE password IS NULL;
