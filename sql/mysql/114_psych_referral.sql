/*
 * === 心理老师：高危学生推送与任务进度（任务11）===
 *
 * 执行：
 *   mysql -u<用户> -p --host=127.0.0.1 db_xinyu_zhi_hu < 114_psych_referral.sql
 *
 * ── 这张表回答"这个学生为什么在我这儿" ──
 *
 * 任务书的工作流是：学生测评 → 辅导员把高危学生**推给**心理老师 → 心理老师疏导
 * → 辅导员只管普通学生，不再碰高危。
 *
 * 那么心理老师的"我的学生"就不是一个学院、一个年级，而是**一条条指派**。
 * 没有这张表，心理老师端只能看全校（那等于没有边界），或者什么也看不到。
 *
 * ── 为什么推送单可以有一份预约快照，但不挂在 psych_booking 上 ──
 *
 * 推送与预约是两条独立的入口：辅导员可以把学生推过来（学生还没约），
 * 学生也可以自己约（辅导员没推）。两条路会在"某个时段"交汇，
 * 所以 booking_id 是可空的外键 —— 填了表示"推过来之后他约上了"。
 * 反过来（把推送塞进预约表）会在"推了但没约"时无处安放。
 *
 * ── 状态 ──
 *   pending    已推送，老师还没开始处理
 *   following  老师在跟进
 *   resolved   已结案（疏导完成 / 转介 / 学生自己好转）
 *   rejected   退回（不是心理问题、或不属于需要中心介入的情况）
 *
 * ⚠️ 心理老师**不是**辅导员，不需要"24 小时处置"的考勤式时限，
 *    所以这里没有 deadline 列。工单那边（warning_record）本来就有，
 *    那是辅导员的时限；老师在推送单上只关心"还剩几个没开始"。
 */

USE db_xinyu_zhi_hu;
SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS psych_referral (
  id            BIGINT       NOT NULL AUTO_INCREMENT,
  referral_no   VARCHAR(32)  NOT NULL                COMMENT '推送单号，PSY + 时间戳 + 随机',
  warning_id    BIGINT       NULL                    COMMENT '来源工单 warning_record.id（推送必须挂在一条工单上）',
  student_id    BIGINT       NOT NULL                COMMENT '被推送的学生 sys_user.id',
  counselor_id  BIGINT       NOT NULL                COMMENT '发起推送的辅导员 sys_user.id',
  psych_id      BIGINT       NULL                    COMMENT '指派给哪位心理老师（NULL = 全体心理老师都能接）',
  risk_level    VARCHAR(16)  NULL                    COMMENT '推送时的风险等级快照（CRISIS/HIGH/MEDIUM/LOW）',
  reason        VARCHAR(500) NULL                    COMMENT '辅导员写的推送理由',
  status        VARCHAR(16)  NOT NULL DEFAULT 'pending' COMMENT 'pending/following/resolved/rejected',
  booking_id    BIGINT       NULL                    COMMENT '学生为此建立的预约（可空，学生自己约的不一定有）',
  progress      VARCHAR(500) NULL                    COMMENT '老师的跟进进度备忘',
  handle_note   VARCHAR(500) NULL                    COMMENT '结案/退回时写下的结论',
  handle_time   DATETIME     NULL                    COMMENT '结案/退回时间',
  create_time   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_time   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  deleted       TINYINT(1)   NOT NULL DEFAULT 0      COMMENT '逻辑删除',
  PRIMARY KEY (id),
  UNIQUE KEY uk_referral_no (referral_no),
  -- 一条工单只推一次：重复点"推给心理老师"不该在老师的待办里多出一条
  UNIQUE KEY uk_warning (warning_id),
  KEY idx_student (student_id),
  KEY idx_psych_status (psych_id, status),
  KEY idx_status_time (status, create_time)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_general_ci
  COMMENT = '心理老师：辅导员推送的高危学生（任务11 的工作流载体）';

/* 自检：第一次执行后应为 0 行 */
SELECT 'psych_referral' AS tbl, COUNT(*) AS rows_now FROM psych_referral;