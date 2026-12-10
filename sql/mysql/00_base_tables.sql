/* ============================================================================
   心语智护 —— 完整表结构（MySQL 8）　00_base_tables.sql

   ── 这个文件在 MySQL 版里承担了两份职责 ──
   SQL Server 版把它拆成两个脚本：
       00_base_tables.sql   建 7 张基础表
       10_schema.sql        ALTER TABLE 补扩展列 + 建 4 张新表
   之所以能合并，是因为 SQL Server 的 ALTER TABLE ADD <多列> 是幂等的写法不需要，
   而 **MySQL 不支持 `ALTER TABLE ... ADD COLUMN IF NOT EXISTS`**。
   在 MySQL 里要幂等地"补列"，得写一段查 information_schema 再拼动态 SQL 的
   存储过程 —— 为了省一个文件引入那段代码，得不偿失。
   所以 MySQL 版让 00 一次建出**最终结构**：新建库时 `10_schema.sql` 不再需要执行。

   ⚠️ 如果你是在**已有数据的库**上做迁移，不能重跑本脚本
      （CREATE TABLE IF NOT EXISTS 会直接跳过，已存在的表仍是旧结构）。
      那种情况请用 sql/mysql/90_migrate_from_sqlserver.sql，或直接
      按 sql/mysql/10_new_tables.sql 补 4 张新表 + 手工对照补列。

   ── 包含的表（11 张）──
     原有 7 张（按实际结构回写）：
       sys_user  scale_info  scale_question  assessment_record
       warning_record  intervention_log  intervention_plan
     新增 4 张：
       sys_student_info  assessment_answer  audit_log  invite_code

   ⚠️ 列名刻意保持项目初期的既有写法，不做"规范化"重命名
      （scale_info 而非 scale_paper、is_reverse 而非 reverse_scored、
        options_json 而非 option_json、warning_record 而非 risk_alert、
        cover_image 而非 cover_img、target_problem 而非 main_tag）。
      前端契约与线上讨论都按这些名字对齐，改名是纯风险。

   ⚠️⚠️ MySQL 特有的四个坑，都在本文件里处理了：
      1. **字符集**：库与每张表都显式 utf8mb4 + utf8mb4_unicode_ci。
         依赖服务器默认值是危险的 —— MySQL 8 默认 utf8mb4_0900_ai_ci，
         而不少一键安装包的 my.ini 还写着 latin1。症状是中文全变 `???`，
         **不报错，只是数据坏了**。
      2. **TEXT 类型要足够大**：SQL Server 的 NVARCHAR(MAX) → MySQL 用 LONGTEXT。
         不用 TEXT：TEXT 上限 65535 **字节**，utf8mb4 下中文占 3 字节，
         而 knowledge_topic.detail 单条最长约 2KB、intervention_plan.content 更长，
         用 TEXT 不保险。
      3. **索引长度上限**：MySQL(InnoDB) 单列索引前缀上限 3072 字节（utf8mb4 下 768 字符）。
         本文件里所有被索引的列都远低于这个值（最长 VARCHAR(100)），不需要前缀索引。
      4. **TINYINT(1) 而非 BIT**：SQL Server 的 BIT 是布尔。MySQL 的 BIT 是位字段
         （语义不同、JDBC 映射也不同），对应布尔要用 TINYINT(1)。
         MyBatis-Plus 把 Java 的 Boolean 映射到 TINYINT(1) 是标准做法。

   ⚠️ 引擎统一 InnoDB：本项目依赖事务（一次提交要写 1 条 record + N 条 answer）。
      MySQL 8 默认就是 InnoDB，但显式写着可以防止跟着别人的 my.ini 走。

   执行：
     mysql -u root -p --default-character-set=utf8mb4 < 00_base_tables.sql
   ⚠️ 客户端也要带 --default-character-set=utf8mb4，否则脚本里的中文
      会在传输环节就被转成问号，库再对也救不回来。
   ============================================================================ */

CREATE DATABASE IF NOT EXISTS `db_xinyu_zhi_hu`
    DEFAULT CHARACTER SET utf8mb4
    DEFAULT COLLATE utf8mb4_unicode_ci;

USE `db_xinyu_zhi_hu`;

SET NAMES utf8mb4;


