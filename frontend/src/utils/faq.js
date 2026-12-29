/**
 * 常见问题（FAQ）。
 *
 * 两个用途共用这一份定义：
 *   - 结果页尾部按本次记录**挑出相关的几条**，作为可点击的提示词；
 *   - 常见问题页把全部条目按组渲染，并支持 `?q=<id>` 直接展开某一条。
 *
 * 为什么不把提问写在结果页、答案写在 FAQ 页：两处各写一份，改一处就会漏一处，
 * 而"点进去看到的不是刚问的那句"是最容易被看出来的不一致。
 *
 * 答案必须与代码里的真实行为一致 —— 这里的每一条都能在仓库里找到出处
 * （分级披露的口径见注册页的隐私政策全文，复测间隔见 constants.RETEST_INTERVAL_DAYS，
 * 分档口径见 scoring.js 的 DIMENSION_DEFS，效度判定见后端 AntiCheatEngine）。
 * 写一条做不到的承诺，比少写一条更糟。
 *
 * ⚠️ 13 维体系换掉了这里的描述主体：老版讲 PHQ-9 / GAD-7 / SDS / SAS / C-SSRS
 * 五张量表的分界线，现在讲的是"13 个维度的困扰度"和"三级的效度题"。已经下线的
 * 量表编码不能再出现在文案里 —— 学生看不到的东西，解释它只会制造困惑。
 */

import { RETEST_INTERVAL_DAYS, RISK, RISK_RANK } from './constants'

export const FAQ_GROUPS = [
  {
    group: '分数与区间',
    items: [
      {
        id: 'score-bands',
        q: '报告里的分数是按什么分档的？',
        a: '测评看的是 13 个维度（抑郁、焦虑、压力、自卑、情绪稳定性、自我效能感、孤独感、正念/觉察、乐观性、冲动性、危机评定、适应、就业）。每个维度先算出原始得分，再换算成 0~100 的"困扰度"：越低越接近正常，越高越值得留意。困扰度按四档划线——正常、轻度困扰、明显困扰、需要关注，报告里每个维度下方都列了完整的区间表，点开就能看到你的分数落在哪一段。需要说明的是，本平台刻意把线划得偏早一点：筛查场景下漏报的代价远高于误报——被判需要关注的同学最多多一次面谈，被漏掉的同学不会有人去找他。',
      },
      {
        id: 'trouble-percent',
        q: '"困扰度"是怎么算出来的？',
        a: '每个维度下有若干道题，按 0~3 分计，其中部分题是反向表述的（例如"我觉得早晨心情最好"），答得越"好"反而得分越低，系统会自动换算。把一个维度所有题的最终得分加起来除以满分，就得到这个维度的原始百分比。像"自我效能感""正念/觉察""乐观性""适应"这类**正向维度**，得分越高越好，所以困扰度取的是它的反面（100 减去百分比）；其余维度分数越高困扰度越高。两种方向统一成"困扰度"以后，雷达图上"越大越需要注意"对所有维度都成立。',
      },
      {
        id: 'level-meaning',
        q: '一级、二级、三级分别什么时候做？',
        a: '一级 60 道题，覆盖全部 13 个维度，只做分流——判断有没有值得继续问下去的困扰，这一级不下"你属于哪一档"的结论。一级任意一个维度达到"明显困扰"，才会接着做二级 70 道题；二级任一维度达到"需要关注"，或出现危急条目阳性，才进入三级 80 道题。如果你各项都在正常范围，这次筛查到一级就结束了，这是省钱也省你时间的正常结果，不是没测完。',
      },
      {
        id: 'crisis-meaning',
        q: '"危急条目阳性"是什么意思？',
        a: '三级题包里有涉及自伤或自杀想法的题目，其中任何一条被作答为有这类念头，系统就判定为危机阳性。这不是给你贴标签，而是触发一次人工介入：系统会立即通知你所在学院的值班辅导员，由真人来确认你的情况。平台不会因此向任何人展示你的完整答卷。',
      },
      {
        id: 'validity-items',
        q: '为什么中间会冒出几道"太阳从西边升起"这样的题？',
        a: '每一级都有 6 道不计入评分的效度题：3 道生活常识判断题、3 道内容相近的心理题。它们的唯一作用是确认这一轮是认真作答的——如果常识题连续答错，或者三道同源题选了完全一样的答案，或者某一道选项占了全部题目的三分之二以上，这一轮就不会产生分数，系统会请你在状态平稳时重测这一级。重测只作废这一级，不会把已经做完的上一级推倒重来，也不会留下任何"作弊"之类的记录。',
      },
      {
        id: 'not-diagnosis',
        q: '分数高就说明我抑郁了吗？',
        a: '不是。测评是自评的量化，反映的是最近两周你的主观感受，会受当时的状态影响（比如刚经历考试、失恋、和家里吵架）。筛查结果是关怀的参考依据，不是医学诊断——任何诊断都需要由具备资质的专业人员通过面谈作出。',
      },
    ],
  },
  {
    group: '隐私与用途',
    items: [
      {
        id: 'who-can-see',
        q: '这份报告会被谁看到？',
        a: '只有你本人，以及你所在学院/年级的辅导员（平台按学院与年级限定其可见范围），而且可见内容按风险等级分级：低风险只看到总体风险等级；中风险增加各维度的困扰度与历史趋势；高风险与危机状态才会看到关键条目的提示，且每次查看高危详情都会写入审计日志。辅导员看不到你的逐题作答。',
      },
      {
        id: 'record-in-file',
        q: '测评结果会进档案、影响评奖吗？',
        a: '不会。测评数据只用于心理健康风险筛查、为你匹配心理调适资源，以及在你授权范围内为辅导员提供必要的关怀依据，不用于任何学业评价、奖惩或档案记录。你随时可以查看自己的测评记录，也可以向学校心理健康教育中心提出数据删除申请。',
      },
    ],
  },
  {
    group: '下一步',
    items: [
      {
        id: 'need-talk',
        q: '我需要在什么时候找人当面聊聊？',
        a: '如果报告里有任何一个维度落在"明显困扰"或以上，建议主动预约一次面谈——在这个阶段介入，通常几次就能明显缓解，拖到影响作息与学业再处理要费更多力气。落在轻度区间、或者只是有些困扰但还撑得住，也可以约谈，面谈不是"有病才去"的地方。',
        action: { text: '去看为你推荐的调适方案', to: 'student-home' },
      },
      {
        id: 'how-to-find-help',
        q: '我想找人谈谈，可以找谁？',
        a: '首选是学校心理健康教育中心：可以预约一次免费面谈，咨询师会保密。想先说点什么但还没准备好找人，可以用这里的 AI 树洞——它只做共情陪伴，不判断风险、也不替代咨询；一旦它识别到需要真人介入的信号，仍然会走上面的通知流程。也别忘了身边信任的人：同学、家人、辅导员都可以是第一步。',
        action: { text: '去 AI 树洞说说话', to: 'student-ai' },
      },
      {
        id: 'retest-when',
        q: '多久可以再测一次？',
        a: `完成一次测评后 ${RETEST_INTERVAL_DAYS} 天内不能开始新的一级筛查，这条限制在服务端强制（不是只在界面上把按钮变灰）。间隔太短会留下记忆效应与练习效应，测出来的不是真实变化；${RETEST_INTERVAL_DAYS} 天大约是四个月，也正好贴合一个学期的节奏。如果你只是想看看这周的状态，可以先在首页看各维度的变化趋势。`,
        action: { text: '查看历史测评记录', to: 'student-history' },
      },
    ],
  },
]

