/* ============================================================================
   心语智护 —— AI 对话历史（任务13 上下文记忆）　110_ai_chat.sql

   ── 这张表解决什么问题 ──
   树洞原来只有单轮：每句话都被当成"第一次见面"。
   学生说「我今天考试挂了」，下一句「那怎么办」会被理解成没头没尾的一句 ——
   模型只能泛泛地回，因为它根本不知道"那"指的是什么。

   任务书要求「上下文记忆设置（默认长期记忆，关闭开关就是短期记忆）」，
   要做出长期记忆，就必须把对话留下来。所以有了这张表。

   ── 两条记忆策略（用户可在【基础配置】里切换）──
     长期（默认）：同一会话的历史一直保留，下次打开继续用同一个会话号，
                   就能接着上回的聊。回复里会体现"我记得你之前说过……"。
     短期：      只带最近 CONTEXT_TURNS 轮进模型，更早的仍在库里可查，
                   但不进上下文 —— 相当于"记得刚才几句，不记得上周"。

   ⚠️ 两种策略的差别只在于「带几轮进上下文」，不是「存不存」。
      存是必须的：不存就无法实现长期，也无法事后排查模型为什么这么回。

   ── 与预警链路的关系（重要）──
   这张表**不参与**任何预警判定：树洞不建工单、不通知辅导员、不做诊断。
   危机词命中的处理仍由 AiService 的固定文案兜底（那才是安全边界）。
   也就是说，学生在这里说的话不会被拿去算风险等级 ——
   这是刻意的：树洞的前提是"可以随便说"，一旦它变成举报渠道，学生就不会说实话了。

   ── 索引 ──
   idx_session  (session_id, id)：取某会话最近 N 条，按 id 倒序 LIMIT。
   idx_user     (user_id, session_id)：校验"这个会话号是不是你的"，
                                  以及"你上次用的是哪个会话号"。

   执行：mysql -u root -p --default-character-set=utf8mb4 db_xinyu_zhi_hu < 110_ai_chat.sql
   ============================================================================ */

USE `db_xinyu_zhi_hu`;
SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS ai_chat_message (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    -- 会话号：形如 AI20261110123045-7F3A1C。前端持有，服务端用它取上下文
    session_id  VARCHAR(64)  NOT NULL,
    -- 归属用户。用于校验会话号归属，防止拿别人的号续聊
    user_id     BIGINT       NOT NULL,
    -- user / assistant。只允许这两个值（见 AiService 的写入点）
    role        VARCHAR(16)  NOT NULL,
    -- 消息正文。LONGTEXT 而不是 TEXT：模型回复偶尔会很长，
    -- 且 TEXT 的 65535 字节在 utf8mb4 下只有约 21845 汉字
    content     LONGTEXT     NOT NULL,
    -- 本轮是否命中危机词。留痕用于事后复盘，**不驱动**任何预警逻辑
    crisis      TINYINT(1)   NOT NULL DEFAULT 0,
    create_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_session (session_id, id),
    KEY idx_user (user_id, session_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_general_ci
  COMMENT = 'AI 树洞对话历史（任务13 上下文记忆）';