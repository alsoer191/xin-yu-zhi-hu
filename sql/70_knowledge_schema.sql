/* ============================================================================
   心语智护 —— 心理科普知识库　建表脚本（SQL Server）　70_knowledge_schema.sql

   ── 这张表解决什么问题 ──
   测评收口后，系统原来只做一件事：按 deriveMainTag 推导出的**单个标签**
   从 intervention_plan 匹配调适方案。这有两个讲不完整的地方：

     1. 学生想知道的"我这个阶段可能会为哪些事焦虑"，库里没有。年级只被用作
        方案排序的加权项（target_grade 命中 +500），而不是一份可阅读的清单。
     2. 推荐的维度只有一个。一个焦虑分明显高于抑郁分的学生，和反过来的人，
        拿到的是同一批内容。

   knowledge_topic 把这两件事补上：**按年级筛一批成因，再按评分差异补另一维度的内容**。
   条目的正文（详解 + 解决方法）也在库里，所以内容可以改，不需要重新发版。

   ── 与 intervention_plan 的分工（刻意不合并）──────────────────────────────
     intervention_plan  要执行的干预方案。匹配键是单一 target_problem，
                        有封面图、有阅读时长，一次只命中一个维度。
     knowledge_topic    要读懂的知识内容。需要同时按 grade_level 精确筛
                        和按多个 dimension 排序，还要能解释"为什么推荐这一条"。
   把后者塞进前者的标签列会立刻失真：一个学生需要的是"大二 8 件事里最相关的
   3 条 + 另外一个维度的 2 条"，这是两个筛选条件，不是一个标签。

   ⚠️ SQL Server 方言要点（与 MySQL 教程差异大，逐条对照）：
       自增主键   IDENTITY(1,1)          不是 AUTO_INCREMENT
       中文字符串 NVARCHAR               VARCHAR 存中文会乱码
       时间类型   DATETIME2              不是 DATETIME
       当前时间   GETDATE()              DEFAULT 里写它
       索引       CREATE INDEX 单独一条语句，不能写在 CREATE TABLE 里
       方括号     [x]                    不是反引号

   ⚠️ 索引与 CREATE TABLE 之间必须有 GO：SQL Server 在**解析期**就要校验
      标识符是否存在，同批次里 CREATE INDEX 引用刚建好的列会报
      "Invalid column name"，即使运行时列已经建好。

   ⚠️ 不加外键：本表不被任何表引用，纯字典表。
      topic_code 上给唯一索引：种子脚本按它做幂等判断，重复条目会让
      "推荐条数"对不上（同一个话题出现两次），而在界面上看只是"好像重复了"。

   ⚠️ 幂等：整段用 IF OBJECT_ID(...) IS NULL 包住，可重复执行。
      与 10_schema.sql 的"一次性脚本"不同 —— 这里的表是后来加的，
      已经建过库的机器需要能单独补跑这一个文件。

   执行：sqlcmd -S "localhost,1433" -U sa -P *** -d db_xinyu_zhi_hu -C -f 65001 -i 70_knowledge_schema.sql
   ============================================================================ */

USE [db_xinyu_zhi_hu];
GO

SET NOCOUNT ON;
GO

