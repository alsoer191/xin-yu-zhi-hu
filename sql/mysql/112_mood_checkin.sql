/* ============================================================================
   心语智护 —— 情绪打卡（任务8）　112_mood_checkin.sql

   ── 这张表解决什么问题 ──
   测评是"每 4 个月做一次"的横断面快照，看得见趋势，看不见波动。
   学生周一崩、周三好、周五又崩，在测评里只会被压成一个平均值 ——
   而这个"波动"恰恰是辅导员最该知道的东西（突然的塌方比长期偏低更危险）。

   情绪打卡就是补上这条日粒度曲线：一天一条，五级情绪 + 一句备注。

   ── 为什么是"一天一条" ──
   UNIQUE (user_id, checkin_date) 让"今天点错了"变成"改一下"而不是"多一条"。
   允许一天多条的话，同一天的情绪会被重复计入周平均，
   而现实中人容易在状态好的时候多点几次 —— 平均分就被系统性抬高了。

   ── 五级情绪为什么存 level 而不是只存分数 ──
   分数的语义由前端选色板决定（1=状态良好 … 5=严重不适），
   一旦以后调整色板或被要求"四级制"，只有 level 的映射还解释得清；
   光存一个 1~5 的数字，过半年没人说得准 3 到底是"烦躁"还是"低落"。
   所以 level + score 一起存：level 是语义，score 是画折线用的有序位置。

   ── 与预警链路的关系（重要）──
   **不参与**测评预警判定。情绪打卡是自我觉察工具，不是筛查工具；
   一旦"连打几天低落就自动建工单"，学生会立刻停止打卡，数据也就全废了。
   辅导员端看到的是"打卡趋势"，是否跟进由人判断。

   ── 情绪单打包 ──
   任务书要求"情绪单打包存记录可随时观看"。这里不建第二张表：
   周报是按 (user_id, 周区间) 查询后**实时组装**出来的，存表反而会出现
   "打卡改了、周报没更新"的不一致。导出成 PDF/图片是前端的事（打印样式），
   后端只提供稳定的周/区间查询接口。

   执行：mysql -u root -p --default-character-set=utf8mb4 db_xinyu_zhi_hu < 112_mood_checkin.sql
   ============================================================================ */

USE `db_xinyu_zhi_hu`;
SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS mood_checkin (
    id           BIGINT      NOT NULL AUTO_INCREMENT,
    user_id      BIGINT      NOT NULL,
    -- 打卡日期（只有日期没有时间）。一天一条的唯一键
    checkin_date DATE        NOT NULL,
    -- 五级情绪：1 状态良好 / 2 情绪平稳 / 3 情绪烦躁 / 4 情绪低落 / 5 严重不适
    -- 语义以 level 为准，前端据此选颜色与文案
    mood_level   TINYINT     NOT NULL,
    -- 有序分数，与 level 同值。单独留一列是为了画图时不用关心 level 的语义，
    -- 也让以后"四级改五级"之类的调整不至于把历史曲线全部打乱
    mood_score   TINYINT     NOT NULL,
    -- 影响情绪的关键词（逗号分隔，如 "学业,睡眠"）。可空
    tags         VARCHAR(255)         DEFAULT NULL,
    -- 一句话备注（"为什么今天是这样"）。可空
    note         VARCHAR(500)         DEFAULT NULL,
    create_time  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    -- 一天一条：重复提交走更新，不新增
    UNIQUE KEY uk_user_date (user_id, checkin_date),
    -- 周趋势 / 任意区间：按人取一段日期
    KEY idx_user_date (user_id, checkin_date)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_general_ci
  COMMENT = '情绪打卡（任务8）：一天一条，用于周趋势与情绪单';