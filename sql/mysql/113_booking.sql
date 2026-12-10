/*
 * === 预约心理老师（任务9 / 任务10 的预约管理）===
 *
 * 执行：
 *   mysql -u<用户> -p --host=127.0.0.1 db_xinyu_zhi_hu < 113_booking.sql
 *
 * ── 为什么是两张表 ──
 *   psych_slot      ：心理老师开放的"可约时段"（一段具体时间，例如周四 14:00-14:50）
 *   psych_booking   ：学生在这个时段上的预约单
 * 合成一张表的写法（预约单自带时间、时段不存在）看起来更简单，但它表达不了
 * 任务书里的前提"**前提是老师该时段没别的事**" —— 那个"没别的事"就是时段本身
 * 要么被约掉、要么被老师关掉。有 slot 才能让学生看到"这周还剩几个空档"，
 * 才谈得上"选一个还没被占的"。
 *
 * ── 一天一条 vs 一人一天一条，这里是后者 ──
 * 学生在同一时段上只能有一条活跃预约（uk_slot_active, status<2）。
 * 这就是"占位"的机制：第一个人 insert 成功，第二个人撞唯一键 → 提示"这个时段刚被别人约走了"。
 * 不用"先查再插"：那是 check-then-act，两个人同时点会双双通过。
 *
 * ⚠️ 为什么唯一键要带 status：取消/爽约之后，这个时段应该能重新放出来给人约，
 *    所以"取消的旧单"与"新的活跃单"必须能共存于同一个 slot_id。
 *    MySQL 的唯一索引可以带列，这里用 (slot_id, active_flag)：
 *    active_flag 由活跃单写入 slot_id 本身、取消后置 NULL，
 *    而 NULL 在唯一索引里**互不冲突**（多个 NULL 视为不同值），
 *    于是一个时段可以有多条已取消/已完成的单，但只能有一条活跃单。
 *
 * ⚠️ 不要再加一列 active 然后写 UNIQUE(slot_id, active)：那样"取消后 active=0"的最多
 *    也只能有一条，第二次取消就会撞键 —— 是被历史上真踩过的形态，故用 NULL 方案。
 */

USE db_xinyu_zhi_hu;
SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS psych_slot (
    id            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    psych_id      BIGINT       NOT NULL                COMMENT '心理老师 sys_user.id（role=psych）',
    slot_date     DATE         NOT NULL                COMMENT '时段所在日期',
    start_time    TIME         NOT NULL                COMMENT '开始时间',
    end_time      TIME         NOT NULL                COMMENT '结束时间',
    /*
     * 1 开放 / 0 关闭。
     * 老师的"临时有事"不应该等于删除 —— 删了之后，已被约的单就失去了上下文
     * （学生那边看到的是什么？）。关闭保留行、保留单，双方都还能看到历史。
     */
    status        TINYINT      NOT NULL DEFAULT 1      COMMENT '1 开放 / 0 老师关闭',
    /*
     * 复用的 soft delete。学生端查可约时段时会自动带上 deleted=0
     * （MyBatis-Plus @TableLogic），不需要每个查询手写。
     */
    create_time   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time   DATETIME     NULL                    COMMENT '更新时间',
    deleted       TINYINT(1)   NOT NULL DEFAULT 0      COMMENT '逻辑删除：0 正常 / 1 已删除',
    PRIMARY KEY (id),
    /*
     * 同一老师同一时段只能有一条：老师连点两次"开放 14:00-14:50"不该造出两个空档，
     * 否则学生会看到两行一模一样的 14:00，以为自己选错了。
     */
    UNIQUE KEY uk_psych_slot (psych_id, slot_date, start_time),
    KEY idx_slot_date (slot_date, status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_general_ci
  COMMENT = '心理老师可预约时段（任务9）';

CREATE TABLE IF NOT EXISTS psych_booking (
    id            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    booking_no    VARCHAR(32)  NOT NULL                COMMENT '预约单号（给老师和学生报的单号）',
    slot_id       BIGINT       NOT NULL                COMMENT 'psych_slot.id',
    student_id    BIGINT       NOT NULL                COMMENT '学生 sys_user.id',
    psych_id      BIGINT       NOT NULL                COMMENT '心理老师 sys_user.id（冗余自 slot，便于按老师查日程不做 join）',
    slot_date     DATE         NOT NULL                COMMENT '时段日期（快照：老师改不了已约时段的日期）',
    start_time    TIME         NOT NULL                COMMENT '开始时间（快照）',
    end_time      TIME         NOT NULL                COMMENT '结束时间（快照）',
    /*
     * 0 待确认 / 1 已确认 / 2 已完成 / 3 已取消 / 4 已爽约
     *
     * 为什么要"待确认"这一档：学生的预约不一定老师马上看到。
     * 直接落"已确认"会出现"老师打开日历才发现今天多了三个人"；
     * 让学生自己承担"约了就占住"的后果也不合适（临时有事的人反而不敢约）。
     */
    status        TINYINT      NOT NULL DEFAULT 0      COMMENT '0 待确认 / 1 已确认 / 2 已完成 / 3 已取消 / 4 已爽约',
    /*
     * 学生填的"想聊什么"。**不做任何关键词扫描**——
     * 这一段是学生说给老师的私人诉求，一旦进了预警判定，
     * 学生会立刻改写成"学业压力"这种安全词，预约就失去信息量。
     * 与 ai_chat_message 同一立场：记录不参与判定。
     */
    topic         VARCHAR(500) NULL                    COMMENT '学生填写的诉求（可选）',
    /*
     * 这个预约单是从哪条预警推过来的（可为空）。
     * 任务书的工作流是"辅导员把高危学生推给心理老师 → 心理老师疏导"，
     * 由此产生的预约天然挂在某张工单上；学生自己主动约的则没有。
     * ON DELETE SET NULL：工单被清理不该连带删掉预约记录。
     */
    warning_id    BIGINT       NULL                    COMMENT '来源预警工单（可空）',
    /*
     * ⚠️ 活跃占位列 —— 整个表最关键的一列，别删也别改语义。
     * 创建/确认时写入 slot_id 本身，取消/完成/爽约时置 NULL。
     * 唯一键建在 (slot_id, active_slot) 上，因此：
     *   · 同一时段最多一条活跃单（NULL 之间不冲突，所以历史单不限条数）；
     *   · 并发两个人同抢一个空档 = 第二个 insert 撞唯一键，服务层翻成
     *     "这个时段刚被别人约走了"，而不是掏出两条单让老师看到重叠日程。
     */
    active_slot   BIGINT       NULL                    COMMENT '活跃占位：活跃单=slot_id，已结束/NULL',
    create_time   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '下单时间',
    update_time   DATETIME     NULL                    COMMENT '更新时间',
    deleted       TINYINT(1)   NOT NULL DEFAULT 0      COMMENT '逻辑删除：0 正常 / 1 已删除',
    PRIMARY KEY (id),
    UNIQUE KEY uk_booking_no (booking_no),
    UNIQUE KEY uk_slot_active (slot_id, active_slot),
    KEY idx_student (student_id, slot_date),
    KEY idx_psych (psych_id, slot_date)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_general_ci
  COMMENT = '学生预约心理老师（任务9）';

/*
 * 自检：两张表都应存在，且空表。
 * 输出 2 行表示建表成功。
 */
SELECT 'psych_slot' AS tbl, COUNT(*) AS rows_now FROM psych_slot
UNION ALL
SELECT 'psych_booking' AS tbl, COUNT(*) AS rows_now FROM psych_booking;