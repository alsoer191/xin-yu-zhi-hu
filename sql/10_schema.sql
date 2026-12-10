/* ============================================================================
   心语智护 —— 大学生心理健康多维筛查与智能干预平台
   数据库结构脚本（SQL Server）　10_schema.sql

   ── 策略：在原有 7 张表上扩展，不重建、不改名 ──
   原有表（沿用用户既有命名，本脚本只 ALTER 补列）：
       sys_user  scale_info  scale_question  assessment_record
       warning_record  intervention_log  intervention_plan
   新增表：
       sys_student_info  assessment_answer  audit_log  invite_code

   刻意保留的既有列名（不要改成"更规范"的名字，前端契约已按这些名字对齐）：
       scale_info / scale_question        （不是 scale_paper）
       is_reverse                         （不是 reverse_scored）
       options_json                       （不是 option_json）
       warning_record                     （不是 risk_alert）
       cover_image                        （不是 cover_img）
       target_problem                     （不是 main_tag）
       dimension_scores                   （不是 dimension_json）
       total_score

   ⚠️ SQL Server 方言要点（与 MySQL 教程差异极大，逐条对照）：
       自增主键   IDENTITY(1,1)          不是 AUTO_INCREMENT
       中文字符串 NVARCHAR               VARCHAR 存中文会乱码
       时间类型   DATETIME2              不是 DATETIME
       当前时间   GETDATE()
       索引       CREATE INDEX 单独一条语句，不能写在 CREATE TABLE 里
       方括号     [x]                    不是反引号

   ⚠️ GO 分隔符不能省：SQL Server 在**解析期**就要校验标识符是否存在。
      同一批次里 CREATE TABLE 后紧跟 CREATE INDEX 引用新列，
      会在解析阶段报 "Invalid column name"，即使运行时列已经建好。
      所以 ALTER/CREATE TABLE 与随后的 CREATE INDEX 之间必须用 GO 断开批次。

   ⚠️ 不加外键约束（逻辑外键 + 索引）：assessment_answer 目标量约 270 万行，
      带 FK 的批量插入需要严格有序且显著变慢；演示数据需要可清空重放。
      引用完整性由 Service 层保证，索引承担查询性能。

   执行：sqlcmd -S "localhost,1433" -U sa -P *** -d db_xinyu_zhi_hu -C -f 65001 -i 10_schema.sql
   ============================================================================ */

USE [db_xinyu_zhi_hu];
GO

SET NOCOUNT ON;
GO

/* ---------------------------------------------------------------------------
   防重跑护栏。
   本脚本是**一次性**建库脚本：ALTER TABLE ADD 的列若已存在会直接报错，
   而"建完库又手滑跑了一遍"是很常见的误操作。
   这里检测标志列，已执行过就友好退出（NOEXEC 让后续批次只编译不执行），
   而不是抛出几十条难以定位的 "列名已存在"。
   --------------------------------------------------------------------------- */
IF COL_LENGTH('sys_user', 'password') IS NOT NULL
BEGIN
    RAISERROR (N'本库已执行过 10_schema.sql（sys_user.password 已存在），本次跳过。', 16, 1);
    SET NOEXEC ON;
END
GO


/* ============================================================================
   一、原有表扩展
   ============================================================================ */

/* ── 1. sys_user ──────────────────────────────────────────────────────────────
   已有：id / username / real_name / role / college / grade / class_name / create_time
   已有唯一约束：UQ__sys_user__* 落在 username 上，无需重复建。
   补：登录凭据、学号、专业、状态、逻辑删除。
   ────────────────────────────────────────────────────────────────────────── */
ALTER TABLE sys_user ADD
    password     NVARCHAR(100)  NULL,   -- BCrypt 密文（长 60）。预置账号留空，凭邀请码激活——不落默认弱密码
    student_no   NVARCHAR(40)   NULL,   -- 学号；学生账号 = username，辅导员为空
    major        NVARCHAR(100)  NULL,   -- 专业。辅导员名册要显示"学院·专业"，放进范围锚点表避免每次 join 学籍库
    phone        NVARCHAR(20)   NULL,
    status       INT            NOT NULL CONSTRAINT DF_user_status  DEFAULT 1,  -- 1 正常 / 0 待激活或停用
    update_time  DATETIME2      NULL,
    deleted      BIT            NOT NULL CONSTRAINT DF_user_deleted DEFAULT 0;
GO

-- 数据权限收口用：ScopeHelper 拼 where 时命中此索引
CREATE INDEX idx_user_scope      ON sys_user(role, college, grade, class_name);
-- 学号反查（注册、名册关键字搜索）
CREATE INDEX idx_user_student_no ON sys_user(student_no);
GO


