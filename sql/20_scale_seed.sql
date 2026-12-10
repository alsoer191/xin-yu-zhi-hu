/* ============================================================================
   心语智护 —— 题库种子（SQL Server）　20_scale_seed.sql

   ⚠️ 本文件由脚本机器生成，不要手工编辑 —— 改了会在下次重新生成时被覆盖。
      源真：
        src/utils/scoring.js            量表元信息（分值域两端点、计分规则、分界值表）
        src/mock/data/scales.js         66 道题目（题号、选项、反向计分、危机条目）
      源文件 SHA256（前 16 位）：
        scoring.js  93b956f36d72d518
        scales.js   a516642d0f06d128
      生成日期：2026-09-21

   ⚠️ 反向计分题号（答辩考点，逐条核对过）：
        SDS  第 2、5、6、11、12、14、16、17、18、20 题   共 10 题（1~4 级评分）
        SAS  第 5、9、13、17、19 题                     共 5 题（1~4 级评分）
        PHQ / GAD / C-SSRS 无反向题

   ⚠️ 危机条目：PHQ-9 第 9 题、C-SSRS 全 6 题。得分 > crisis_threshold 即阳性，
      阈值为 0 表示"得 1 分就触发"——这是灵敏度优先取向的落地，不要改成 >1。

   ⚠️ scale_info.id 用 IDENTITY_INSERT 显式指定，不走自增：
      这 7 个 id 是前后端共享契约（assessment_record.scale_id、前端 SCALE_ID 映射），
      靠自增顺序碰运气会在任何一次重跑后错位。
   ============================================================================ */

USE [db_xinyu_zhi_hu];
GO

SET NOCOUNT ON;
GO

/* ---------------------------------------------------------------------------
   幂等重建。
   ⚠️ 会清空这两张表。scale_id 是 assessment_record 的逻辑外键，若库里已有真实
      测评数据，重跑会让历史记录指向不存在的量表 —— 演示库可接受，生产不行。
   --------------------------------------------------------------------------- */
DELETE FROM scale_question;
DELETE FROM scale_info;
GO

SET IDENTITY_INSERT scale_info ON;
GO

/* ── scale_info：7 张量表 ────────────────────────────────────────────────────
   description 与 intro 同值：description 是既有列（保留填充），intro 是接口字段名。
   两者都写，是为了不让取值方在"该读哪个"上产生歧义。
   -------------------------------------------------------------------------- */