/** 展平后的 id → 条目 */
export const FAQ_BY_ID = Object.fromEntries(
  FAQ_GROUPS.flatMap((g) => g.items.map((item) => [item.id, { ...item, group: g.group }])),
)

/**
 * 按本次记录挑出相关的提示词。
 *
 * 相关性完全由记录决定：出现了危急条目就先问危急条目，走过二级才问三级怎么触发，
 * 风险达到中度才出现"什么时候该去面谈"——一份"每份报告都问同样 8 个问题"的列表，
 * 点开之后学生只会觉得答非所问。
 *
 * 分**主要 / 次要**两组，是为了让"条数上限"截在该截的地方：
 * 主要那几条是"下一步做什么"（危急条目什么意思、该不该去谈、去哪儿谈、会不会进档案），
 * 次要那几条是解释具体规则怎么定的 —— 报告正文已经写了七八成，被截掉不影响行动。
 *
 * @param {Array} paperResults 报告里的题包结果行（scaleCode 形如 "L2-A 焦虑与压力"）
 * @param {{riskLevel?:string, crisis?:boolean}} session 会话级结论
 * @param {{limit?:number}} options
 * @returns {Array<{id:string, q:string, group:string}>}
 */
export function topicsFor(paperResults, session = {}, { limit = 6 } = {}) {
  // 13 维体系下不再按"这张量表有效"过滤：题包编码换了，但行本身一定有意义。
  // 只把明显不是题包的脏行挡掉（scaleCode 不是 "L{1,2,3}-" 开头）。
  const rows = (paperResults || []).filter((r) => /^L[123]-/.test(String(r?.scaleCode || '')))
  const crisis = Boolean(session.crisis) || rows.some((r) => r.crisisHit)
  const rank = crisis ? RISK_RANK[RISK.CRISIS] : (RISK_RANK[session.riskLevel] ?? RISK_RANK.NONE)

  const elevated = crisis || rank >= RISK_RANK.MEDIUM
  // 有没有走到二级：题包编码第二位就是级别（L2-/L3-）
  const reachedLevel2 = rows.some((r) => /^L[23]-/.test(String(r.scaleCode)))

  const primary = []
  if (crisis) primary.push('crisis-meaning')
  if (elevated) primary.push('need-talk')
  if (crisis || rank >= RISK_RANK.LOW) primary.push('how-to-find-help')
  primary.push(elevated ? 'not-diagnosis' : 'score-bands')
  primary.push('who-can-see')
  primary.push('record-in-file')

  const secondary = []
  if (reachedLevel2) secondary.push('level-meaning')
  secondary.push('validity-items', 'score-bands', 'trouble-percent', 'retest-when')

  return [...new Set([...primary, ...secondary])]
    .map((id) => FAQ_BY_ID[id])
    .filter(Boolean)
    .slice(0, limit)
}