/* ── 2. sys_student_info（新增）───────────────────────────────────────────────
   学籍库。注册时校验"学号 + 姓名"是否一致 —— 这是把住"随便填个学号就能注册"
   的第一道门，也是演示时值得单独讲的一个设计点。
   ────────────────────────────────────────────────────────────────────────── */
CREATE TABLE sys_student_info (
    id          BIGINT          IDENTITY(1,1) NOT NULL,
    student_no  NVARCHAR(40)    NOT NULL,
    real_name   NVARCHAR(100)   NOT NULL,
    college     NVARCHAR(100)   NOT NULL,
    major       NVARCHAR(100)   NULL,
    grade       NVARCHAR(40)    NOT NULL,
    class_name  NVARCHAR(100)   NULL,
    gender      NVARCHAR(10)    NULL,
    status      INT             NOT NULL CONSTRAINT DF_stu_status  DEFAULT 1,
    create_time DATETIME2       NULL     CONSTRAINT DF_stu_create  DEFAULT GETDATE(),
    update_time DATETIME2       NULL,
    deleted     BIT             NOT NULL CONSTRAINT DF_stu_deleted DEFAULT 0,
    CONSTRAINT PK_sys_student_info PRIMARY KEY (id)
);
GO

CREATE UNIQUE INDEX uk_student_no   ON sys_student_info(student_no);
-- 注册校验：按 (学号, 姓名) 查，两个条件都要进索引
CREATE INDEX        idx_student_reg ON sys_student_info(student_no, real_name);
CREATE INDEX        idx_student_scope ON sys_student_info(college, grade, class_name);
GO


/* ── 3. scale_info ────────────────────────────────────────────────────────────
   已有：id / scale_name / description / total_questions / create_time
   补：量表编码、级别、分值域两端点、计分规则、分界值表。
   ⚠️ score_min 与 score_base 是反向计分的两个端点，缺一不可：
      SDS/SAS 是 1~4 制 → score_min=1, score_base=4，反向分 = 5 - raw
      PHQ/GAD 是 0~3 制 → score_min=0, score_base=3，反向分 = 3 - raw
      写死 5 - raw 在混用时必错；而 (score_base+1)-raw 在 0~3 制会算出 4，
      超出上限 3 —— 不报错的静默错值。正确式：score_min + score_base - raw。
   ────────────────────────────────────────────────────────────────────────── */
ALTER TABLE scale_info ADD
    paper_code        NVARCHAR(40)   NULL,   -- PHQ2/GAD2/PHQ9/GAD7/SDS/SAS/CSSRS
    short_name        NVARCHAR(40)   NULL,   -- 图表与短文案用
    level             INT            NULL,   -- 1 普筛 / 2 重点筛查 / 3 危机评估
    score_min         INT            NULL,   -- 分值域下限：1 或 0
    score_base        INT            NULL,   -- 分值域上限：4 或 3
    scoring_rule      NVARCHAR(40)   NULL,   -- SUM / SUM_X125 / CRISIS
    threshold_json    NVARCHAR(MAX)  NULL,   -- 分界值表升序数组，常模更新不必发版
    positive_cutoff   INT            NULL,   -- 仅一级普筛的阳性判定（PHQ-2/GAD-2 = 3）
    estimated_minutes INT            NULL,
    intro             NVARCHAR(1000) NULL,
    status            INT            NOT NULL CONSTRAINT DF_scale_status  DEFAULT 1,
    update_time       DATETIME2      NULL,
    deleted           BIT            NOT NULL CONSTRAINT DF_scale_deleted DEFAULT 0;
GO

CREATE UNIQUE INDEX uk_scale_paper_code ON scale_info(paper_code);
GO


/* ── 4. scale_question ────────────────────────────────────────────────────────
   已有：id / scale_id / content / dimension / is_reverse / options_json
   补：题号、危机条目标记。
   ⚠️ 保留 is_reverse 与 options_json 这两个既有列名，不改。
   ────────────────────────────────────────────────────────────────────────── */
ALTER TABLE scale_question ADD
    paper_code       NVARCHAR(40)  NULL,   -- 冗余编码，题库查询不必回表 scale_info
    question_no      INT           NULL,   -- 量表内序号，从 1 开始（前端按此回传答案）
    is_crisis_item   BIT           NOT NULL CONSTRAINT DF_q_crisis    DEFAULT 0,
    crisis_threshold INT           NOT NULL CONSTRAINT DF_q_crisis_th DEFAULT 0,  -- 得分 > 此值即阳性；默认 0 = 得 1 分就触发
    hint             NVARCHAR(500) NULL,
    create_time      DATETIME2     NULL CONSTRAINT DF_q_create  DEFAULT GETDATE(),
    update_time      DATETIME2     NULL,
    deleted          BIT           NOT NULL CONSTRAINT DF_q_deleted DEFAULT 0;