/* ════════════════════════════════════════════════════════════════════════════
   一、账号与学籍
   ════════════════════════════════════════════════════════════════════════════ */

/* ── sys_user　账号与数据范围锚点 ────────────────────────────────────────────
   college / grade / class_name 三列是数据权限的唯一来源：
   辅导员的可见范围只从这里读，绝不从请求参数读。
   ────────────────────────────────────────────────────────────────────────── */
CREATE TABLE IF NOT EXISTS sys_user (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    username    VARCHAR(50)  NOT NULL COMMENT '登录名：新账号=手机号，老账号=学号',
    real_name   VARCHAR(50)  NOT NULL,
    role        VARCHAR(20)  NOT NULL COMMENT 'student / counselor',
    college     VARCHAR(50)  NULL,
    grade       VARCHAR(20)  NULL COMMENT '2023/2024/2025/2026',
    class_name  VARCHAR(50)  NULL,
    create_time DATETIME     NULL,
    -- ↓ 以下为 10_schema.sql 的扩展列，MySQL 版直接并入
    password    VARCHAR(100) NULL COMMENT 'BCrypt 密文（长 60）。预置账号留空，凭邀请码激活——不落默认弱密码',
    student_no  VARCHAR(40)  NULL COMMENT '学号；学生账号 = username，辅导员为空',
    major       VARCHAR(100) NULL COMMENT '专业。名册要显示"学院·专业"，放这里避免每次 join 学籍库',
    phone       VARCHAR(20)  NULL,
    status      INT          NOT NULL DEFAULT 1 COMMENT '1 正常 / 0 待激活或停用',
    update_time DATETIME     NULL,
    deleted     TINYINT(1)   NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY UQ_sys_user_login (username),
    -- 数据权限收口用：ScopeHelper 拼 where 时命中此索引
    KEY idx_user_scope (role, college, grade, class_name),
    -- 学号反查（注册、名册关键字搜索）
    KEY idx_user_student_no (student_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='账号与数据范围锚点';


/* ── sys_student_info　学籍库 ────────────────────────────────────────────────
   注册时校验"学号 + 姓名"是否一致 —— 这是把住"随便填个学号就能注册"
   的第一道门。
   ────────────────────────────────────────────────────────────────────────── */
CREATE TABLE IF NOT EXISTS sys_student_info (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    student_no  VARCHAR(40)  NOT NULL,
    real_name   VARCHAR(100) NOT NULL,
    college     VARCHAR(100) NOT NULL,
    major       VARCHAR(100) NULL,
    grade       VARCHAR(40)  NOT NULL,
    class_name  VARCHAR(100) NULL,
    gender      VARCHAR(10)  NULL COMMENT '存字符串 1/2（既有结构如此），后端 VO 转数字下发',
    status      INT          NOT NULL DEFAULT 1,
    create_time DATETIME     NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME     NULL,
    deleted     TINYINT(1)   NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_student_no (student_no),
    -- 注册校验：按 (学号, 姓名) 查，两个条件都要进索引
    KEY idx_student_reg (student_no, real_name),
    KEY idx_student_scope (college, grade, class_name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='学籍库';


/* ════════════════════════════════════════════════════════════════════════════
   二、量表与题库
   ════════════════════════════════════════════════════════════════════════════ */

/* ── scale_info　量表元信息 ──────────────────────────────────────────────────
   ⚠️ score_min 与 score_base 是反向计分的两个端点，缺一不可：
      SDS/SAS 是 1~4 制 → score_min=1, score_base=4，反向分 = score_min + score_base - raw = 5 - raw
      PHQ/GAD 是 0~3 制 → score_min=0, score_base=3，反向分 = 3 - raw
      写死 5 - raw 在混用时必错；而 (score_base+1)-raw 在 0~3 制会算出 4，
      超出上限 3 —— 不报错的静默错值。
   ────────────────────────────────────────────────────────────────────────── */
CREATE TABLE IF NOT EXISTS scale_info (
    id                INT           NOT NULL AUTO_INCREMENT,
    scale_name        VARCHAR(100)  NOT NULL,
    description       VARCHAR(500)  NULL,
    total_questions   INT           NOT NULL,
    create_time       DATETIME      NULL,
    paper_code        VARCHAR(40)   NULL COMMENT 'PHQ2/GAD2/PHQ9/GAD7/SDS/SAS/CSSRS',
    short_name        VARCHAR(40)   NULL COMMENT '图表与短文案用',
    level             INT           NULL COMMENT '1 普筛 / 2 重点筛查 / 3 危机评估',
    score_min         INT           NULL COMMENT '分值域下限：1 或 0',
    score_base        INT           NULL COMMENT '分值域上限：4 或 3',
    scoring_rule      VARCHAR(40)   NULL COMMENT 'SUM / SUM_X125 / CRISIS',
    threshold_json    LONGTEXT      NULL COMMENT '分界值表升序数组，常模更新不必发版',
    positive_cutoff   INT           NULL COMMENT '仅一级普筛的阳性判定（PHQ-2/GAD-2 = 3）',
    estimated_minutes INT           NULL,
    intro             VARCHAR(1000) NULL,
    status            INT           NOT NULL DEFAULT 1,
    update_time       DATETIME      NULL,
    deleted           TINYINT(1)    NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_scale_paper_code (paper_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='量表元信息';


/* ── scale_question　题库 ───────────────────────────────────────────────────
   is_reverse 就是这个项目的"反向计分题"标记（既有命名，不改成 reverse_scored）。
   ────────────────────────────────────────────────────────────────────────── */
CREATE TABLE IF NOT EXISTS scale_question (
    id               INT          NOT NULL AUTO_INCREMENT,
    scale_id         INT          NOT NULL,
    content          VARCHAR(500) NOT NULL,
    dimension        VARCHAR(50)  NULL,
    is_reverse       TINYINT(1)   NULL COMMENT '反向计分标记（SQL Server 里是 BIT）',
    options_json     LONGTEXT     NULL COMMENT '选项快照，含每题各自的分值',
    paper_code       VARCHAR(40)  NULL COMMENT '冗余编码，题库查询不必回表 scale_info',
    question_no      INT          NULL COMMENT '量表内序号，从 1 开始（前端按此回传答案）',
    is_crisis_item   TINYINT(1)   NOT NULL DEFAULT 0,
    crisis_threshold INT          NOT NULL DEFAULT 0 COMMENT '得分 > 此值即阳性；默认 0 = 得 1 分就触发',
    hint             VARCHAR(500) NULL,
    create_time      DATETIME     NULL DEFAULT CURRENT_TIMESTAMP,
    update_time      DATETIME     NULL,
    deleted          TINYINT(1)   NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    KEY ix_scale_question_scale (scale_id),
    -- 题号唯一：一张量表内不会有两个第 3 题
    UNIQUE KEY uk_question_paper_no (paper_code, question_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='题库';


/* ════════════════════════════════════════════════════════════════════════════
   三、测评结果与明细
   ════════════════════════════════════════════════════════════════════════════ */

/* ── assessment_record　测评结果 ─────────────────────────────────────────────
   粒度：**一行一张量表**（warning_record.record_id 也指向单张量表的结果行，
   两侧一致）。跨量表的"一次测评"由 session_no 分组：一级 2 行、二级 4 行一组。

   ⚠️ main_tag 是**会话级**结论，提交收口时回写到本会话全部行 ——
      首页/结果页靠"取到第一个非空 main_tag"拿标签，只写最后一行的话，
      跨级会话里早先那些行仍然查不到标签。
   ────────────────────────────────────────────────────────────────────────── */
CREATE TABLE IF NOT EXISTS assessment_record (
    id               BIGINT       NOT NULL AUTO_INCREMENT,
    user_id          BIGINT       NOT NULL,
    scale_id         INT          NOT NULL,
    total_score      INT          NOT NULL COMMENT '粗分',
    dimension_scores LONGTEXT     NULL,
    risk_level       VARCHAR(20)  NOT NULL COMMENT 'NONE/LOW/MEDIUM/HIGH/CRISIS',
    create_time      DATETIME     NULL,
    -- ↓ 扩展列
    session_no       VARCHAR(40)  NULL COMMENT '一次测评的分组号（三级之间各自成组）',
    paper_code       VARCHAR(40)  NULL,
    level            INT          NULL COMMENT '该行属于第几级筛查',
    standard_score   INT          NULL COMMENT 'SDS/SAS：粗分×1.25 取整；其余等于粗分',
    crisis_flag      TINYINT(1)   NOT NULL DEFAULT 0,
    crisis_reason    VARCHAR(500) NULL COMMENT '如 "PHQ-9 第 9 题阳性（自伤/自杀意念条目）"',
    main_tag         VARCHAR(40)  NULL COMMENT 'deriveMainTag 推导：危机/抑郁/焦虑/就业/适应',
    college          VARCHAR(100) NULL COMMENT '范围快照：统计与下钻按此过滤，避免每次回表 sys_user',
    grade            VARCHAR(40)  NULL,
    class_name       VARCHAR(100) NULL,
    update_time      DATETIME     NULL,
    deleted          TINYINT(1)   NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    -- 大屏/名册的范围收窄 + 时间排序
    KEY idx_record_scope_time (college, grade, class_name, create_time),
    KEY idx_record_user_time (user_id, create_time),
    KEY idx_record_session (session_no),
    -- 问题标签排行（柱状图）
    KEY idx_record_tag (main_tag)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='测评结果（一行一张量表）';


/* ── assessment_answer　逐题明细 ─────────────────────────────────────────────
   ★ 同时存 raw_score（原始分）与 final_score（反向换算后的计分分）。
   这是**可视化的计分正确性证明**——答辩时现场跑一句：

     SELECT question_no, raw_score, final_score, is_reverse
       FROM assessment_answer WHERE record_id = 1001 AND is_reverse = 1;

   就能当场显示"第 2 题选 1 分，反向计分后是 4 分"。比讲 PPT 有说服力得多。
   ────────────────────────────────────────────────────────────────────────── */
CREATE TABLE IF NOT EXISTS assessment_answer (
    id             BIGINT       NOT NULL AUTO_INCREMENT,
    record_id      BIGINT       NOT NULL COMMENT '→ assessment_record.id',
    question_id    INT          NULL COMMENT '→ scale_question.id（种子期解析后回填）',
    question_no    INT          NOT NULL COMMENT '前端回传的就是题号，以它为准',
    dimension      VARCHAR(100) NULL,
    is_reverse     TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '作答时的快照，题库改版不影响历史记录',
    raw_score      INT          NOT NULL COMMENT '用户所选选项的原始分值',
    final_score    INT          NOT NULL COMMENT '反向换算后的计分分值',
    is_crisis_item TINYINT(1)   NOT NULL DEFAULT 0,
    create_time    DATETIME     NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_answer_record (record_id),
    -- ⚠️ SQL Server 版这里是 `CREATE INDEX ... INCLUDE (question_no, raw_score, final_score)`，
    --    INCLUDE 是 SQL Server 特有的"覆盖索引"语法，MySQL 没有。
    --    MySQL 的等价做法是把这些列放进索引键本身（联合索引的"最左前缀"同样能免回表）。
    --    代价：索引变宽一点；收益：上面那句"反向计分正确性"的演示查询不用回表。
    KEY idx_answer_reverse (record_id, is_reverse, question_no, raw_score, final_score)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='逐题作答明细';


/* ════════════════════════════════════════════════════════════════════════════
   四、预警与干预
   ════════════════════════════════════════════════════════════════════════════ */

/* ── warning_record　预警工单 ────────────────────────────────────────────────
   ⚠️ 表名保持 warning_record（不是计划稿里的 risk_alert），前端接口前缀是 /alert，
      两者不矛盾：接口路径跟业务语义，表名跟既有结构。
   ⚠️ disclose_tier 在**生成工单时固化**，不随后续风险等级的人工调整而变（见 RiskLevel.discloseTier）。
   ────────────────────────────────────────────────────────────────────────── */
CREATE TABLE IF NOT EXISTS warning_record (
    id             BIGINT        NOT NULL AUTO_INCREMENT,
    user_id        BIGINT        NOT NULL,
    record_id      BIGINT        NOT NULL,
    risk_level     VARCHAR(20)   NOT NULL,
    status         VARCHAR(20)   NULL COMMENT 'pending/following/referred/closed',
    create_time    DATETIME      NULL,
    update_time    DATETIME      NULL,
    -- ↓ 扩展列
    warning_no     VARCHAR(40)   NULL COMMENT 'RA2026000001',
    college        VARCHAR(100)  NULL,
    grade          VARCHAR(40)   NULL,
    class_name     VARCHAR(100)  NULL,
    trigger_type   VARCHAR(40)   NULL COMMENT 'PHQ9_ITEM9 / CSSRS / SCORE_THRESHOLD',
    trigger_detail VARCHAR(1000) NULL,
    handler_id     BIGINT        NULL COMMENT '当前处置人（辅导员）',
    disclose_tier  INT           NOT NULL DEFAULT 1 COMMENT '1 低 / 2 中 / 3 高',
    deadline       DATETIME      NULL COMMENT '危机工单 24 小时首次接触时限，看板算超时用',
    close_time     DATETIME      NULL,
    close_remark   VARCHAR(1000) NULL,
    deleted        TINYINT(1)    NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_warning_no (warning_no),
    -- 看板主查询：范围内 + 按状态筛选 + 时间倒序
    KEY idx_warning_scope_status (college, grade, class_name, status, create_time),
    -- 高危置顶（ORDER BY CASE risk_level ...）与值班通道
    KEY idx_warning_level_time (risk_level, status, create_time),
    KEY idx_warning_user (user_id, create_time),
    KEY idx_warning_record (record_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='预警工单';


/* ── intervention_log　干预记录 ──────────────────────────────────────────────
   既有 from_status/to_status 才能把时间轴画成"状态是怎么走的"，
   而不是一串并列的记录。两者由后端状态机写入，前端不可指定。
   ────────────────────────────────────────────────────────────────────────── */
CREATE TABLE IF NOT EXISTS intervention_log (
    id           BIGINT       NOT NULL AUTO_INCREMENT,
    warning_id   BIGINT       NOT NULL,
    counselor_id BIGINT       NOT NULL,
    log_type     VARCHAR(50)  NOT NULL COMMENT 'TALK/FAMILY/REFERRAL/FOLLOWUP',
    content      LONGTEXT     NOT NULL,
    create_time  DATETIME     NULL,
    target       VARCHAR(200) NULL COMMENT '谈话对象（学生本人/家长/导师）',
    contact_time DATETIME     NULL COMMENT '实际接触时间，可能早于录入时间',
    from_status  VARCHAR(40)  NULL,
    to_status    VARCHAR(40)  NULL,
    deleted      TINYINT(1)   NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    KEY idx_log_warning (warning_id, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='干预记录';


/* ── intervention_plan　图文干预方案 ─────────────────────────────────────────
   ⚠️ cover_gradient 入库，不是前端算出来的：
      封面图缺失时 PlanCard 会回落到这条渐变，保证零素材也能演示。
      用哈希按 planCode 推导看似省一列，但渐变是逐条手配的配色——推导会给
      "危机"方案配出与语义无关的颜色。而且存入库后 mock 与真实后端返回的
      负载逐字段相同，契约比对不会出现无意义的差异。
   ⚠️ cover_image 可空：演示机上可能一张素材图都没有。MySQL 下插入空字符串
      与插入 NULL 是两件事，读到空串会渲染成破图 —— 与设计意图相反。
   ────────────────────────────────────────────────────────────────────────── */
CREATE TABLE IF NOT EXISTS intervention_plan (
    id             INT          NOT NULL AUTO_INCREMENT,
    title          VARCHAR(200) NOT NULL COMMENT '卡面标题，最多两行',
    cover_image    VARCHAR(500) NULL COMMENT '只存路径，如 /img/plan/employ_clinical.jpg',
    summary        VARCHAR(500) NULL,
    content        LONGTEXT     NULL COMMENT '正文长文本，含分段',
    target_grade   VARCHAR(20)  NULL COMMENT 'NULL = 通用',
    target_problem VARCHAR(50)  NULL COMMENT '匹配键：危机/抑郁/焦虑/就业/适应/睡眠/人际',
    target_risk    VARCHAR(20)  NULL COMMENT 'ALL = 不限',
    plan_code      VARCHAR(40)  NULL COMMENT 'PLAN_EMPLOY_01',
    target_college VARCHAR(100) NULL COMMENT 'NULL = 全院通用',
    priority       INT          NOT NULL DEFAULT 0 COMMENT '匹配权重，越小越优先',
    read_minutes   INT          NULL,
    status         INT          NOT NULL DEFAULT 1,
    create_time    DATETIME     NULL DEFAULT CURRENT_TIMESTAMP,
    update_time    DATETIME     NULL,
    deleted        TINYINT(1)   NOT NULL DEFAULT 0,
    cover_gradient VARCHAR(200) NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_plan_code (plan_code),
    -- 匹配排序：问题标签 → 目标学院/年级 → 状态
    KEY idx_plan_match (target_problem, target_college, target_grade, status, priority)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='图文干预方案';


/* ════════════════════════════════════════════════════════════════════════════
   五、审计与邀请码
   ════════════════════════════════════════════════════════════════════════════ */

/* ── audit_log　审计流水 ─────────────────────────────────────────────────────
   高危详情查看、干预记录写入、状态流转、结案都必须留痕。
   这既是合规要求，也是"分级披露不是靠前端藏字段"这个论点的证据链。
   ────────────────────────────────────────────────────────────────────────── */
CREATE TABLE IF NOT EXISTS audit_log (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    user_id     BIGINT       NULL,
    username    VARCHAR(100) NULL,
    real_name   VARCHAR(100) NULL,
    role        VARCHAR(40)  NULL,
    action      VARCHAR(100) NOT NULL COMMENT 'VIEW_CRISIS_DETAIL / ADD_INTERVENTION_LOG / CLOSE_ALERT / LOGIN',
    target_type VARCHAR(40)  NULL COMMENT 'WARNING / RECORD / STUDENT',
    target_id   VARCHAR(64)  NULL,
    detail      LONGTEXT     NULL COMMENT '结构化摘要 JSON，含本次实际返回的披露层级',
    ip          VARCHAR(64)  NULL,
    user_agent  VARCHAR(500) NULL,
    create_time DATETIME     NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_audit_user_time (user_id, create_time),
    KEY idx_audit_target (target_type, target_id),
    KEY idx_audit_action (action, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='审计流水';


/* ── invite_code　辅导员激活码 ───────────────────────────────────────────────
   不开放辅导员自助注册，但也不把明文初始密码写进 SQL 脚本。
   预置账号 password 留空 + status=0，凭邀请码首次设置密码激活。
   ⚠️ 用 (code, deleted) 做联合唯一键而不是 code 单列唯一：
      本表有逻辑删除（deleted），单列唯一会让"删掉一个码之后无法用同一个码重建"。
      加 deleted 之后，软删的行不参与唯一性冲突 —— 这是 MySQL 下比 SQL Server 版
      更严谨的一处（SQL Server 版是 code 单列唯一）。
   ────────────────────────────────────────────────────────────────────────── */
CREATE TABLE IF NOT EXISTS invite_code (
    id          INT          NOT NULL AUTO_INCREMENT,
    code        VARCHAR(64)  NOT NULL,
    college     VARCHAR(100) NULL COMMENT '激活后账号绑定的学院',
    grade       VARCHAR(40)  NULL,
    max_use     INT          NOT NULL DEFAULT 1,
    used_count  INT          NOT NULL DEFAULT 0,
    expire_time DATETIME     NULL,
    status      INT          NOT NULL DEFAULT 1,
    remark      VARCHAR(200) NULL,
    create_time DATETIME     NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME     NULL,
    deleted     TINYINT(1)   NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_invite_code (code, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='辅导员激活码';


/* ============================================================================
   自检：应当输出 11 张表，且排序规则全为 utf8mb4_unicode_ci。
   MySQL 用 information_schema 代替 SQL Server 的 sys.tables / sys.columns。
   ============================================================================ */
SELECT TABLE_NAME AS `表名`,
       TABLE_COLLATION AS `排序规则`,
       ENGINE AS `引擎`
  FROM information_schema.TABLES
 WHERE TABLE_SCHEMA = 'db_xinyu_zhi_hu'
   AND TABLE_NAME IN ('sys_user','sys_student_info','scale_info','scale_question',
                      'assessment_record','assessment_answer','warning_record',
                      'intervention_log','intervention_plan','audit_log','invite_code')
 ORDER BY TABLE_NAME;

SELECT COUNT(*) AS `表数量（应为 11）`
  FROM information_schema.TABLES
 WHERE TABLE_SCHEMA = 'db_xinyu_zhi_hu'
   AND TABLE_NAME IN ('sys_user','sys_student_info','scale_info','scale_question',
                      'assessment_record','assessment_answer','warning_record',
                      'intervention_log','intervention_plan','audit_log','invite_code');
