/* ============================================================================
   心语智护 —— 用户基础配置（任务12）　111_user_settings.sql

   ── 这张表解决什么问题 ──
   任务书要求"每个端口都能进行基础配置"，共六项：
     1. 桌宠开关        2. AI 声音配置      3. 密码重置
     4. 上下文记忆（默认长期）  5. 桌宠缩放比例   6. 语音识别开关（默认开）

   这六项的**作用域不一样**，所以不能塞进 sys_user 表：
     · 3 项（桌宠开关/缩放、语音识别、声音偏好、记忆策略）是"这个人这台设备怎么用"，
       属于个人偏好，必须每人一份；
     · 密码重置不是配置项，而是一个操作（见 AuthService 的 resetPassword），
       但用户要求"在基础配置里能改密码"，所以配置页里放了个入口，不落这张表。
   建一张 user_settings 表，一行对应用户，缺省值全部在 DDL 里给好 ——
   新用户第一次登录时不必先写一行（读不到就回落到默认值）。

   ── 与 application.yml 的分工 ──
     application.yml  app.ai.memory.* 是**系统上限**（长期最多带 20 轮），
                       运营层面定的，用户改不了；
     user_settings     context_long_term 是**用户偏好开关** ——
                       关掉就是短期（只带 4 轮），打开就是长期（最多 20 轮）。
   两者叠加：实际轮数 = 用户开关 ? long-term-turns : short-term-turns。
   ⚠️ 差别只在"带几轮进上下文"，消息本身两种策略都落库（见 110_ai_chat.sql）。

   ── 语音识别为什么默认开 ──
   任务书明确"语音识别开关默认打开"。桌面端的语音输入对打字慢、情绪激动时
   说不清话的学生很关键（说比写好打），默认开是把它当主路径而不是彩蛋；
   但**麦克风权限一定是浏览器弹窗征得的**，这个开关只控制"是否显示入口"。

   执行：mysql -u root -p --default-character-set=utf8mb4 db_xinyu_zhi_hu < 111_user_settings.sql
   ============================================================================ */

USE `db_xinyu_zhi_hu`;
SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS user_settings (
    id                BIGINT       NOT NULL AUTO_INCREMENT,
    -- 一个用户一行
    user_id           BIGINT       NOT NULL,

    -- ① 桌宠开关：1=登录后显示桌宠
    pet_enabled       TINYINT(1)   NOT NULL DEFAULT 1,
    -- ⑤ 桌宠缩放：0.6 ~ 1.6，默认 1.0（前端按这个值设 transform: scale）
    pet_scale         DECIMAL(3,2) NOT NULL DEFAULT 1.00,

    -- ② AI 声音：朗读时用的音色标识。空串=浏览器默认音色（各平台不同，但都能用）；
    --    其它值是浏览器 speechSynthesis 的 voice.name（前端从可用音色里选）
    ai_voice          VARCHAR(128) NOT NULL DEFAULT '',
    -- 朗读语速 0.6 ~ 1.6，默认 1.0
    ai_voice_rate     DECIMAL(3,2) NOT NULL DEFAULT 1.00,

    -- ④ 上下文记忆：1=长期记忆（默认），0=短期记忆
    --    ⚠️ 默认值是 1（长期），与任务书"默认长期记忆"一致
    context_long_term TINYINT(1)   NOT NULL DEFAULT 1,

    -- ⑥ 语音识别开关：1=显示语音输入入口（默认开）
    speech_enabled    TINYINT(1)   NOT NULL DEFAULT 1,

    create_time       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,

    PRIMARY KEY (id),
    UNIQUE KEY uk_user (user_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_general_ci
  COMMENT = '用户基础配置（任务12：桌宠/AI声音/记忆策略/缩放/语音识别）';