IF OBJECT_ID(N'knowledge_topic', N'U') IS NULL
BEGIN
    CREATE TABLE knowledge_topic (
        id             INT           IDENTITY(1,1) NOT NULL,
        -- 业务编码，形如 KB1-G2025-03 / KB1-GEN-07 / KB2-FAL-12。
        -- 不靠自增 id 做外部引用：重新生成种子时 id 会整体重排，
        -- 而 topic_code 是人写进文档、能直接搜到的稳定标识。
        topic_code     NVARCHAR(40)  NOT NULL,
        -- KB1 = 年级焦虑成因清单；KB2 = 认知误区清单
        source_kb      NVARCHAR(10)  NOT NULL,
        -- GRADE_CAUSE 年级成因 / GENERAL 跨年级通用 / FALLACY 认知误区
        kind           NVARCHAR(20)  NOT NULL,
        -- 在原知识库里的原始序号，保留可回溯性。
        -- ⚠️ KB2 的序号有跳号（1~85 之间缺 16、17、66、69、71、73），
        --    所以这一列**不能由行号推导**，必须从源数据原样带过来。
        item_no        INT           NULL,
        -- 中文年级名或'通用'；仅 GRADE_CAUSE 填写
        grade_level    NVARCHAR(10)  NULL,
        -- 匹配维度：抑郁/焦虑/人际/学业/适应/就业/睡眠/危机
        dimension      NVARCHAR(20)  NULL,
        -- 年级成因清单的归类标签，词表同 ScoringEngine.deriveMainTag
        tag            NVARCHAR(20)  NULL,
        -- 触发所需严重度：ELEVATED 中风险 / HIGH 高风险；NULL = 不依赖评分
        severity_level NVARCHAR(20)  NULL,
        title          NVARCHAR(200) NOT NULL,
        summary        NVARCHAR(300) NULL,
        detail         NVARCHAR(MAX) NULL,   -- 详解：分段用真实换行
        solutions      NVARCHAR(MAX) NULL,   -- 解决方法：每行一条
        read_minutes   INT           NULL,
        priority       INT           NOT NULL CONSTRAINT DF_knowledge_topic_priority DEFAULT (100),
        status         TINYINT       NOT NULL CONSTRAINT DF_knowledge_topic_status DEFAULT (1),
        create_time    DATETIME2     NULL     CONSTRAINT DF_knowledge_topic_create_time DEFAULT (GETDATE()),
        update_time    DATETIME2     NULL,
        deleted        BIT           NOT NULL CONSTRAINT DF_knowledge_topic_deleted DEFAULT (0),
        CONSTRAINT PK_knowledge_topic PRIMARY KEY (id)
    );
    PRINT N'已创建表 knowledge_topic';
END
ELSE
    PRINT N'knowledge_topic 已存在，跳过建表';
GO

/* ── 索引 ────────────────────────────────────────────────────────────────────
   uk_knowledge_topic_code：种子是"先 DELETE 全表再 INSERT"，唯一索引是
   防止脚本改坏时静默产生重复条目（重复推荐表现为"同一个话题出现两次"，
   在界面上不像故障，所以必须有数据库层的裁决）。
   ────────────────────────────────────────────────────────────────────────── */
IF NOT EXISTS (SELECT 1 FROM sys.indexes
               WHERE name = N'uk_knowledge_topic_code'
                 AND object_id = OBJECT_ID(N'knowledge_topic'))
BEGIN
    CREATE UNIQUE INDEX uk_knowledge_topic_code ON knowledge_topic(topic_code);
    PRINT N'已创建 uk_knowledge_topic_code';
END
ELSE
    PRINT N'uk_knowledge_topic_code 已存在，跳过';
GO

/* ix_knowledge_topic_match：匹配查询的过滤列。
   KnowledgeMatchService 走的是"整表取回再内存筛选"（表只有一百多条），
   这个索引是为将来条目变多、改成带上 WHERE 的查询准备的；
   排序放在索引里，是为了让"按 grade_level 精确取一组"这一步能直接走 seek。 */
IF NOT EXISTS (SELECT 1 FROM sys.indexes
               WHERE name = N'ix_knowledge_topic_match'
                 AND object_id = OBJECT_ID(N'knowledge_topic'))
BEGIN
    CREATE INDEX ix_knowledge_topic_match
        ON knowledge_topic(status, source_kb, kind, grade_level, priority);
    PRINT N'已创建 ix_knowledge_topic_match';
END
ELSE
    PRINT N'ix_knowledge_topic_match 已存在，跳过';
GO

/* ── 自检 ──────────────────────────────────────────────────────────────────── */
SELECT t.name AS 表名, c.name AS 列名, ty.name AS 类型, c.max_length AS 长度, c.is_nullable AS 可空
  FROM sys.tables t
  JOIN sys.columns c ON c.object_id = t.object_id
  JOIN sys.types   ty ON ty.user_type_id = c.user_type_id
 WHERE t.name = N'knowledge_topic'
 ORDER BY c.column_id;

SELECT i.name AS 索引名, i.is_unique AS 唯一
  FROM sys.indexes i
 WHERE i.object_id = OBJECT_ID(N'knowledge_topic') AND i.name IS NOT NULL
 ORDER BY i.name;
GO
