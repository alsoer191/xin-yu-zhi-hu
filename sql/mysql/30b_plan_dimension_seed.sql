-- 优化4：13 维度适配方案种子（每维度 2 篇，测评完按报告分配，至少 3 个、可看更多）
-- 幂等：按 plan_code 唯一，已存在则更新内容

START TRANSACTION;

INSERT INTO intervention_plan (title, summary, content, target_problem, priority, read_minutes, status, create_time, update_time, deleted, plan_code) VALUES ('情绪低落持续两周以上时，先做的三件小事', '识别、记录、恢复日常节律', '1. 先给情绪一个名字。把"我不太好"拆成具体的：是提不起劲、是睡不着，还是什么都不想吃。能说清楚的部分，才谈得上处理。

2. 记录三天的"能做"而不是"该做"。很多人卡在"我应该早点睡、应该去上课"，这些句子只会加重自责。换成"今天做到了洗脸、吃了一口饭"，把它们写下来。

3. 守住一条底线节律：固定的起床时间。哪怕前一晚没睡好也按时起，光照和作息是情绪最便宜的支点。

什么时候该找人：如果这种低落连续两周以上，或者出现"活着没意思"的念头，请到心理中心或医院门诊，这不是软弱，是效率更高的一条路。', '抑郁', 80, 3, 1, NOW(), NOW(), 0, 'PLAN_DEPRESS_OPT01')
ON DUPLICATE KEY UPDATE title=VALUES(title), summary=VALUES(summary), content=VALUES(content), target_problem=VALUES(target_problem), priority=VALUES(priority), read_minutes=VALUES(read_minutes), status=1, update_time=NOW(), deleted=0;

INSERT INTO intervention_plan (title, summary, content, target_problem, priority, read_minutes, status, create_time, update_time, deleted, plan_code) VALUES ('行为激活：当"什么都不想做"的时候', '从最小动作重新接通生活', '"不想做"和"不做"会互相喂养：越不动，越没有力气动。行为激活的思路不是等有了动力再动，而是先动一点点，让动力跟上来。

怎么做：
1. 列出 5 件过去让你稍微好受一点的小事（散步十分钟、洗个热水澡、给一个人发条消息）。
2. 每天只挑一件，定一个具体时间点，比如"晚饭后 7 点，下楼走 8 分钟"。
3. 做完就打勾，只记录做了没有，不评价做得如何。

指标不是"开心了没有"，而是"今天有没有动"。恶化时请先停止独自硬扛，找辅导员或心理老师聊一次。', '抑郁', 78, 3, 1, NOW(), NOW(), 0, 'PLAN_DEPRESS_OPT02')
ON DUPLICATE KEY UPDATE title=VALUES(title), summary=VALUES(summary), content=VALUES(content), target_problem=VALUES(target_problem), priority=VALUES(priority), read_minutes=VALUES(read_minutes), status=1, update_time=NOW(), deleted=0;

INSERT INTO intervention_plan (title, summary, content, target_problem, priority, read_minutes, status, create_time, update_time, deleted, plan_code) VALUES ('焦虑发作时的 5 分钟稳定技术', '把身体的警报先按下来', '心慌、手抖、脑子一片空白的时候，讲道理是没有用的 —— 先处理身体。

4-7-8 呼吸：吸气 4 秒，屏住 7 秒，呼气 8 秒，重复 5 轮。呼气比吸气长是关键，它把副交感神经系统拉回来。

5-4-3-2-1 着陆：说出眼前 5 样看见的东西、4 样能摸到的、3 种听到的声音、2 种闻到的气味、1 种嘴里的味道。这一步的作用是把注意力从"如果……怎么办"拉回到当下的房间。

焦虑不是需要立刻消灭的敌人。它会来，也会走，这几分钟的任务只是陪它过去。', '焦虑', 85, 3, 1, NOW(), NOW(), 0, 'PLAN_ANXIETY_OPT03')
ON DUPLICATE KEY UPDATE title=VALUES(title), summary=VALUES(summary), content=VALUES(content), target_problem=VALUES(target_problem), priority=VALUES(priority), read_minutes=VALUES(read_minutes), status=1, update_time=NOW(), deleted=0;

INSERT INTO intervention_plan (title, summary, content, target_problem, priority, read_minutes, status, create_time, update_time, deleted, plan_code) VALUES ('把"如果我做不到"拆成可以处理的小块', '焦虑背后的具体担忧清单', '焦虑常常是一个没有边界的"万一"。把它写下来，它就会缩小成几件具体的事。

练习：拿一张纸分两栏。左边写"我担心的事"，一句一条，越具体越好（不是"我完了"，而是"下周三的答辩会卡壳"）。右边写"我能做的第一步"（不是"准备好"，而是"今晚把 PPT 前三页改完"）。

你会发现两件事：很多担心没有对应的动作（那不是你现在要解决的问题），而有对应动作的那些，第一步往往比想象中小。

如果焦虑已经影响到进食、睡眠，或者伴有明显的躯体症状，请到门诊排查一下。', '焦虑', 72, 3, 1, NOW(), NOW(), 0, 'PLAN_ANXIETY_OPT04')
ON DUPLICATE KEY UPDATE title=VALUES(title), summary=VALUES(summary), content=VALUES(content), target_problem=VALUES(target_problem), priority=VALUES(priority), read_minutes=VALUES(read_minutes), status=1, update_time=NOW(), deleted=0;

INSERT INTO intervention_plan (title, summary, content, target_problem, priority, read_minutes, status, create_time, update_time, deleted, plan_code) VALUES ('压力管理的核心：给时间做减法而不是加法', '识别真实负荷，砍掉伪任务', '压力大时最常见的反应是"再挤一点时间出来"，结果越挤越崩。

1. 做一次真实的负荷统计：把这一周所有"必须做"的事列出来，标注实际所需时长。多数人会发现自己估的时长只有实际的六成。
2. 找出三类可以砍的：别人期待但与你无关的、可以延后的、可以做得"够用就行"的。
3. 每天留一段 30 分钟的空档不安排任何事 —— 它不是为了休息，是为了吸收意外。

压力的有害之处不在强度，而在"无法预测"和"无法停止"。给它一个可预测的边界，身体就松一点。', '压力', 76, 3, 1, NOW(), NOW(), 0, 'PLAN_STRESS_OPT05')
ON DUPLICATE KEY UPDATE title=VALUES(title), summary=VALUES(summary), content=VALUES(content), target_problem=VALUES(target_problem), priority=VALUES(priority), read_minutes=VALUES(read_minutes), status=1, update_time=NOW(), deleted=0;

INSERT INTO intervention_plan (title, summary, content, target_problem, priority, read_minutes, status, create_time, update_time, deleted, plan_code) VALUES ('考试周的低成本续航清单', '睡眠、饮食、短休的底线', '考试周不需要完美作息，需要几条底线。

睡眠：宁可少睡，不可熬夜到通宵。通宵之后记忆巩固会崩，第二天学的进不去。连续几天 5 小时，不如每天 6.5 小时。

短休：每 50 分钟起身 3 分钟，看远处。这 3 分钟不是浪费，是把注意力的池子重新蓄水。

饮食：少量多餐，避免用高糖饮料撑过去 —— 血糖波动本身就是焦虑的放大器。

最后一条：压力大时容易把"没复习完"等同于"我这个人不行"。把这两件事分开，是第一件要练的事。', '压力', 70, 3, 1, NOW(), NOW(), 0, 'PLAN_STRESS_OPT06')
ON DUPLICATE KEY UPDATE title=VALUES(title), summary=VALUES(summary), content=VALUES(content), target_problem=VALUES(target_problem), priority=VALUES(priority), read_minutes=VALUES(read_minutes), status=1, update_time=NOW(), deleted=0;

INSERT INTO intervention_plan (title, summary, content, target_problem, priority, read_minutes, status, create_time, update_time, deleted, plan_code) VALUES ('把"我不行"还原成具体的这一次', '区分能力判断和事件评价', '自卑最典型的表现是把一次具体的失败翻译成关于整个人的结论：考砸一次 ="我根本学不会"，被拒绝一次 ="我不值得被喜欢"。

练习：遇到这类句子时，问三个问题。
1. 这次具体发生了什么？（事实，不带评价）
2. 这件事说明我在这个情境下，哪一项准备不足？（范围可界定）
3. 如果是我的朋友遇到这件事，我会怎么对他说？

第三个问题往往能立刻把语气软下来 —— 我们对别人比对自己宽松得多，而这个宽松其实更接近事实。

自卑不是要"变得自信"，而是把评价的粒度从"整个人"缩小到"这件事"。', '自卑', 60, 3, 1, NOW(), NOW(), 0, 'PLAN_SELF_ESTEEM_OPT07')
ON DUPLICATE KEY UPDATE title=VALUES(title), summary=VALUES(summary), content=VALUES(content), target_problem=VALUES(target_problem), priority=VALUES(priority), read_minutes=VALUES(read_minutes), status=1, update_time=NOW(), deleted=0;

INSERT INTO intervention_plan (title, summary, content, target_problem, priority, read_minutes, status, create_time, update_time, deleted, plan_code) VALUES ('建立自我效能感的三个小实验', '用可完成的动作积累证据', '自我效能感不是靠鼓励长出来的，是靠"我做到了"的经验积累出来的。

实验一：选一件你明确能完成的小事（不是挑战，是肯定能做成的），每天固定做。目标不是这件事本身，是给大脑提供反例。

实验二：记录"我做过但没算数"的事。很多人把帮助别人、按时交付、坚持锻炼都视为理所当然，只把失败记在账上。把这些补记进去。

实验三：把"我不会"改成"我还没学会"，并在后面加一个具体路径，比如"我还没学会做数据分析，可以从 Excel 透视表开始"。

三个实验都不需要意志力，只需要重复。', '自卑', 58, 3, 1, NOW(), NOW(), 0, 'PLAN_SELF_ESTEEM_OPT08')
ON DUPLICATE KEY UPDATE title=VALUES(title), summary=VALUES(summary), content=VALUES(content), target_problem=VALUES(target_problem), priority=VALUES(priority), read_minutes=VALUES(read_minutes), status=1, update_time=NOW(), deleted=0;

INSERT INTO intervention_plan (title, summary, content, target_problem, priority, read_minutes, status, create_time, update_time, deleted, plan_code) VALUES ('情绪没有好坏，只有来和去', '认识情绪波动本身', '情绪波动的强度大，不代表你不稳定，很多时候只是你对身体信号更敏感。真正值得关注的是：波动之后你能不能回到基线，以及回来需要多久。

一个简单的记录：每天睡前给今天打一个 1~5 分，并写一个词形容。一周之后回看，你会看到模式 —— 哪几天最低、和什么事有关、恢复用多久。

另外记住两件事：情绪的高峰通常只持续 90 秒左右，之后延续的是我们对它的评价；情绪不稳定本身也受睡眠、咖啡因、月经周期影响，这些是生理变量，不是你的人格缺陷。', '情绪稳定性', 50, 3, 1, NOW(), NOW(), 0, 'PLAN_EMOTION_OPT09')
ON DUPLICATE KEY UPDATE title=VALUES(title), summary=VALUES(summary), content=VALUES(content), target_problem=VALUES(target_problem), priority=VALUES(priority), read_minutes=VALUES(read_minutes), status=1, update_time=NOW(), deleted=0;

INSERT INTO intervention_plan (title, summary, content, target_problem, priority, read_minutes, status, create_time, update_time, deleted, plan_code) VALUES ('情绪上来那 90 秒，你可以做什么', '给冲动期一个缓冲', '情绪最强烈的那一瞬间，前额叶是几乎离线的 —— 这时候做的决定，事后往往后悔。

缓冲三步：
1. 停。不要在这时候发消息、做决定、提分手、退群。
2. 命名。"我现在是愤怒"，说出来或者写下来。命名本身会降低杏仁核的活动。
3. 换场景。离开这个房间 5 分钟，去接杯水，走到窗边。

90 秒之后，情绪的峰值已经过去。真正要处理的事情，那时候再处理也不迟。', '情绪稳定性', 48, 3, 1, NOW(), NOW(), 0, 'PLAN_EMOTION_OPT10')
ON DUPLICATE KEY UPDATE title=VALUES(title), summary=VALUES(summary), content=VALUES(content), target_problem=VALUES(target_problem), priority=VALUES(priority), read_minutes=VALUES(read_minutes), status=1, update_time=NOW(), deleted=0;

INSERT INTO intervention_plan (title, summary, content, target_problem, priority, read_minutes, status, create_time, update_time, deleted, plan_code) VALUES ('把大目标切成"今天能做完"的一步', '降低启动成本', '拖延往往不是懒，是任务在脑子里太大、太模糊，大脑拒绝启动。

方法：把"写论文"改成"打开文档，把提纲的第一条写出来"。判断标准是这一小步能否在 20 分钟内完成 —— 如果还觉得重，就继续切。

完成之后要停下来，给自己一个明确的"做完了"。大脑需要这个信号，否则它会认为你一直处在未完成状态，反而更累。

一周之后回看那些打勾的小步，你的自我评价会自然往上走一点 —— 这是证据，不是安慰。', '自我效能感', 56, 3, 1, NOW(), NOW(), 0, 'PLAN_EFFICACY_OPT11')
ON DUPLICATE KEY UPDATE title=VALUES(title), summary=VALUES(summary), content=VALUES(content), target_problem=VALUES(target_problem), priority=VALUES(priority), read_minutes=VALUES(read_minutes), status=1, update_time=NOW(), deleted=0;

INSERT INTO intervention_plan (title, summary, content, target_problem, priority, read_minutes, status, create_time, update_time, deleted, plan_code) VALUES ('记录你做成过的事：一份能力清单', '把隐形的经验变成看得见的证据', '很多低自我效能感的人，其实一直在做事，只是从来不记账。

做法：花 30 分钟，从高中到现在，写下 15 件"我做过、而且做成过"的事 —— 不限于成绩，包括组织一次活动、帮朋友渡过难关、坚持下来的一件事。每条后面写：
- 我当时做了什么具体的事？
- 这件事说明我具备什么能力？

写完你会发现清单里的能力远比你以为的多。下次面试、下次自我怀疑的时候，翻出来看一遍。', '自我效能感', 54, 3, 1, NOW(), NOW(), 0, 'PLAN_EFFICACY_OPT12')
ON DUPLICATE KEY UPDATE title=VALUES(title), summary=VALUES(summary), content=VALUES(content), target_problem=VALUES(target_problem), priority=VALUES(priority), read_minutes=VALUES(read_minutes), status=1, update_time=NOW(), deleted=0;

INSERT INTO intervention_plan (title, summary, content, target_problem, priority, read_minutes, status, create_time, update_time, deleted, plan_code) VALUES ('孤独感不是"没人陪"，是"没被看见"', '区分社交数量与连接质量', '有些人每天和人说话，仍然觉得孤独；有些人独处很久，却不觉得空。差别不在人数，在于有没有被真实地看见。

第一步：分辨你的孤独是哪一种 —— 是想有个人一起吃饭（陪伴型），还是想有个人懂你在想什么（理解型）。两种需要的解法完全不同。

第二步：挑一个人做一次稍微深一点的对话。不用一次倒完，一句"最近有件事我一直没跟人说"就够。

第三步：接受连接是慢的。一次深谈比十次寒暄有用，但它需要时间积累。', '孤独感', 66, 3, 1, NOW(), NOW(), 0, 'PLAN_LONELY_OPT13')
ON DUPLICATE KEY UPDATE title=VALUES(title), summary=VALUES(summary), content=VALUES(content), target_problem=VALUES(target_problem), priority=VALUES(priority), read_minutes=VALUES(read_minutes), status=1, update_time=NOW(), deleted=0;

INSERT INTO intervention_plan (title, summary, content, target_problem, priority, read_minutes, status, create_time, update_time, deleted, plan_code) VALUES ('从一顿饭开始重建连接', '低门槛的社交重新接入', '长期独处之后，直接参加聚会往往压力很大，反而加深退避。

从低门槛开始：
1. 每天和一个熟人（同学、室友、快递站的人）说一句完整的话，不用有内容。
2. 一周内约一个人吃顿饭，可以说"我最近挺闷的，想找人吃个饭"。
3. 找一个有固定节奏的场（社团、志愿活动、自习搭子），固定节奏比"有空再约"可靠得多。

孤独感和饥饿感很像：它不是为了羞辱你才存在的，它是在提醒你需要什么。', '孤独感', 62, 3, 1, NOW(), NOW(), 0, 'PLAN_LONELY_OPT14')
ON DUPLICATE KEY UPDATE title=VALUES(title), summary=VALUES(summary), content=VALUES(content), target_problem=VALUES(target_problem), priority=VALUES(priority), read_minutes=VALUES(read_minutes), status=1, update_time=NOW(), deleted=0;

INSERT INTO intervention_plan (title, summary, content, target_problem, priority, read_minutes, status, create_time, update_time, deleted, plan_code) VALUES ('三分钟呼吸空间：最省力的正念练习', '碎片时间可做的觉察训练', '正念不需要盘腿坐 40 分钟，三分钟就够了。

第一步（1 分钟）：注意此刻在发生什么 —— 念头、情绪、身体的感觉，只是看见，不评价。

第二步（1 分钟）：把注意力收缩到呼吸上，感觉空气进出鼻孔、腹部起伏。

第三步（1 分钟）：把注意力扩展到整个身体，然后带着这个觉察回到手上的事。

每天做三次：起床后、午饭前、睡前。它的作用不是让人放松，而是把"被念头拖着走"切换成"知道自己在想"。', '正念/觉察', 44, 3, 1, NOW(), NOW(), 0, 'PLAN_MINDFUL_OPT15')
ON DUPLICATE KEY UPDATE title=VALUES(title), summary=VALUES(summary), content=VALUES(content), target_problem=VALUES(target_problem), priority=VALUES(priority), read_minutes=VALUES(read_minutes), status=1, update_time=NOW(), deleted=0;

INSERT INTO intervention_plan (title, summary, content, target_problem, priority, read_minutes, status, create_time, update_time, deleted, plan_code) VALUES ('把刷手机这件事变成觉察练习', '在看手机的时刻练习回来', '刷手机最难停的不是内容，是那个自动的切换：手先动了，脑子后来才发现。

练习：每次拿起手机前，先问自己一句"我现在拿它做什么"。不需要答对，也不需要因此放下 —— 只是问。一周之后，你会发现有大约三分之一的次数，自己也不知道要做什么。

另一件事：每天固定一段不用手机的时间，哪怕只有 10 分钟，散步或者吃饭。这段时间的意义不在于"戒断"，而在于让你重新体验到注意力是属于自己的。', '正念/觉察', 42, 3, 1, NOW(), NOW(), 0, 'PLAN_MINDFUL_OPT16')
ON DUPLICATE KEY UPDATE title=VALUES(title), summary=VALUES(summary), content=VALUES(content), target_problem=VALUES(target_problem), priority=VALUES(priority), read_minutes=VALUES(read_minutes), status=1, update_time=NOW(), deleted=0;

INSERT INTO intervention_plan (title, summary, content, target_problem, priority, read_minutes, status, create_time, update_time, deleted, plan_code) VALUES ('乐观不是盲目，而是给解释换个角度', '习得性乐观的解释风格', '乐观更多是一种解释习惯，而不是性格。悲观者在坏事发生时倾向于认为：它是永久的（"我永远学不好"）、全面的（"我什么都不行"）、内在的（"是我的问题"）。

练习反驳：拿一件最近让你沮丧的事，逐条问：
- 它真的会永远持续吗？有哪些证据说明它会过去？
- 它对生活的影响真的有这么大吗？还有哪些领域我不受影响？
- 除了我的原因，还有哪些外部因素？

这不是自我安慰，是检查你原来的结论是否站得住。', '乐观性', 46, 3, 1, NOW(), NOW(), 0, 'PLAN_OPTIMISM_OPT17')
ON DUPLICATE KEY UPDATE title=VALUES(title), summary=VALUES(summary), content=VALUES(content), target_problem=VALUES(target_problem), priority=VALUES(priority), read_minutes=VALUES(read_minutes), status=1, update_time=NOW(), deleted=0;

INSERT INTO intervention_plan (title, summary, content, target_problem, priority, read_minutes, status, create_time, update_time, deleted, plan_code) VALUES ('记录三件"还不错"的小事', '给注意力一个正向偏置', '大脑的负面偏好是进化留下的：记住危险比记住好事更有利于活下来。所以在没有刻意训练的情况下，我们的记忆天然是偏负面的。

每晚睡前写三件今天还不错的事，越小越好：今天没下雨、食堂那碗面好吃、有人在群里回了我。

关键在第三件：连续两周之后，你会开始在白天的当下就发现它们。注意力是可以被训练的，这也是乐观的基础。', '乐观性', 40, 3, 1, NOW(), NOW(), 0, 'PLAN_OPTIMISM_OPT18')
ON DUPLICATE KEY UPDATE title=VALUES(title), summary=VALUES(summary), content=VALUES(content), target_problem=VALUES(target_problem), priority=VALUES(priority), read_minutes=VALUES(read_minutes), status=1, update_time=NOW(), deleted=0;

INSERT INTO intervention_plan (title, summary, content, target_problem, priority, read_minutes, status, create_time, update_time, deleted, plan_code) VALUES ('想立刻做决定的时候，先等 24 小时', '给重大决定加一道闸', '冲动不是坏事，它在很多场合是效率。真正带来麻烦的是在情绪高峰时做出的、不可逆的决定。

规则：凡是不可逆的决定（消费大额、发一条可能伤人的消息、退课退群、提分手），先写下来，等 24 小时再执行。

为了不忘记，用一个具体的动作：把那件事写进笔记，设一个明天的提醒。这一步的作用不是拖延，是让决定在情绪回落后由不同的自己重新做一次。

如果这类冲动频繁发生，并且带来持续的后果，值得和心理老师聊一聊。', '冲动性', 52, 3, 1, NOW(), NOW(), 0, 'PLAN_IMPULSIVE_OPT19')
ON DUPLICATE KEY UPDATE title=VALUES(title), summary=VALUES(summary), content=VALUES(content), target_problem=VALUES(target_problem), priority=VALUES(priority), read_minutes=VALUES(read_minutes), status=1, update_time=NOW(), deleted=0;

INSERT INTO intervention_plan (title, summary, content, target_problem, priority, read_minutes, status, create_time, update_time, deleted, plan_code) VALUES ('冲动控制的三个具体动作', '把"停一下"变成可执行的技能', '1. 身体先行：想发火的时候先做一次深呼吸，把肩膀沉下去。身体放松会顺着反馈回路把情绪强度降下来。

2. 改变提问：把"我该怎么反击他"换成"我希望这件事最后以什么状态结束"。

3. 预演：提前想好在最容易失控的场合（吵架、被批评、游戏里被喷）你会做什么。预演过的反应，实际发生时更容易被调用。

这三条不需要意志力，只需要提前准备。', '冲动性', 49, 3, 1, NOW(), NOW(), 0, 'PLAN_IMPULSIVE_OPT20')
ON DUPLICATE KEY UPDATE title=VALUES(title), summary=VALUES(summary), content=VALUES(content), target_problem=VALUES(target_problem), priority=VALUES(priority), read_minutes=VALUES(read_minutes), status=1, update_time=NOW(), deleted=0;

INSERT INTO intervention_plan (title, summary, content, target_problem, priority, read_minutes, status, create_time, update_time, deleted, plan_code) VALUES ('当你有伤害自己的念头时，请先看这一页', '危机时刻的具体步骤', '如果你现在有伤害自己的念头，请先把这件事放一放，做下面几件事中的任意一件：

1. 联系一个具体的人。不是"有人吗"，而是一个名字：室友、朋友、家人、辅导员。说"我现在状态很差，能陪我说说话吗"。
2. 拨打心理援助热线：12356（全国心理援助热线），24 小时。
3. 到最近的医院急诊。
4. 把能伤害自己的东西暂时交给别人保管。

这种念头会过去，它不是你的全部，也不是你的未来。在它过去之前，你不需要一个人扛。

如果这是第一次出现，或者频率在增加，请尽快告诉心理老师 —— 我们会和你一起制定一个具体的保护方案。', '危机评定', 200, 3, 1, NOW(), NOW(), 0, 'PLAN_CRISIS_OPT21')
ON DUPLICATE KEY UPDATE title=VALUES(title), summary=VALUES(summary), content=VALUES(content), target_problem=VALUES(target_problem), priority=VALUES(priority), read_minutes=VALUES(read_minutes), status=1, update_time=NOW(), deleted=0;

INSERT INTO intervention_plan (title, summary, content, target_problem, priority, read_minutes, status, create_time, update_time, deleted, plan_code) VALUES ('和医生或心理老师谈"想死"这件事，怎么开口', '把难以启齿的部分说出来', '很多人不说，是因为怕被当成"求关注"，或者怕说了会被强制处理。

可以这样开头："我想说一件事，可能会让你担心 —— 我最近有时候会想，如果我不在了会怎样。"

你需要知道：
- 心理老师的第一步是评估风险、一起制定安全计划，重点关注的是''当下有多危险''。
- 谈话是保密的，除非有明确的自伤计划与手段。
- 被认真对待本身就有缓解作用 —— 大多数人在第一次说出口之后，会觉得轻一点。

如果你现在就有具体的计划或手段，请立刻联系热线 12356 或到医院急诊。', '危机评定', 190, 3, 1, NOW(), NOW(), 0, 'PLAN_CRISIS_OPT22')
ON DUPLICATE KEY UPDATE title=VALUES(title), summary=VALUES(summary), content=VALUES(content), target_problem=VALUES(target_problem), priority=VALUES(priority), read_minutes=VALUES(read_minutes), status=1, update_time=NOW(), deleted=0;

INSERT INTO intervention_plan (title, summary, content, target_problem, priority, read_minutes, status, create_time, update_time, deleted, plan_code) VALUES ('大一新生适应指南：前八周最该做的三件事', '从高中到大学的重新校准', '1. 重新定义"学习"。大学的成绩不再只由刷题决定，课堂、讨论、自主查阅都是学习的一部分。前八周把作息固定下来，比一次性突击更有效。

2. 主动建立三个弱连接。一个室友以外的同学、一个任课老师、一个社团或班级里能说上话的人。弱关系比亲密关系更容易建立，也更早提供支持。

3. 接受"暂时不适应"。想家和失落是正常的过渡反应，不是融入失败。给自己六到八周的调适窗口。', '适应', 95, 3, 1, NOW(), NOW(), 0, 'PLAN_ADAPT_OPT23')
ON DUPLICATE KEY UPDATE title=VALUES(title), summary=VALUES(summary), content=VALUES(content), target_problem=VALUES(target_problem), priority=VALUES(priority), read_minutes=VALUES(read_minutes), status=1, update_time=NOW(), deleted=0;

INSERT INTO intervention_plan (title, summary, content, target_problem, priority, read_minutes, status, create_time, update_time, deleted, plan_code) VALUES ('宿舍关系调适：把冲突变成可协商的规则', '从磨合到共处', '宿舍冲突大多不是"坏人"，而是作息、卫生、声音这三类期待不一致。

1. 把感受和规则分开："你晚上打游戏很吵"是感受，"11 点后戴耳机"是规则。提规则更容易被接受。

2. 用一次正式的十分钟小会把规则说清楚，写下来贴在门上。口头默契在压力大的时候最容易失效。

3. 如果冲突持续并且影响到睡眠，可以联系辅导员申请调宿 —— 这不是失败，是解决问题的一种方式。', '适应', 50, 3, 1, NOW(), NOW(), 0, 'PLAN_ADAPT_OPT24')
ON DUPLICATE KEY UPDATE title=VALUES(title), summary=VALUES(summary), content=VALUES(content), target_problem=VALUES(target_problem), priority=VALUES(priority), read_minutes=VALUES(read_minutes), status=1, update_time=NOW(), deleted=0;

INSERT INTO intervention_plan (title, summary, content, target_problem, priority, read_minutes, status, create_time, update_time, deleted, plan_code) VALUES ('就业焦虑缓解指南：从"投简历石沉大海"到稳住节奏', '把求职变成可执行的计划', '求职的挫败感很大程度上来自反馈缺失：投出去的简历没有回音，你不知道是自己不行还是岗位已满。

1. 区分可控与不可控：岗位是否开放、HR 是否回复是不可控的；简历质量、投递数量、准备充分度是可控的。把注意力放在后者。

2. 建立固定的投递节奏，比如每周一三五各投 3 家，而不是每天刷岗位每天焦虑。

3. 把被拒当成信息：每一次面试都记录被问到的题目，三次之后你会看到自己的短板在哪里。', '就业', 100, 3, 1, NOW(), NOW(), 0, 'PLAN_EMPLOY_OPT25')
ON DUPLICATE KEY UPDATE title=VALUES(title), summary=VALUES(summary), content=VALUES(content), target_problem=VALUES(target_problem), priority=VALUES(priority), read_minutes=VALUES(read_minutes), status=1, update_time=NOW(), deleted=0;

INSERT INTO intervention_plan (title, summary, content, target_problem, priority, read_minutes, status, create_time, update_time, deleted, plan_code) VALUES ('面试受挫后的情绪修复：把"我不行"还原成"这次没成"', '面试后的复盘方法', '面试被拒之后，最难处理的不是结果，是那个"我是不是真的不行"的问题。

复盘用三栏：
1. 做对了什么（自我介绍、某个问题的回答）
2. 没准备好什么（具体到题目）
3. 与岗位不匹配的地方（这不是能力问题）

第三栏最重要：很多被拒是匹配问题，而不是能力问题。把这三栏写满，这次的失败就被收拢成一件可以处理的事。

如果连续多次受挫影响到进食和睡眠，请和辅导员或心理老师聊聊，不要独自消化。', '就业', 70, 3, 1, NOW(), NOW(), 0, 'PLAN_EMPLOY_OPT26')
ON DUPLICATE KEY UPDATE title=VALUES(title), summary=VALUES(summary), content=VALUES(content), target_problem=VALUES(target_problem), priority=VALUES(priority), read_minutes=VALUES(read_minutes), status=1, update_time=NOW(), deleted=0;

COMMIT;

-- 自检：每个维度至少 2 篇
SELECT target_problem, COUNT(*) AS plans FROM intervention_plan WHERE status=1 AND deleted=0 GROUP BY target_problem ORDER BY plans DESC;
SELECT COUNT(*) AS total_plans FROM intervention_plan WHERE status=1 AND deleted=0;
