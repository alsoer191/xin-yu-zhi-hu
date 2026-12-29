/**
 * 图文干预方案库。
 *
 * 字段名与现有数据库表 `intervention_plan` 对齐，避免前后端契约漂移：
 *   planCode      → 业务编码
 *   title         → title
 *   coverImage    → cover_image（只存路径，动静分离：数据库不存图片本体）
 *   summary       → summary
 *   content       → content
 *   targetGrade   → target_grade（NULL 表示通用）
 *   targetCollege → target_college（NULL 表示通用；需 ALTER 补此列）
 *   targetProblem → target_problem（主要问题标签，匹配键）
 *   targetRisk    → target_risk（ALL 表示通用）
 *   priority      → priority（匹配排序权重）
 *
 * 智能推送的匹配逻辑（与后端 InterventionPlanService 一致）：
 *   1. 按 target_problem 匹配（由 deriveMainTag 从量表得分推导）
 *   2. 按 target_college / target_grade 加权排序，专属方案排在通用方案前面
 *   3. target_risk 需匹配或为 ALL
 *
 * ⚠️ coverGradient → cover_gradient，readMinutes → read_minutes，**两列都在库里**
 * （10_schema.sql 给 intervention_plan 补的）。
 *
 * 这里曾写着"纯前端展示字段，数据库无对应列"，与 PlanCard.vue 的注释（说渐变来自
 * 后端字段）互相矛盾。以消费方为准：PlanCard 用 `background: plan.coverGradient` 渲染
 * 无封面图时的回退，后端不返回就会退化成一块纯色 —— 所以入库。
 * 渐变是逐条手配的配色，用 planCode 哈希去推导会给"危机"方案配出与语义无关的颜色。
 */

