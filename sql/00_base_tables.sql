/* ============================================================================
   心语智护 —— 基础表结构（SQL Server）　00_base_tables.sql

   作用：把「原有 7 张表」补成可复现的脚本。

   ── 为什么要补这个文件 ──
   这 7 张表是项目初期既有的，此前只存在于本机数据库里、没有任何建表脚本，
   换一台机器就无法从零复现，评委也无法照着重建。本文件按**实际结构**逐字段
   回写（列名、类型、可空性、IDENTITY 均与原库一致），使 sql/ 目录自成闭环：

       00_base_tables.sql   7 张基础表        ← 本文件
       10_schema.sql        扩展列 + 4 张新表
       20_scale_seed.sql    7 张量表 + 66 道题
       30_plan_seed.sql     12 条图文方案
       （后续 40_seed_students.sql 等造数脚本）

   执行顺序必须是 00 → 10 → 20 → 30。

   ⚠️ 全部用 IF OBJECT_ID(...) IS NULL 包住，在已有库上执行是**空操作**，
      不会破坏任何现有数据；在空库上执行则建出完整的 7 张表。

   ⚠️ 列名刻意保持项目初期的既有写法，不做"规范化"重命名
      （scale_info 而非 scale_paper、is_reverse 而非 reverse_scored、
        options_json 而非 option_json、warning_record 而非 risk_alert）。
      前端契约与线上讨论都按这些名字对齐，改名是纯风险。

   ⚠️⚠️ 列宽是**按字节**核对的，别被 sys.columns 骗了：
      NVARCHAR(n) 的 max_length 是 2n（UTF-16，每字符 2 字节）。
      查出来 max_length = 100，实际是 NVARCHAR(50)，不是 NVARCHAR(100)。
      本文件的宽度取自既有库的 max_length / 2，逐列核对过；
      照着 max_length 直接写会让每一列都宽一倍 —— 不算错，但就不是"复现"了。

   执行：sqlcmd -S "localhost,1433" -U sa -P *** -C -f 65001 -b -i 00_base_tables.sql
   ============================================================================ */

SET NOCOUNT ON;
GO

/* ---------------------------------------------------------------------------
   建库（不存在才建）。
   排序规则用默认：中文与多语言混排都在 NVARCHAR 里，不依赖库级排序规则。
   --------------------------------------------------------------------------- */
IF DB_ID(N'db_xinyu_zhi_hu') IS NULL
BEGIN
    CREATE DATABASE [db_xinyu_zhi_hu];
    PRINT N'已创建数据库 db_xinyu_zhi_hu';
END
ELSE
    PRINT N'数据库 db_xinyu_zhi_hu 已存在，跳过创建';
GO

USE [db_xinyu_zhi_hu];
GO


/* ── 1. sys_user　账号与数据范围锚点 ──────────────────────────────────────────
   college / grade / class_name 三列是数据权限的唯一来源：
   辅导员的可见范围只从这里读，绝不从请求参数读。
   ────────────────────────────────────────────────────────────────────────── */
IF OBJECT_ID(N'sys_user', N'U') IS NULL
BEGIN
    CREATE TABLE sys_user (
        id          BIGINT       IDENTITY(1,1) NOT NULL,
        username    NVARCHAR(50) NOT NULL,   -- 学号，如 2023090001
        real_name   NVARCHAR(50) NOT NULL,
        role        NVARCHAR(20) NOT NULL,   -- student / counselor（最长 9 字符）
        college     NVARCHAR(50) NULL,
        grade       NVARCHAR(20) NULL,       -- 2023 / 2024 / 2025 / 2026
        class_name  NVARCHAR(50) NULL,
        create_time DATETIME2    NULL,
        CONSTRAINT PK_sys_user        PRIMARY KEY (id),
        CONSTRAINT UQ_sys_user_login  UNIQUE (username)
    );
    PRINT N'已创建表 sys_user';
END
GO


/* ── 2. scale_info　量表元信息 ──────────────────────────────────────────────── */
IF OBJECT_ID(N'scale_info', N'U') IS NULL
BEGIN
    CREATE TABLE scale_info (
        id              INT           IDENTITY(1,1) NOT NULL,
        scale_name      NVARCHAR(100) NOT NULL,
        description     NVARCHAR(500) NULL,
        total_questions INT           NOT NULL,
        create_time     DATETIME2     NULL,
        CONSTRAINT PK_scale_info PRIMARY KEY (id)
    );
    PRINT N'已创建表 scale_info';
END
GO


/* ── 3. scale_question　题库 ─────────────────────────────────────────────────
   is_reverse 就是这个项目的"反向计分题"标记（既有命名，不改成 reverse_scored）。
   ────────────────────────────────────────────────────────────────────────── */