GO

-- 题号唯一：一张量表内不会有两个第 3 题
CREATE UNIQUE INDEX uk_question_paper_no ON scale_question(paper_code, question_no);
GO


/* ── 5. assessment_record ─────────────────────────────────────────────────────
   已有：id / user_id / scale_id / total_score / dimension_scores / risk_level / create_time
   粒度：**一行一张量表**（既有 scale_id 列就是这个粒度，warning_record.record_id 也
        指向单张量表的结果行，两侧一致，不改）。
   跨量表的"一次测评"由 session_no 分组：一级 2 行、二级 4 行一组。
   ────────────────────────────────────────────────────────────────────────── */
ALTER TABLE assessment_record ADD
    session_no     NVARCHAR(40)   NULL,   -- 一次测评的分组号（三级之间各自成组）
    paper_code     NVARCHAR(40)   NULL,
    level          INT            NULL,   -- 该行属于第几级筛查
    standard_score INT            NULL,   -- SDS/SAS：粗分×1.25 取整；其余等于粗分
    crisis_flag    BIT            NOT NULL CONSTRAINT DF_rec_crisis  DEFAULT 0,
    crisis_reason  NVARCHAR(500)  NULL,   -- "PHQ-9 第 9 题阳性（自伤/自杀意念条目）"
    main_tag       NVARCHAR(40)   NULL,   -- deriveMainTag 推导：危机/抑郁/焦虑/就业/适应
    college        NVARCHAR(100)  NULL,   -- 范围快照：统计与下钻按此过滤，避免每次回表 sys_user
    grade          NVARCHAR(40)   NULL,
    class_name     NVARCHAR(100)  NULL,
    update_time    DATETIME2      NULL,
    deleted        BIT            NOT NULL CONSTRAINT DF_rec_deleted DEFAULT 0;
GO

-- 大屏/名册的范围收窄 + 时间排序
CREATE INDEX idx_record_scope_time ON assessment_record(college, grade, class_name, create_time);
CREATE INDEX idx_record_user_time  ON assessment_record(user_id, create_time);
CREATE INDEX idx_record_session    ON assessment_record(session_no);
-- 问题标签排行（柱状图）
CREATE INDEX idx_record_tag        ON assessment_record(main_tag);
GO


/* ── 6. assessment_answer（新增）──────────────────────────────────────────────
   ★ 同时存 raw_score（原始分）与 final_score（反向换算后的计分分）。
   这是**可视化的计分正确性证明**——答辩时现场跑一句：

     SELECT question_no, raw_score, final_score, is_reverse
       FROM assessment_answer WHERE record_id = 1001 AND is_reverse = 1;

   就能当场显示"第 2 题选 1 分，反向计分后是 4 分"。比讲 PPT 有说服力得多。
   只存 final_score 的话，这个证明就没有了。
   ────────────────────────────────────────────────────────────────────────── */
CREATE TABLE assessment_answer (
    id             BIGINT        IDENTITY(1,1) NOT NULL,
    record_id      BIGINT        NOT NULL,   -- → assessment_record.id
    question_id    INT           NULL,       -- → scale_question.id（种子期解析后回填）
    question_no    INT           NOT NULL,   -- 前端回传的就是题号，以它为准
    dimension      NVARCHAR(100) NULL,
    is_reverse     BIT           NOT NULL CONSTRAINT DF_ans_reverse DEFAULT 0,  -- 作答时的快照，题库改版不影响历史记录
    raw_score      INT           NOT NULL,   -- 用户所选选项的原始分值
    final_score    INT           NOT NULL,   -- 反向换算后的计分分值
    is_crisis_item BIT           NOT NULL CONSTRAINT DF_ans_crisis  DEFAULT 0,
    create_time    DATETIME2     NULL     CONSTRAINT DF_ans_create  DEFAULT GETDATE(),
    CONSTRAINT PK_assessment_answer PRIMARY KEY (id)
);
GO

CREATE INDEX idx_answer_record ON assessment_answer(record_id);
-- 覆盖索引：上面那句"反向计分正确性"的演示查询走这里，不用回表
CREATE INDEX idx_answer_reverse ON assessment_answer(record_id, is_reverse)
    INCLUDE (question_no, raw_score, final_score);
