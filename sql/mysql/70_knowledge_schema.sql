/* ============================================================================
   心语智护 —— 心理科普知识库　建表脚本（MySQL 8）　70_knowledge_schema.sql

   ── 这张表解决什么问题 ──
   测评收口后，系统原来只做一件事：按 deriveMainTag 推导出的**单个标签**
   从 intervention_plan 匹配调适方案。这有两个讲不完整的地方：

     1. 学生想知道的"我这个阶段可能会为哪些事焦虑"，库里没有。年级只被用作
        方案排序的加权项，而不是一份可阅读的清单。
     2. 推荐的维度只有一个。一个焦虑分明显高于抑郁分的学生，和反过来的人，
        拿到的是同一批内容。

   knowledge_topic 把这两件事补上：**按年级筛一批成因，再按评分差异补另一维度的内容**。
   条目的正文（详解 + 解决方法）也在库里，所以内容可以改，不需要重新发版。

   ── 与 intervention_plan 的分工（刻意不合并）──
     intervention_plan  要执行的干预方案。匹配键是单一 target_problem，
                        有封面图、有阅读时长，一次只命中一个维度。
     knowledge_topic    要读懂的知识内容。需要同时按 grade_level 精确筛
                        和按多个 dimension 排序，还要能解释"为什么推荐这一条"。
   把后者塞进前者的标签列会立刻失真：一个学生需要的是"大二 8 件事里最相关的
   3 条 + 另外一个维度的 1 条"，这是两个筛选条件，不是一个标签。

   ── 与 SQL Server 版的差异 ──
   ① 不需要 IF OBJECT_ID(...) IS NULL BEGIN ... END —— MySQL 用 CREATE TABLE IF NOT EXISTS。
   ② 索引写在 CREATE TABLE 里，不需要单独的 CREATE INDEX + GO 分批
      （SQL Server 要求 CREATE INDEX 单独一条语句且与 CREATE TABLE 之间断开批次）。
   ③ IDENTITY(1,1) → AUTO_INCREMENT；NVARCHAR(MAX) → LONGTEXT；DATETIME2 → DATETIME。
   ④ 唯一索引 uk_knowledge_topic_code 保留原样，语义不变。

   ⚠️ 字符集必须 utf8mb4。这张表里全是中文长文本（detail / solutions），
      用 latin1 或 utf8mb3 都会出问题：前者直接乱码，后者存不了 emoji 与部分生僻字。
   ⚠️ content 类字段用 LONGTEXT：detail 单条最长约 2KB，且未来可能更长；
      TEXT 的 65535 字节上限（utf8mb4 下约 21845 汉字）够用但不保险。

   执行：mysql -u root -p --default-character-set=utf8mb4 db_xinyu_zhi_hu < 70_knowledge_schema.sql
   ============================================================================ */

USE `db_xinyu_zhi_hu`;
SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS knowledge_topic (
    id             INT           NOT NULL AUTO_INCREMENT,
    -- 业务编码，形如 KB1-G2025-03 / KB1-GEN-07 / KB2-FAL-12。
    -- 不靠自增 id 做外部引用：重新生成种子时 id 会整体重排，
    -- 而 topic_code 是人写进文档、能直接搜到的稳定标识。
    topic_code     VARCHAR(40)   NOT NULL,
    -- KB1 = 年级焦虑成因清单；KB2 = 认知误区清单
    source_kb      VARCHAR(10)   NOT NULL,
    -- GRADE_CAUSE 年级成因 / GENERAL 跨年级通用 / FALLACY 认知误区
    kind           VARCHAR(20)   NOT NULL,
    -- 在原知识库里的原始序号，保留可回溯性。
    -- ⚠️ KB2 的序号有跳号（1~85 之间缺 16、17、66、69、71、73），
    --    所以这一列**不能由行号推导**，必须从源数据原样带过来。
    item_no        INT           NULL,
    -- 中文年级名或'通用'；仅 GRADE_CAUSE 填写
    grade_level    VARCHAR(10)   NULL,
    -- 匹配维度：抑郁/焦虑/人际/学业/适应/就业/睡眠/危机
    dimension      VARCHAR(20)   NULL,
    -- 年级成因清单的归类标签，词表同 ScoringEngine.deriveMainTag
    tag            VARCHAR(20)   NULL,
    -- 触发所需严重度：ELEVATED 中风险 / HIGH 高风险；NULL = 不依赖评分
    severity_level VARCHAR(20)   NULL,
    title          VARCHAR(200)  NOT NULL,
    summary        VARCHAR(300)  NULL,
    detail         LONGTEXT      NULL COMMENT '详解：分段用真实换行',
    solutions      LONGTEXT      NULL COMMENT '解决方法：每行一条',
    read_minutes   INT           NULL,
    priority       INT           NOT NULL DEFAULT 100 COMMENT '越小越优先',
    status         TINYINT       NOT NULL DEFAULT 1,
    create_time    DATETIME      NULL DEFAULT CURRENT_TIMESTAMP,
    update_time    DATETIME      NULL,
    deleted        TINYINT(1)    NOT NULL DEFAULT 0,
    PRIMARY KEY (id),

    -- 种子是"先 DELETE 全表再 INSERT"，唯一索引是防止脚本改坏时静默产生重复条目
    -- （重复推荐表现为"同一个话题出现两次"，在界面上不像故障，所以必须有数据库层裁决）。
    UNIQUE KEY uk_knowledge_topic_code (topic_code),

    -- 匹配查询的过滤列。当前 KnowledgeMatchService 走的是"整表取回再内存筛选"
    -- （表只有一百多条），这个索引是为将来条目变多、改成带上 WHERE 的查询准备的；
    -- 排序键放进索引，是为了让"按 grade_level 精确取一组"这一步能直接走 range 扫描。
    KEY ix_knowledge_topic_match (status, source_kb, kind, grade_level, priority)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='心理科普知识条目（推荐系统的内容源）';


/* ── 自检 ──────────────────────────────────────────────────────────────────── */
SELECT COLUMN_NAME AS `列名`, COLUMN_TYPE AS `类型`, IS_NULLABLE AS `可空`, COLUMN_COMMENT AS `说明`
  FROM information_schema.COLUMNS
 WHERE TABLE_SCHEMA = 'db_xinyu_zhi_hu' AND TABLE_NAME = 'knowledge_topic'
 ORDER BY ORDINAL_POSITION;

SELECT INDEX_NAME AS `索引名`, NON_UNIQUE AS `非唯一`, GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) AS `列`
  FROM information_schema.STATISTICS
 WHERE TABLE_SCHEMA = 'db_xinyu_zhi_hu' AND TABLE_NAME = 'knowledge_topic'
 GROUP BY INDEX_NAME, NON_UNIQUE
 ORDER BY INDEX_NAME;