INSERT INTO scale_info (id, scale_name, description, total_questions, create_time, paper_code, short_name, level, score_min, score_base, scoring_rule, threshold_json, positive_cutoff, estimated_minutes, intro, status) VALUES (1, N'PHQ-2 抑郁初筛', N'过去两周内，你有多少时候受到以下问题困扰？仅 2 题，用于快速识别是否需要进一步评估。', 2, GETDATE(), N'PHQ2', N'PHQ-2', 1, 0, 3, N'SUM', N'[{"max":2,"level":"NONE"},{"max":6,"level":"LOW"}]', 3, 1, N'过去两周内，你有多少时候受到以下问题困扰？仅 2 题，用于快速识别是否需要进一步评估。', 1);
INSERT INTO scale_info (id, scale_name, description, total_questions, create_time, paper_code, short_name, level, score_min, score_base, scoring_rule, threshold_json, positive_cutoff, estimated_minutes, intro, status) VALUES (2, N'GAD-2 焦虑初筛', N'过去两周内，你有多少时候受到以下问题困扰？仅 2 题，与 PHQ-2 配套使用。', 2, GETDATE(), N'GAD2', N'GAD-2', 1, 0, 3, N'SUM', N'[{"max":2,"level":"NONE"},{"max":6,"level":"LOW"}]', 3, 1, N'过去两周内，你有多少时候受到以下问题困扰？仅 2 题，与 PHQ-2 配套使用。', 1);
INSERT INTO scale_info (id, scale_name, description, total_questions, create_time, paper_code, short_name, level, score_min, score_base, scoring_rule, threshold_json, positive_cutoff, estimated_minutes, intro, status) VALUES (3, N'PHQ-9 抑郁筛查', N'国际通用的抑郁筛查量表，共 9 题。第 9 题为危机条目，作答后系统会自动评估风险。', 9, GETDATE(), N'PHQ9', N'PHQ-9', 2, 0, 3, N'SUM', N'[{"max":4,"level":"NONE"},{"max":9,"level":"LOW"},{"max":14,"level":"MEDIUM"},{"max":999,"level":"HIGH"}]', NULL, 3, N'国际通用的抑郁筛查量表，共 9 题。第 9 题为危机条目，作答后系统会自动评估风险。', 1);
INSERT INTO scale_info (id, scale_name, description, total_questions, create_time, paper_code, short_name, level, score_min, score_base, scoring_rule, threshold_json, positive_cutoff, estimated_minutes, intro, status) VALUES (4, N'GAD-7 焦虑筛查', N'国际通用的广泛性焦虑筛查量表，共 7 题，常与 PHQ-9 配套使用。', 7, GETDATE(), N'GAD7', N'GAD-7', 2, 0, 3, N'SUM', N'[{"max":4,"level":"NONE"},{"max":9,"level":"LOW"},{"max":14,"level":"MEDIUM"},{"max":999,"level":"HIGH"}]', NULL, 2, N'国际通用的广泛性焦虑筛查量表，共 7 题，常与 PHQ-9 配套使用。', 1);
INSERT INTO scale_info (id, scale_name, description, total_questions, create_time, paper_code, short_name, level, score_min, score_base, scoring_rule, threshold_json, positive_cutoff, estimated_minutes, intro, status) VALUES (5, N'SDS 抑郁自评量表', N'Zung 抑郁自评量表，共 20 题，含 10 道反向计分题。已有中国常模，分界值 53 分。', 20, GETDATE(), N'SDS', N'SDS', 2, 1, 4, N'SUM_X125', N'[{"max":52,"level":"NONE"},{"max":62,"level":"LOW"},{"max":72,"level":"MEDIUM"},{"max":999,"level":"HIGH"}]', NULL, 5, N'Zung 抑郁自评量表，共 20 题，含 10 道反向计分题。已有中国常模，分界值 53 分。', 1);
INSERT INTO scale_info (id, scale_name, description, total_questions, create_time, paper_code, short_name, level, score_min, score_base, scoring_rule, threshold_json, positive_cutoff, estimated_minutes, intro, status) VALUES (6, N'SAS 焦虑自评量表', N'Zung 焦虑自评量表，共 20 题，含 5 道反向计分题。已有中国常模，分界值 50 分。', 20, GETDATE(), N'SAS', N'SAS', 2, 1, 4, N'SUM_X125', N'[{"max":49,"level":"NONE"},{"max":59,"level":"LOW"},{"max":69,"level":"MEDIUM"},{"max":999,"level":"HIGH"}]', NULL, 5, N'Zung 焦虑自评量表，共 20 题，含 5 道反向计分题。已有中国常模，分界值 50 分。', 1);
INSERT INTO scale_info (id, scale_name, description, total_questions, create_time, paper_code, short_name, level, score_min, score_base, scoring_rule, threshold_json, positive_cutoff, estimated_minutes, intro, status) VALUES (7, N'C-SSRS 危机风险筛查', N'哥伦比亚自杀严重程度评定量表（筛查版）。任一题目阳性即触发危机响应，由人工接管。', 6, GETDATE(), N'CSSRS', N'C-SSRS', 3, 0, 3, N'CRISIS', N'[]', NULL, 2, N'哥伦比亚自杀严重程度评定量表（筛查版）。任一题目阳性即触发危机响应，由人工接管。', 1);
GO

SET IDENTITY_INSERT scale_info OFF;
GO

SET IDENTITY_INSERT scale_question ON;
GO

/* ── scale_question：66 道题 ───────────────────────────────────────────────── */