GO


/* ── 7. warning_record ────────────────────────────────────────────────────────
   已有：id / user_id / record_id / risk_level / status / create_time / update_time
   补：工单号、范围快照、触发原因、处置人、披露层级、时限。
   ⚠️ 表名保持 warning_record（不是计划稿里的 risk_alert），前端接口前缀是 /alert，
      两者不矛盾：接口路径跟业务语义，表名跟既有结构。
   ────────────────────────────────────────────────────────────────────────── */
ALTER TABLE warning_record ADD
    warning_no     NVARCHAR(40)   NULL,   -- RA2026000001
    college        NVARCHAR(100)  NULL,
    grade          NVARCHAR(40)   NULL,
    class_name     NVARCHAR(100)  NULL,
    trigger_type   NVARCHAR(40)   NULL,   -- PHQ9_ITEM9 / CSSRS / SCORE_THRESHOLD / PHQ2_GAD2_POSITIVE
    trigger_detail NVARCHAR(1000) NULL,   -- "PHQ-9 第 9 题得分 2（自伤/自杀意念条目阳性）"
    handler_id     BIGINT         NULL,   -- 当前处置人（辅导员）
    disclose_tier  INT            NOT NULL CONSTRAINT DF_warn_tier    DEFAULT 1,  -- 1 低 / 2 中 / 3 高
    deadline       DATETIME2      NULL,   -- 危机工单 24 小时首次接触时限，看板算超时用
    close_time     DATETIME2      NULL,
    close_remark   NVARCHAR(1000) NULL,
    deleted        BIT            NOT NULL CONSTRAINT DF_warn_deleted DEFAULT 0;
GO

CREATE UNIQUE INDEX uk_warning_no ON warning_record(warning_no);
-- 看板主查询：范围内 + 按状态筛选 + 时间倒序
CREATE INDEX idx_warning_scope_status ON warning_record(college, grade, class_name, status, create_time);
-- 高危置顶（ORDER BY CASE risk_level ...）与值班通道
CREATE INDEX idx_warning_level_time   ON warning_record(risk_level, status, create_time);
CREATE INDEX idx_warning_user         ON warning_record(user_id, create_time);
CREATE INDEX idx_warning_record       ON warning_record(record_id);
GO


/* ── 8. intervention_log ──────────────────────────────────────────────────────
   已有：id / warning_id / counselor_id / log_type / content / create_time
   补：状态流转轨迹。既有 from_status/to_status 才能把时间轴画成"状态是怎么走的"，
   而不是一串并列的记录。
   ────────────────────────────────────────────────────────────────────────── */
ALTER TABLE intervention_log ADD
    target       NVARCHAR(200)  NULL,   -- 谈话对象（学生本人/家长/导师）
    contact_time DATETIME2      NULL,   -- 实际接触时间，可能早于录入时间
    from_status  NVARCHAR(40)   NULL,   -- 本条记录引发的流转：从
    to_status    NVARCHAR(40)   NULL,   -- 到。两者由后端状态机写入，前端不可指定
    deleted      BIT            NOT NULL CONSTRAINT DF_log_deleted DEFAULT 0;
GO

CREATE INDEX idx_log_warning ON intervention_log(warning_id, create_time);
GO


/* ── 9. intervention_plan ─────────────────────────────────────────────────────
   已有：id / title / cover_image / summary / content / target_grade / target_problem / target_risk
   补：方案编码、目标学院、权重。
   ⚠️ target_college 是必须新增的列——既有表没有，而"临床医学院专属方案"这条
      演示线（大四 + 就业 + 抑郁耦合）正靠它命中。
   ⚠️ cover_gradient 也入库，不是前端算出来的：
      封面图（/img/plan 目录下的 jpg）缺失时，PlanCard 会回落到这条渐变，
      保证零素材也能演示。
      用哈希按 planCode 推导看似省一列，但渐变是逐条手配的配色——推导会给"危机"
      方案配出与语义无关的颜色。而且存入库后 mock 与真实后端返回的负载逐字段相同，
      契约比对不会出现无意义的差异。
   ────────────────────────────────────────────────────────────────────────── */