IF OBJECT_ID(N'scale_question', N'U') IS NULL
BEGIN
    CREATE TABLE scale_question (
        id           INT           IDENTITY(1,1) NOT NULL,
        scale_id     INT           NOT NULL,
        content      NVARCHAR(500) NOT NULL,
        dimension    NVARCHAR(50)  NULL,
        is_reverse   BIT           NULL,
        options_json NVARCHAR(MAX) NULL,
        CONSTRAINT PK_scale_question PRIMARY KEY (id)
    );
    PRINT N'已创建表 scale_question';
END
GO


/* ── 4. assessment_record　测评结果（一行一张量表）───────────────────────────
   total_score 是粗分；标准分（SDS/SAS 的 粗分×1.25）由 10_schema.sql 补
   standard_score 列承载 —— 这里保持原样，不预判。
   ────────────────────────────────────────────────────────────────────────── */
IF OBJECT_ID(N'assessment_record', N'U') IS NULL
BEGIN
    CREATE TABLE assessment_record (
        id               BIGINT        IDENTITY(1,1) NOT NULL,
        user_id          BIGINT        NOT NULL,
        scale_id         INT           NOT NULL,
        total_score      INT           NOT NULL,
        dimension_scores NVARCHAR(MAX) NULL,
        risk_level       NVARCHAR(20)  NOT NULL,   -- NONE/LOW/MEDIUM/HIGH/CRISIS（最长 6）
        create_time      DATETIME2     NULL,
        CONSTRAINT PK_assessment_record PRIMARY KEY (id)
    );
    PRINT N'已创建表 assessment_record';
END
GO


/* ── 5. warning_record　预警工单 ─────────────────────────────────────────────
   record_id 指向触发的**单张量表**结果行（与 assessment_record 的粒度一致）。
   ────────────────────────────────────────────────────────────────────────── */
IF OBJECT_ID(N'warning_record', N'U') IS NULL
BEGIN
    CREATE TABLE warning_record (
        id          BIGINT       IDENTITY(1,1) NOT NULL,
        user_id     BIGINT       NOT NULL,
        record_id   BIGINT       NOT NULL,
        risk_level  NVARCHAR(20) NOT NULL,
        status      NVARCHAR(20) NULL,   -- pending / following / referred / closed（最长 9）
        create_time DATETIME2    NULL,
        update_time DATETIME2    NULL,
        CONSTRAINT PK_warning_record PRIMARY KEY (id)
    );
    PRINT N'已创建表 warning_record';
END
GO


/* ── 6. intervention_log　干预记录 ──────────────────────────────────────────── */
IF OBJECT_ID(N'intervention_log', N'U') IS NULL
BEGIN
    CREATE TABLE intervention_log (
        id           BIGINT        IDENTITY(1,1) NOT NULL,
        warning_id   BIGINT        NOT NULL,
        counselor_id BIGINT        NOT NULL,
        log_type     NVARCHAR(50)  NOT NULL,   -- TALK / FAMILY / REFERRAL / FOLLOWUP
        content      NVARCHAR(MAX) NOT NULL,
        create_time  DATETIME2     NULL,
        CONSTRAINT PK_intervention_log PRIMARY KEY (id)
    );
    PRINT N'已创建表 intervention_log';
END
GO


/* ── 7. intervention_plan　图文干预方案 ──────────────────────────────────────
   cover_image 只存路径不存图片本体（动静分离）。
   ────────────────────────────────────────────────────────────────────────── */
IF OBJECT_ID(N'intervention_plan', N'U') IS NULL
BEGIN
    CREATE TABLE intervention_plan (
        id             INT           IDENTITY(1,1) NOT NULL,
        title          NVARCHAR(200) NOT NULL,   -- 卡面标题，最多两行
        cover_image    NVARCHAR(500) NOT NULL,   -- 只存路径，如 /img/plan/employ_clinical.jpg
        summary        NVARCHAR(500) NULL,
        content        NVARCHAR(MAX) NULL,       -- 正文长文本，含分段
        target_grade   NVARCHAR(20)  NULL,       -- NULL = 通用
        target_problem NVARCHAR(50)  NULL,       -- 匹配键：危机/抑郁/焦虑/就业/适应/睡眠/人际
        target_risk    NVARCHAR(20)  NULL,       -- ALL = 不限
        CONSTRAINT PK_intervention_plan PRIMARY KEY (id)
    );
    PRINT N'已创建表 intervention_plan';
END
GO


/* ---------------------------------------------------------------------------
   自检：空库上应输出 7 张表。
   --------------------------------------------------------------------------- */
SELECT t.name AS 基础表
  FROM sys.tables t
 WHERE t.name IN ('sys_user','scale_info','scale_question','assessment_record',
                  'warning_record','intervention_log','intervention_plan')
 ORDER BY t.name;
GO