-- PHQ-2 抑郁初筛（2 题）　反向计分：无　危机条目：无
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (1001, 1, N'PHQ2', 1, N'做事时提不起劲或没有兴趣', NULL, 0, 0, 0, N'[{"label":"完全不会","score":0},{"label":"好几天","score":1},{"label":"一半以上的天数","score":2},{"label":"几乎每天","score":3}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (1002, 1, N'PHQ2', 2, N'感到心情低落、沮丧或绝望', NULL, 0, 0, 0, N'[{"label":"完全不会","score":0},{"label":"好几天","score":1},{"label":"一半以上的天数","score":2},{"label":"几乎每天","score":3}]', GETDATE());

-- GAD-2 焦虑初筛（2 题）　反向计分：无　危机条目：无
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (2001, 2, N'GAD2', 1, N'感到紧张、焦虑或急切', NULL, 0, 0, 0, N'[{"label":"完全不会","score":0},{"label":"好几天","score":1},{"label":"一半以上的天数","score":2},{"label":"几乎每天","score":3}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (2002, 2, N'GAD2', 2, N'不能够停止或控制担忧', NULL, 0, 0, 0, N'[{"label":"完全不会","score":0},{"label":"好几天","score":1},{"label":"一半以上的天数","score":2},{"label":"几乎每天","score":3}]', GETDATE());

-- PHQ-9 抑郁筛查（9 题）　反向计分：无　危机条目：第 9 题
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (3001, 3, N'PHQ9', 1, N'做事时提不起劲或没有兴趣', NULL, 0, 0, 0, N'[{"label":"完全不会","score":0},{"label":"好几天","score":1},{"label":"一半以上的天数","score":2},{"label":"几乎每天","score":3}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (3002, 3, N'PHQ9', 2, N'感到心情低落、沮丧或绝望', NULL, 0, 0, 0, N'[{"label":"完全不会","score":0},{"label":"好几天","score":1},{"label":"一半以上的天数","score":2},{"label":"几乎每天","score":3}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (3003, 3, N'PHQ9', 3, N'入睡困难、睡不安稳或睡眠过多', NULL, 0, 0, 0, N'[{"label":"完全不会","score":0},{"label":"好几天","score":1},{"label":"一半以上的天数","score":2},{"label":"几乎每天","score":3}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (3004, 3, N'PHQ9', 4, N'感觉疲倦或没有活力', NULL, 0, 0, 0, N'[{"label":"完全不会","score":0},{"label":"好几天","score":1},{"label":"一半以上的天数","score":2},{"label":"几乎每天","score":3}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (3005, 3, N'PHQ9', 5, N'食欲不振或吃太多', NULL, 0, 0, 0, N'[{"label":"完全不会","score":0},{"label":"好几天","score":1},{"label":"一半以上的天数","score":2},{"label":"几乎每天","score":3}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (3006, 3, N'PHQ9', 6, N'觉得自己很糟，或觉得自己很失败，或让自己和家人失望', NULL, 0, 0, 0, N'[{"label":"完全不会","score":0},{"label":"好几天","score":1},{"label":"一半以上的天数","score":2},{"label":"几乎每天","score":3}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (3007, 3, N'PHQ9', 7, N'对事物专注有困难，例如阅读报纸或看电视时', NULL, 0, 0, 0, N'[{"label":"完全不会","score":0},{"label":"好几天","score":1},{"label":"一半以上的天数","score":2},{"label":"几乎每天","score":3}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (3008, 3, N'PHQ9', 8, N'动作或说话速度缓慢到别人已经察觉，或正好相反——烦躁、坐立不安、动来动去的情况比平时多', NULL, 0, 0, 0, N'[{"label":"完全不会","score":0},{"label":"好几天","score":1},{"label":"一半以上的天数","score":2},{"label":"几乎每天","score":3}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (3009, 3, N'PHQ9', 9, N'有不如死掉或用某种方式伤害自己的念头', NULL, 0, 1, 0, N'[{"label":"完全不会","score":0},{"label":"好几天","score":1},{"label":"一半以上的天数","score":2},{"label":"几乎每天","score":3}]', GETDATE());

-- GAD-7 焦虑筛查（7 题）　反向计分：无　危机条目：无
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (4001, 4, N'GAD7', 1, N'感到紧张、焦虑或急切', NULL, 0, 0, 0, N'[{"label":"完全不会","score":0},{"label":"好几天","score":1},{"label":"一半以上的天数","score":2},{"label":"几乎每天","score":3}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (4002, 4, N'GAD7', 2, N'不能够停止或控制担忧', NULL, 0, 0, 0, N'[{"label":"完全不会","score":0},{"label":"好几天","score":1},{"label":"一半以上的天数","score":2},{"label":"几乎每天","score":3}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (4003, 4, N'GAD7', 3, N'对各种各样的事情担忧过多', NULL, 0, 0, 0, N'[{"label":"完全不会","score":0},{"label":"好几天","score":1},{"label":"一半以上的天数","score":2},{"label":"几乎每天","score":3}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (4004, 4, N'GAD7', 4, N'很难放松下来', NULL, 0, 0, 0, N'[{"label":"完全不会","score":0},{"label":"好几天","score":1},{"label":"一半以上的天数","score":2},{"label":"几乎每天","score":3}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (4005, 4, N'GAD7', 5, N'由于不安而无法静坐', NULL, 0, 0, 0, N'[{"label":"完全不会","score":0},{"label":"好几天","score":1},{"label":"一半以上的天数","score":2},{"label":"几乎每天","score":3}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (4006, 4, N'GAD7', 6, N'变得容易烦恼或急躁', NULL, 0, 0, 0, N'[{"label":"完全不会","score":0},{"label":"好几天","score":1},{"label":"一半以上的天数","score":2},{"label":"几乎每天","score":3}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (4007, 4, N'GAD7', 7, N'感到似乎将有可怕的事情发生而害怕', NULL, 0, 0, 0, N'[{"label":"完全不会","score":0},{"label":"好几天","score":1},{"label":"一半以上的天数","score":2},{"label":"几乎每天","score":3}]', GETDATE());

-- SDS 抑郁自评量表（20 题）　反向计分：第 2、5、6、11、12、14、16、17、18、20 题　危机条目：无
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (5001, 5, N'SDS', 1, N'我觉得闷闷不乐，情绪低沉', NULL, 0, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (5002, 5, N'SDS', 2, N'我觉得一天之中早晨最好', NULL, 1, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (5003, 5, N'SDS', 3, N'我一阵阵哭出来或觉得想哭', NULL, 0, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (5004, 5, N'SDS', 4, N'我晚上睡眠不好', NULL, 0, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (5005, 5, N'SDS', 5, N'我吃得跟平常一样多', NULL, 1, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (5006, 5, N'SDS', 6, N'我与异性密切接触时和以往一样感到愉快', NULL, 1, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (5007, 5, N'SDS', 7, N'我发觉我的体重在下降', NULL, 0, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (5008, 5, N'SDS', 8, N'我有便秘的苦恼', NULL, 0, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (5009, 5, N'SDS', 9, N'我心跳比平时快', NULL, 0, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (5010, 5, N'SDS', 10, N'我无缘无故地感到疲乏', NULL, 0, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (5011, 5, N'SDS', 11, N'我的头脑跟平常一样清楚', NULL, 1, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (5012, 5, N'SDS', 12, N'我觉得经常做的事情并没有困难', NULL, 1, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (5013, 5, N'SDS', 13, N'我觉得不安而平静不下来', NULL, 0, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (5014, 5, N'SDS', 14, N'我对将来抱有希望', NULL, 1, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (5015, 5, N'SDS', 15, N'我比平常容易生气激动', NULL, 0, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (5016, 5, N'SDS', 16, N'我觉得作出决定是容易的', NULL, 1, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (5017, 5, N'SDS', 17, N'我觉得自己是个有用的人，有人需要我', NULL, 1, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (5018, 5, N'SDS', 18, N'我的生活过得很有意思', NULL, 1, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (5019, 5, N'SDS', 19, N'我认为如果我死了别人会生活得好些', NULL, 0, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (5020, 5, N'SDS', 20, N'平常感兴趣的事我仍然照样感兴趣', NULL, 1, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());

-- SAS 焦虑自评量表（20 题）　反向计分：第 5、9、13、17、19 题　危机条目：无
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (6001, 6, N'SAS', 1, N'我觉得比平常容易紧张和着急', NULL, 0, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (6002, 6, N'SAS', 2, N'我无缘无故地感到害怕', NULL, 0, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (6003, 6, N'SAS', 3, N'我容易心里烦乱或觉得惊恐', NULL, 0, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (6004, 6, N'SAS', 4, N'我觉得我可能将要发疯', NULL, 0, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (6005, 6, N'SAS', 5, N'我觉得一切都很好，也不会发生什么不幸', NULL, 1, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (6006, 6, N'SAS', 6, N'我手脚发抖打颤', NULL, 0, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (6007, 6, N'SAS', 7, N'我因为头痛、颈痛和背痛而苦恼', NULL, 0, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (6008, 6, N'SAS', 8, N'我感觉容易衰弱和疲乏', NULL, 0, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (6009, 6, N'SAS', 9, N'我觉得心平气和，并且容易安静坐着', NULL, 1, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (6010, 6, N'SAS', 10, N'我觉得心跳得很快', NULL, 0, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (6011, 6, N'SAS', 11, N'我因为一阵阵头晕而苦恼', NULL, 0, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (6012, 6, N'SAS', 12, N'我有晕倒发作，或觉得要晕倒似的', NULL, 0, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (6013, 6, N'SAS', 13, N'我呼气吸气都感到很容易', NULL, 1, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (6014, 6, N'SAS', 14, N'我手脚麻木和刺痛', NULL, 0, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (6015, 6, N'SAS', 15, N'我因为胃痛和消化不良而苦恼', NULL, 0, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (6016, 6, N'SAS', 16, N'我常常要小便', NULL, 0, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (6017, 6, N'SAS', 17, N'我的手常常是干燥温暖的', NULL, 1, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (6018, 6, N'SAS', 18, N'我脸红发热', NULL, 0, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (6019, 6, N'SAS', 19, N'我容易入睡并且一夜睡得很好', NULL, 1, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (6020, 6, N'SAS', 20, N'我做恶梦', NULL, 0, 0, 0, N'[{"label":"没有或很少时间","score":1},{"label":"小部分时间","score":2},{"label":"相当多时间","score":3},{"label":"绝大部分或全部时间","score":4}]', GETDATE());

-- C-SSRS 危机风险筛查（6 题）　反向计分：无　危机条目：第 1、2、3、4、5、6 题
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (7001, 7, N'CSSRS', 1, N'你是否希望自己已经死去，或者希望自己能一睡不醒？', NULL, 0, 1, 0, N'[{"label":"否","score":0},{"label":"是","score":1}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (7002, 7, N'CSSRS', 2, N'你是否曾经有过想结束自己生命的念头？', NULL, 0, 1, 0, N'[{"label":"否","score":0},{"label":"是","score":1}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (7003, 7, N'CSSRS', 3, N'你是否想过用某种方式伤害自己？如果有，是否想过具体的方法？', NULL, 0, 1, 0, N'[{"label":"否","score":0},{"label":"是","score":1}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (7004, 7, N'CSSRS', 4, N'你是否有过伤害自己的念头，并且为此做过一些准备或行动？', NULL, 0, 1, 0, N'[{"label":"否","score":0},{"label":"是","score":1}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (7005, 7, N'CSSRS', 5, N'你是否曾经尝试过伤害自己？', NULL, 0, 1, 0, N'[{"label":"否","score":0},{"label":"是","score":1}]', GETDATE());
INSERT INTO scale_question (id, scale_id, paper_code, question_no, content, dimension, is_reverse, is_crisis_item, crisis_threshold, options_json, create_time) VALUES (7006, 7, N'CSSRS', 6, N'你此刻是否仍然有伤害自己的念头？', NULL, 0, 1, 0, N'[{"label":"否","score":0},{"label":"是","score":1}]', GETDATE());
GO

SET IDENTITY_INSERT scale_question OFF;
GO

/* ---------------------------------------------------------------------------
   自检：应当输出 7 行量表、总计 66 道题、SDS 10 道反向题、SAS 5 道反向题、
         PHQ-9 1 个危机条目、C-SSRS 6 个危机条目。
   --------------------------------------------------------------------------- */
SELECT s.paper_code AS 量表,
       s.total_questions AS 声明题数,
       COUNT(q.id) AS 实际题数,
       SUM(CAST(q.is_reverse AS INT)) AS 反向题数,
       SUM(CAST(q.is_crisis_item AS INT)) AS 危机条目数,
       s.score_min AS 分值域下限,
       s.score_base AS 分值域上限,
       s.scoring_rule AS 计分规则
  FROM scale_info s
  LEFT JOIN scale_question q ON q.scale_id = s.id
 GROUP BY s.paper_code, s.total_questions, s.score_min, s.score_base, s.scoring_rule
 ORDER BY s.paper_code;

SELECT '题目总数' AS 项, COUNT(*) AS 值 FROM scale_question;
GO