export const INTERVENTION_PLANS = [
  // ─────────────── 就业（重点：计算机学院 2023 级大四）───────────────
  {
    planCode: 'PLAN_EMPLOY_01',
    title: '就业焦虑缓解指南：从"投简历石沉大海"到稳住节奏',
    targetProblem: '就业',
    targetCollege: '计算机学院',
    targetGrade: '2023',
    targetRisk: 'ALL',
    summary:
      '大四阶段就业压力与抑郁、焦虑高度耦合。本文给出可当周执行的四步法：拆解焦虑源、建立投递节奏、设置信息隔离时段、识别需要转介的信号。',
    readMinutes: 6,
    priority: 100,
    coverImage: '/img/plan/employ_clinical.jpg',
    coverGradient: 'linear-gradient(135deg, #2f6f9f 0%, #4fa3c7 55%, #7fd1d9 100%)',
    content: [
      '大四这一年，就业压力往往不是单独出现的——它常常和抑郁情绪、睡眠问题纠缠在一起，形成"越焦虑越投不出简历、越投不出越焦虑"的循环。先接受这一点，比急着消除焦虑更重要。',
      '一、把焦虑拆成可执行的动作',
      '焦虑最消耗人的地方在于它是一团模糊的感觉。试着把它写下来，拆成具体条目："不知道规培报名时间""简历里的实习经历写不出亮点""同学已经有 offer 了"。写下来之后你会发现，其中大部分是可查、可练、可问的。',
      '二、建立投递节奏，而不是靠情绪驱动',
      '建议设定固定的"投递时段"，例如每天上午 9:00–10:30，只做投递和信息收集，其余时间不打开招聘软件。投递数量比投递心情更重要——先保证每周稳定投出 5～8 份，再谈优化。',
      '三、设置信息隔离时段',
      '同学群、朋友圈里的 offer 消息会持续刺激比较心理。每天给自己留一段完全不看这些信息的时段，尤其是睡前 1 小时。这不是逃避，是保护恢复能力。',
      '四、这些信号出现时，请主动求助',
      '如果出现持续两周以上的情绪低落、对原本喜欢的事完全提不起兴趣、睡眠长期紊乱，或反复出现"活着没意思"的念头，这已经超出"正常的就业焦虑"范围，请尽快联系学校心理咨询中心或辅导员。',
    ].join('\n\n'),
  },
  {
    planCode: 'PLAN_EMPLOY_02',
    title: '面试受挫后的情绪修复：把"我不行"还原成"这次没成"',
    targetProblem: '就业',
    targetCollege: null,
    targetGrade: '2023',
    targetRisk: 'ALL',
    summary:
      '面试失败后最容易发生的认知滑坡是把单次结果等同于整体自我价值。本文提供一个 20 分钟的复盘框架，帮你把结论重新锚定在具体行为上。',
    readMinutes: 5,
    priority: 70,
    coverImage: '/img/plan/employ_interview.jpg',
    coverGradient: 'linear-gradient(135deg, #3a5f8a 0%, #6f9ac4 60%, #a8cbe0 100%)',
    content: [
      '面试没通过之后，脑子里常会自动跳出一句话："我就是不行。"这是一次典型的认知滑坡——把一次具体事件的失败，直接升级成了对整体自我的判决。',
      '复盘框架（建议 20 分钟内完成，不要反复咀嚼）',
      '第一栏｜事实：面试中被问到的题目、你实际回答了什么、对方追问了哪些点。只写客观发生了什么。',
      '第二栏｜归因：把没答好的原因归类到"知识缺口""表达结构""临场紧张"三类中的具体一项。不要写"我太差"。',
      '第三栏｜动作：针对每一类原因，给出一个可执行动作，例如"把三类常见病例分析题的答题框架写成模板，各练 3 遍"。',
      '第四栏｜止损：合上本子，去做一件和求职无关的事。复盘的价值在四栏写完时就已经兑现了，继续想不会再多出任何信息。',
      '如果每次复盘后情绪都会明显恶化，甚至影响进食和睡眠，说明当下的情绪负荷已经超出自我调节的范围，请找专业人士聊一聊。',
    ].join('\n\n'),
  },
  {
    planCode: 'PLAN_EMPLOY_03',
    title: '规培与考研的岔路口：如何做不后悔的选择',
    targetProblem: '就业',
    targetCollege: '计算机学院',
    targetGrade: null,
    targetRisk: 'ALL',
    summary:
      '医学本科生的路径选择往往被"必须马上决定"的紧迫感放大。本文提供一个决策矩阵，把不可逆焦虑转化成可比较的维度。',
    readMinutes: 7,
    priority: 60,
    coverImage: '/img/plan/employ_path.jpg',
    coverGradient: 'linear-gradient(135deg, #245a7a 0%, #4c8ca8 60%, #86c5c0 100%)',
    content: [
      '规培、考研、直接就业，这三条路没有绝对优劣，只有在具体约束下的适配度差异。真正让人痛苦的不是选择本身，而是"选错就完了"的想象。',
      '决策矩阵：把选项放进同一组维度里比较',
      '维度一｜时间成本：各路径到你成为独立执业医师需要多少年。',
      '维度二｜经济压力：这几年是否需要家庭持续支持，家庭能否承受。',
      '维度三｜兴趣匹配：你更享受临床一线的手感，还是更愿意做研究、看文献。',
      '维度四｜可逆性：这条路径中途转换的代价有多大。这一栏往往最关键，因为它决定了你现在需要多谨慎。',
      '一个降低决策痛苦的原则',
      '优先选择可逆性高的路径。如果两条路都能接受，选那条"中途想换还来得及"的。这能把一次性命的赌注，变成一次可以调整的试探。',
    ].join('\n\n'),
  },

  // ─────────────── 抑郁 ───────────────
  {
    planCode: 'PLAN_DEPRESS_01',
    title: '识别抑郁情绪：它和"心情不好"到底差在哪',
    targetProblem: '抑郁',
    targetCollege: null,
    targetGrade: null,
    targetRisk: 'ALL',
    summary:
      '抑郁情绪与普通的情绪低落，差别主要在持续时间、波及范围与功能损害三个维度。了解这条界线，能帮你判断何时该求助。',
    readMinutes: 6,
    priority: 80,
    coverImage: '/img/plan/depress_identify.jpg',
    coverGradient: 'linear-gradient(135deg, #4a6fa5 0%, #7b9fc7 55%, #b8d4e8 100%)',
    content: [
      '每个人都会有心情不好的时候。抑郁情绪之所以需要单独被识别，是因为它在三个维度上和普通的情绪低落有明确差别。',
      '一、持续时间',
      '普通情绪低落的诱因解除后通常几天内缓解。若几乎每天、持续两周以上仍无好转，就跨过了需要关注的门槛。',
      '二、波及范围',
      '普通低落往往还能对某些事情保有兴致。抑郁情绪的特征是"快感缺失"——原本喜欢的事也提不起兴趣，这不是懒，是症状。',
      '三、功能损害',
      '是否已经影响到上课、睡眠、进食、人际交往。功能损害越广，越需要专业介入。',
      '可以做的事',
      '规律作息优先于提升心情。把"每天同一时间起床、吃饭、出门走 20 分钟"作为第一目标，而不是"让自己开心起来"。情绪改善通常是规律生活的结果，而不是前提。',
      '需要警惕的信号',
      '若出现反复的自伤或自杀念头，请立即联系学校心理中心、辅导员，或拨打全国心理援助热线 12356。这类念头是可以被帮助的，不必独自扛。',
    ].join('\n\n'),
  },
  {
    planCode: 'PLAN_DEPRESS_02',
    title: '行为激活：当"什么都不想做"的时候该做什么',
    targetProblem: '抑郁',
    targetCollege: null,
    targetGrade: null,
    targetRisk: 'ALL',
    summary:
      '行为激活是抑郁干预中证据最充分的方法之一。核心思路是先从行为入手，而不是等情绪好转再行动。',
    readMinutes: 5,
    priority: 75,
    coverImage: '/img/plan/depress_activate.jpg',
    coverGradient: 'linear-gradient(135deg, #547aa5 0%, #89b0cf 60%, #c6ddec 100%)',
    content: [
      '抑郁状态下最反直觉的一点是：你必须先行动，情绪才会跟上。"等我有状态了再做"往往等于永远不做。',
      '第一步｜列小到不可能失败的事',
      '不要写"去运动"，要写"穿上运动鞋站到楼下"。标准是：这件事小到你没有任何理由拒绝，完成后仍算数。',
      '第二步｜记录而不是评价',
      '做完只记一句客观描述："18:40 下楼走了 12 分钟。"不要评判做得好不好——评判会让行为激活变成又一次自我考核。',
      '第三步｜逐步加码，但只在连续成功后再加',
      '连续三天完成后再把难度提高一点。中途断掉不需要"重新开始"，接着做即可，断点不是失败。',
      '为什么这样做有效',
      '抑郁会持续削弱你对"做了会有用"的预期。行为激活通过累积真实完成记录，一点点重建这个预期。它不是靠意志力，而是靠可累积的证据。',
    ].join('\n\n'),
  },

  // ─────────────── 焦虑 ───────────────
  {
    planCode: 'PLAN_ANXIETY_01',
    title: '焦虑发作时的 5 分钟稳定技术',
    targetProblem: '焦虑',
    targetCollege: null,
    targetGrade: null,
    targetRisk: 'ALL',
    summary:
      '心悸、手抖、呼吸急促是焦虑的躯体表现，不是身体出了器质性问题。本文给出可在任何场合使用的三步稳定法。',
    readMinutes: 4,
    priority: 85,
    coverImage: '/img/plan/anxiety_calm.jpg',
    coverGradient: 'linear-gradient(135deg, #3d8b7d 0%, #6fc0a8 55%, #b5e3d0 100%)',
    content: [
      '焦虑发作时最难受的是躯体症状：心跳加快、手心出汗、呼吸变浅。这些是交感神经被激活的正常生理反应，通常不会造成实质伤害，一般 10 分钟内会自行回落。',
      '第一步｜延长呼气（约 2 分钟）',
      '不用刻意深吸气。把注意力放在呼气上：吸气 4 拍，呼气 6～8 拍。呼气延长会激活副交感神经，是让心率降下来最快的方式。',
      '第二步｜着陆技术（约 2 分钟）',
      '依次找出：你能看到的 5 样东西、能摸到的 4 样、能听到的 3 种声音、能闻到的 2 种气味、能尝到的 1 种味道。把注意力从内部感受搬到外部环境。',
      '第三步｜命名（约 1 分钟）',
      '在心里说："这是焦虑反应，不是危险。"给状态命名能降低杏仁核的过度反应，把"我被淹没了"变成"我正在经历焦虑"。',
      '什么时候需要就医',
      '若发作频繁影响日常，或伴随持续两周以上的担忧无法自控，建议到精神科门诊评估。药物治疗对焦虑障碍有明确疗效，求助不等于软弱。',
    ].join('\n\n'),
  },

  // ─────────────── 睡眠 ───────────────
  {
    planCode: 'PLAN_SLEEP_01',
    title: '睡眠卫生：比"早点睡"更有效的四件事',
    targetProblem: '睡眠',
    targetCollege: null,
    targetGrade: null,
    targetRisk: 'ALL',
    summary:
      '失眠往往不是"不困"，而是作息信号与床的关联被打乱了。本文给出刺激控制与睡眠限制的具体做法。',
    readMinutes: 5,
    priority: 65,
    coverImage: '/img/plan/sleep_hygiene.jpg',
    coverGradient: 'linear-gradient(135deg, #2c3e6b 0%, #55689a 55%, #9aa9ce 100%)',
    content: [
      '"今晚早点睡"几乎对失眠无效，因为它没有改变任何维持失眠的机制。真正有效的是下面四件事。',
      '一、重建"床 = 睡觉"的关联（刺激控制）',
      '只在困了才上床。躺下 20 分钟仍睡不着就起来，到别处做安静的事，等再次困了再回床。不要在床上刷手机、吃饭、想事情。这一条执行到位，效果通常比任何助眠产品都明显。',
      '二、固定起床时间，而不是固定入睡时间',
      '入睡时间无法主观控制，起床时间可以。无论前一晚几点睡，都在同一时间起床，把生物钟锚定住。',
      '三、限制在床时间（睡眠限制）',
      '若你每晚躺 9 小时只睡 6 小时，先把卧床时间压缩到接近实际睡眠时长，让睡眠效率回到 85% 以上，再逐步延长。压缩期会有些困，但这是重建睡眠驱动力的必要代价。',
      '四、把"睡不着"的焦虑挪出卧室',
      '越担心失眠越难入睡。给自己设一个"担忧时段"（如下午 5 点 15 分钟），把所有关于睡眠和明天的担心集中写下来，到点就合上本子。',
    ].join('\n\n'),
  },

  // ─────────────── 人际 ───────────────
  {
    planCode: 'PLAN_SOCIAL_01',
    title: '人际关系中的边界感：学会说"不"而不内疚',
    targetProblem: '人际',
    targetCollege: null,
    targetGrade: null,
    targetRisk: 'ALL',
    summary:
      '很多内向型疲惫并非来自社交本身，而是来自长期无法拒绝。本文给出拒绝的三段式表达与常见顾虑的回应。',
    readMinutes: 5,
    priority: 55,
    coverImage: '/img/plan/social_boundary.jpg',
    coverGradient: 'linear-gradient(135deg, #8a5f9d 0%, #b98fc7 55%, #dbc6e3 100%)',
    content: [
      '长期无法拒绝的人，疲惫往往不是来自事情本身，而是来自"我本可以不做却做了"的持续内耗。',
      '拒绝的三段式',
      '第一段｜肯定对方：承认这件事对对方而言是重要的。"我知道这个任务挺急的。"',
      '第二段｜说明限制：给出你的客观约束，而不是评价。"我这周有两个实验报告要交。"',
      '第三段｜给出替代：如果愿意，提供一个别的帮助方式。"我下周三之后可以帮你看一遍。"',
      '三段式的作用是把拒绝从"我不在乎你"重新定位成"我现在资源不够"。',
      '常见顾虑与回应',
      '"拒绝了会不会被讨厌？"——长期不拒绝带来的隐性怨气，对关系的伤害通常更大。',
      '"我是不是太自私？"——把自己的时间纳入考量，是可持续付出的前提，不是自私。',
      '如果每次拒绝都会引发强烈的焦虑或愧疚，且明显影响生活，可以到心理中心谈谈，这类模式通常和早期经历有关，是可以调整的。',
    ].join('\n\n'),
  },

  // ─────────────── 适应 ───────────────
  {
    planCode: 'PLAN_ADAPT_01',
    title: '大一新生适应指南：前八周最该做的三件事',
    targetProblem: '适应',
    targetCollege: null,
    targetGrade: '2026',
    targetRisk: 'ALL',
    summary:
      '大学新生的心理适应问题集中出现在入学后第 4～8 周。本文给出建立节律、建立弱连接、允许不适的三条具体建议。',
    readMinutes: 6,
    priority: 95,
    coverImage: '/img/plan/adapt_freshman.jpg',
    coverGradient: 'linear-gradient(135deg, #3f8f9e 0%, #6fc0c4 55%, #b8e6e0 100%)',
    content: [
      '刚入学的兴奋感通常维持 3～4 周，之后会有一段落差期——新鲜感退去，真正的适应才开始。这段落差是普遍现象，不是你出了问题。',
      '一、先建立节律，再谈融入',
      '固定的起床、吃饭、运动时间，是抵抗适应期混乱最有效的锚点。比起强迫自己参加各种活动，先把作息稳住。',
      '二、建立"弱连接"比寻找挚友更重要',
      '不要期待入学一个月就交到知心朋友。先建立大量低压力连接：记住同班同学的名字、和室友约定一起吃饭、加入一个社团群。这些弱连接会逐步长出深关系。',
      '三、允许自己不喜欢这里',
      '"我应该喜欢大学生活"这个念头本身会制造压力。允许自己在头两个月感到不适、想家、怀疑选择，这些感受不影响你最终适应。',
      '什么时候该找人说一说',
      '如果到第 8 周仍然完全无法入睡、无法上课、与任何人建立不了交流，或者出现持续的情绪低落，请到心理中心预约面谈。新生适应咨询是心理中心最常见的服务内容，去那里很正常。',
    ].join('\n\n'),
  },
  {
    planCode: 'PLAN_ADAPT_02',
    title: '宿舍关系调适：把冲突变成可协商的规则',
    targetProblem: '适应',
    targetCollege: null,
    targetGrade: '2026',
    targetRisk: 'ALL',
    summary:
      '宿舍矛盾多数源于作息、卫生、噪音三类可规则化的差异。本文提供一次 30 分钟宿舍会议的议程模板。',
    readMinutes: 5,
    priority: 50,
    coverImage: '/img/plan/adapt_dorm.jpg',
    coverGradient: 'linear-gradient(135deg, #4f9ba8 0%, #85c9cd 55%, #c9e9e6 100%)',
    content: [
      '宿舍冲突很少是"人品问题"，多数是可规则化的差异：几点关灯、谁来打扫、打电话多大声。把它们从"谁对谁错"移到"怎么约定"，摩擦会下降很多。',
      '一次宿舍会议的议程模板（约 30 分钟）',
      '第一步｜只列现象，不评价（5 分钟）："上周有三晚 12 点后还在通话"，不说"你不考虑别人"。',
      '第二步｜各自说需求（10 分钟）：每个人都有机会说自己的作息和难处，不打断。',
      '第三步｜形成具体约定（10 分钟）：约定必须是可执行的，例如"23:30 后通话到走廊""每周日轮流打扫"。避免"大家自觉一点"这类无法验证的表述。',
      '第四步｜约定复盘时间（5 分钟）：两周后花 10 分钟看约定执行得如何，需要就调整。约定是可以改的，这本身能降低对抗感。',
      '如果宿舍内已出现持续的排挤、辱骂或财物损坏，这超出了协商范围，请直接联系辅导员介入。',
    ].join('\n\n'),
  },

  // ─────────────── 危机（仅高危/危机等级触发）───────────────
  {
    planCode: 'PLAN_CRISIS_01',
    title: '当你有伤害自己的念头时，请先看这一页',
    targetProblem: '危机',
    targetCollege: null,
    targetGrade: null,
    targetRisk: 'ALL',
    summary:
      '如果你此刻正有伤害自己的念头，请先停下来。这一页不讲道理，只给你可以立刻做的事和可以立刻打的电话。',
    readMinutes: 3,
    priority: 200,
    coverImage: '/img/plan/crisis_help.jpg',
    coverGradient: 'linear-gradient(135deg, #8f3f4f 0%, #c26f7a 55%, #e5b8bd 100%)',
    content: [
      '如果你此刻正有伤害自己的念头，请先停下来，把这一页看完。',
      '现在就可以打的电话',
      '全国心理援助热线：12356（24 小时）',
      '希望 24 热线：400-161-9995',
      '学校心理咨询中心：工作日 8:30–17:30，可预约面谈',
      '如果情况紧急、你担心自己无法控制，请立即拨打 120 或直接前往就近医院急诊。',
      '现在可以做的事',
      '一、把"以后"缩短成"接下来 10 分钟"。不要想怎么熬过这一周，只想怎么度过接下来的 10 分钟。',
      '二、远离危险物品。把可能伤害自己的东西交给别人保管，或离开当前的环境，去有人的地方。',
      '三、找一个人待在一起。不需要解释，不需要说清楚，只要有人在旁边。室友、同学、家人、辅导员，任何一个都可以。',
      '最重要的一句',
      '有这种念头，说明你承受的痛苦已经超出了一个人能独自消化的量，而不是说明你这个人有问题。它是可以被帮助的，而你现在还在这里，就说明你已经撑过了之前每一次。',
      '系统已将本次评估结果同步给你所在学院的辅导员，会有老师主动联系你。如果你不希望等待，也可以直接拨打上面的电话。',
    ].join('\n\n'),
  },
]

/**
 * 匹配图文方案。
 * 排序：标签精确匹配的方案 → 学院/年级专属 → 通用；同级按 priority 降序。
 *
 * @param {string} targetProblem 由 deriveMainTag 推导出的主要问题标签
 */
export function matchPlans(targetProblem, { college, grade, limit = 3 } = {}) {
  const candidates = INTERVENTION_PLANS.filter((p) => p.targetProblem === targetProblem)

  const scored = candidates.map((p) => {
    let score = p.priority
    if (p.targetCollege && p.targetCollege === college) score += 1000
    if (p.targetGrade && p.targetGrade === grade) score += 500
    // 有明确指向但不匹配的方案降权，避免"临床专属"推给护理学生
    if (p.targetCollege && p.targetCollege !== college) score -= 800
    if (p.targetGrade && p.targetGrade !== grade) score -= 400
    return { plan: p, score }
  })

  return scored
    .sort((a, b) => b.score - a.score)
    .slice(0, limit)
    .map((item) => item.plan)
}

/** 按编码取方案 */
export function findPlan(planCode) {
  return INTERVENTION_PLANS.find((p) => p.planCode === planCode) || null
}