ALTER TABLE intervention_plan ADD
    plan_code      NVARCHAR(40)   NULL,   -- PLAN_EMPLOY_01
    target_college NVARCHAR(100)  NULL,   -- NULL = 全院通用
    priority       INT            NOT NULL CONSTRAINT DF_plan_priority DEFAULT 0,
    read_minutes   INT            NULL,
    status         INT            NOT NULL CONSTRAINT DF_plan_status  DEFAULT 1,
    create_time    DATETIME2      NULL     CONSTRAINT DF_plan_create  DEFAULT GETDATE(),
    update_time    DATETIME2      NULL,
    deleted        BIT            NOT NULL CONSTRAINT DF_plan_deleted DEFAULT 0,
    -- cover_gradient 刻意排在最后：生产库里它是后续单独 ALTER 补的，排在末尾。
    -- 列顺序不影响任何功能（全部按列名访问），但排在这里能让本脚本在空库上
    -- 建出与生产库**逐列同序**的结构 —— 结构 diff 为空才是真正的"可复现"。
    cover_gradient NVARCHAR(200)  NULL;
GO

CREATE UNIQUE INDEX uk_plan_code ON intervention_plan(plan_code);
-- 匹配排序：问题标签 → 目标学院/年级 → 状态
CREATE INDEX idx_plan_match ON intervention_plan(target_problem, target_college, target_grade, status, priority);
GO


/* ============================================================================
   二、新增表
   ============================================================================ */

/* ── 10. audit_log ────────────────────────────────────────────────────────────
   高危详情查看、干预记录写入、状态流转、结案都必须留痕。
   这既是合规要求，也是"分级披露不是靠前端藏字段"这个论点的证据链。
   ────────────────────────────────────────────────────────────────────────── */
CREATE TABLE audit_log (
    id          BIGINT        IDENTITY(1,1) NOT NULL,
    user_id     BIGINT        NULL,
    username    NVARCHAR(100) NULL,
    real_name   NVARCHAR(100) NULL,
    role        NVARCHAR(40)  NULL,
    action      NVARCHAR(100) NOT NULL,   -- VIEW_CRISIS_DETAIL / ADD_INTERVENTION_LOG / CLOSE_ALERT / LOGIN
    target_type NVARCHAR(40)  NULL,       -- WARNING / RECORD / STUDENT
    target_id   NVARCHAR(64)  NULL,
    detail      NVARCHAR(MAX) NULL,       -- 结构化摘要 JSON，含本次实际返回的披露层级
    ip          NVARCHAR(64)  NULL,
    user_agent  NVARCHAR(500) NULL,
    create_time DATETIME2     NULL CONSTRAINT DF_audit_create DEFAULT GETDATE(),
    CONSTRAINT PK_audit_log PRIMARY KEY (id)
);
GO

CREATE INDEX idx_audit_user_time ON audit_log(user_id, create_time);
CREATE INDEX idx_audit_target    ON audit_log(target_type, target_id);
CREATE INDEX idx_audit_action    ON audit_log(action, create_time);
GO


/* ── 11. invite_code ──────────────────────────────────────────────────────────
   不开放辅导员自助注册，但也不把明文初始密码写进 SQL 脚本。
   预置账号 password 留空 + status=0，凭邀请码首次设置密码激活。
   ────────────────────────────────────────────────────────────────────────── */
CREATE TABLE invite_code (
    id          INT           IDENTITY(1,1) NOT NULL,
    code        NVARCHAR(64)  NOT NULL,
    college     NVARCHAR(100) NULL,   -- 激活后账号绑定的学院
    grade       NVARCHAR(40)  NULL,
    max_use     INT           NOT NULL CONSTRAINT DF_invite_max  DEFAULT 1,
    used_count  INT           NOT NULL CONSTRAINT DF_invite_used DEFAULT 0,
    expire_time DATETIME2     NULL,
    status      INT           NOT NULL CONSTRAINT DF_invite_stat DEFAULT 1,
    remark      NVARCHAR(200) NULL,
    create_time DATETIME2     NULL CONSTRAINT DF_invite_create DEFAULT GETDATE(),
    update_time DATETIME2     NULL,
    deleted     BIT           NOT NULL CONSTRAINT DF_invite_del    DEFAULT 0,
    CONSTRAINT PK_invite_code PRIMARY KEY (id)
);
GO

CREATE UNIQUE INDEX uk_invite_code ON invite_code(code);
GO


/* ============================================================================
   三、自检 —— 执行后应当看到 11 张表，每张表的列数如下
   ============================================================================ */
SELECT t.name                        AS 表名,
       COUNT(c.column_id)            AS 列数
  FROM sys.tables t
  JOIN sys.columns c ON c.object_id = t.object_id
 WHERE t.name IN ('sys_user','sys_student_info','scale_info','scale_question',
                  'assessment_record','assessment_answer','warning_record',
                  'intervention_log','intervention_plan','audit_log','invite_code')
 GROUP BY t.name
 ORDER BY t.name;
GO
