/**
 * 测评报告的文字生成（前端唯一真源）。
 *
 * 报告里除了数字，还要回答「这个分数意味着什么」。本文件把这些文字全部**按规则生成**：
 * 不是模型写的，也不是后端下发的，同一条记录跑两次必须得到同一段文字。
 *
 * ── 与老版本（7 张量表时代）的根本区别 ──
 * 判定主体从"量表"换成了"**13 个维度**"。老版本讲的是"PHQ-9 落在哪一档、
 * SDS 标准分多少、两张量表谁更重"；新版本讲的是"每个维度的困扰度落在哪一档、
 * 哪几个维度在互相加码"。所以这个文件里**不再出现任何量表编码**
 * （PHQ-9 / SDS / C-SSRS 等都已下线，库里也不再有这些题）。
 *
 * 三条设计约束（沿用）：
 *
 * 1. **分档口径只有一个来源。** 边界来自 `scoring.js` 的 `DIMENSION_DEFS[dim].bands`
 *    （它又是后端 `DimensionDef` 的镜像）。本文件只提供每档的**评语**，并用
 *    `assertBandsAligned()` 在开发期逐条校验档数与等级。这样把某个维度的
 *    "明显困扰"线从 55 挪到 58，评语会跟着走，不会出现页面和判定各说各话。
 *
 * 2. **不做医学表述。**「提示」「筛查」「区间」而不是「患有」「确诊」。
 *
 * 3. **正向维度的困扰度必须翻过来。** 自我效能感 92 分是资源，不是问题；
 *    报告里所有涉及"轻重"的措辞都必须用困扰度而不是原始百分比，
 *    否则会出现"自我效能感很高，所以需要重点关注"这种反向结论。
 */

import { RISK, RISK_RANK, RISK_TEXT, SCREEN_LEVEL } from './constants'
import {
  DIMENSION_DEFS,
  DIMENSION_ORDER,
  isAntiCheatBank,
  levelOfBank,
  troublePercent,
} from './scoring'

/** 13 维 → 画像分组。雷达图之外的"怎么读"按这个分组讲，避免十三条各说一遍 */
const DIMENSION_GROUPS = [
  { key: 'mood', title: '情绪与压力', dimensions: ['抑郁', '焦虑', '压力', '情绪稳定性'] },
  { key: 'self', title: '自我与联结', dimensions: ['自卑', '孤独感', '自我效能感'] },
  { key: 'resource', title: '心理资源', dimensions: ['正念/觉察', '乐观性', '适应'] },
  { key: 'risk', title: '风险与行动', dimensions: ['冲动性', '危机评定', '就业'] },
]

/**
 * 每一档的评语。
 *
 * 结构：`BAND_TEXTS[维度][等级] = '这一段话'`。
 * 等级取 `RISK.NONE / LOW / MEDIUM / HIGH` 四档 —— 与 `DIMENSION_DEFS[dim].bands`
 * 的 level 字段一一对应。没有为某个维度单独写的档会退回 `GENERIC_BANDS`。
 *
 * 写法上刻意避开"你有什么问题"，改成"这一档通常意味着什么、可以先做什么"：
 * 这份报告是要给学生本人看的，不是给医生看的。
 */
const BAND_TEXTS = {
  抑郁: {
    [RISK.NONE]:
      '最近两周的情绪低落体验很轻，没有影响到日常的作息与做事。这一档只覆盖"最近两周"——考试周、失恋、和家里吵架都会把分数短暂推高，之后自然回落，不必因为一次结果就给自己贴标签。',
    [RISK.LOW]:
      '有一些情绪低落的体验，比如提不起兴趣、容易累。这一档常和近期压力事件有关，规律作息、适度运动、和信任的人聊聊往往就有帮助。',
    [RISK.MEDIUM]:
      '情绪低落的体验已经比较明显，可能影响到睡眠、食欲或专注。建议主动预约一次心理咨询面谈——在这个阶段介入通常几次就能缓解，拖到影响作息和学业再处理要费更多力气。',
    [RISK.HIGH]:
      '情绪低落已经持续到值得尽快当面评估的程度。请注意：分数高不等于患病，它只说"现在值得让专业的人看一看"。建议尽快联系学校心理健康教育中心安排面谈。',
  },
  焦虑: {
    [RISK.NONE]:
      '紧张、担忧、难以放松的体验很少，未达需要关注的区间。这一档反映的是最近两周的状态，不代表长期倾向。',
    [RISK.LOW]:
      '容易紧张、担心多半小事、放松不下来，属于轻度。规律作息与呼吸放松练习通常就能缓解，也值得留意它在什么场景下出现。',
    [RISK.MEDIUM]:
      '焦虑体验已经比较明显，可能已经影响到睡眠或注意力。建议主动预约一次心理咨询面谈。',
    [RISK.HIGH]:
      '焦虑体验较重，建议尽快联系学校心理健康教育中心，并把这份报告带给咨询师——它能省掉很多来回说明。',
  },
  压力: {
    [RISK.NONE]:
      '学业与生活带来的压力处在可控范围，你能按自己的节奏推进事情。',
    [RISK.LOW]:
      '能感到一些压力，但还没有压过你的调节能力。把任务拆小、给截止时间留缓冲，通常是这时最有效的两件事。',
    [RISK.MEDIUM]:
      '压力已经比较明显，可能挤占了休息与社交的时间。值得和辅导员或咨询师聊一次"怎么分配这段时间"，而不是硬撑。',
    [RISK.HIGH]:
      '压力已经明显超出容易消化的范围。建议尽快找人一起把眼下的任务重新排一遍，并让专业的人看看你的状态。',
  },
  自卑: {
    [RISK.NONE]:
      '对自己的评价整体平稳，能接受自己的长处与不足。',
    [RISK.LOW]:
      '偶尔会觉得自己不如别人，但很快能回到正常状态。这一档很常见，尤其是在换环境、开始新阶段的时候。',
    [RISK.MEDIUM]:
      '经常拿自己和别人比、觉得自己不够好，已经影响到做事的信心。建议从"完成一件具体的小事"入手找回掌控感，并可以约一次面谈聊聊这个模式。',
    [RISK.HIGH]:
      '对自己的否定比较强烈、持续时间也长。这不代表你真的不够好，而是评价自己的方式值得有人陪你看一看——建议尽快预约面谈。',
  },
  情绪稳定性: {
    [RISK.NONE]:
      '情绪起伏不大，遇到波动也能自己回到平稳。',
    [RISK.LOW]:
      '情绪会有起伏，但大多能在一两天内回到正常。留意哪些事情容易把你推上去，比"忍住"更有用。',
    [RISK.MEDIUM]:
      '情绪起伏较频繁，可能已经影响到睡眠、人际或专注。规律作息与固定的情绪记录，通常能在两周内看到变化。',
    [RISK.HIGH]:
      '情绪波动幅度大、恢复得慢。建议尽快与咨询师面谈，一起找找触发点和可以用的稳定方法。',
  },
  自我效能感: {
    [RISK.NONE]:
      '对自己能做成事有比较稳定的信心，遇到困难倾向于想办法而不是放弃。这是一份实打实的资源。',
    [RISK.LOW]:
      '整体相信自己能应付，但在压力大的时候会有些动摇。这很正常，压力回落时它通常也会回来。',
    [RISK.MEDIUM]:
      '遇到困难时容易觉得"反正也做不好"，开始变得困难。可以刻意从很小、能立刻完成的任务起步，重新积累"我能行"的经验。',
    [RISK.HIGH]:
      '对自己的能力信心偏低，很多事还没开始就先放弃了。这一档值得和咨询师一起看看这种判断是怎么形成的，以及怎么一点点松动它。',
  },
  孤独感: {
    [RISK.NONE]:
      '能感到身边有人可以说话、可以依靠，孤独感不突出。',
    [RISK.LOW]:
      '偶尔会觉得没人理解自己，但总体上仍有能联系的人。主动约一次见面或打个电话，往往就能缓解。',
    [RISK.MEDIUM]:
      '常常觉得孤单、缺少可以说心里话的人。建议先从一件低门槛的事做起：参加一次集体活动，或联系一位老同学。',
    [RISK.HIGH]:
      '孤独感比较强烈且持续。这很消耗人，也值得有人陪你一起想办法——预约面谈不是"承认自己没人"，而是多一个可用的支持。',
  },
  '正念/觉察': {
    [RISK.NONE]:
      '能清楚地察觉自己当下的状态，也分得清"我累了"和"我不想做"。这份觉察是调节情绪的底子。',
    [RISK.LOW]:
      '多数时候能知道自己在什么状态，偶尔会被念头带着走。每天几分钟的记录就能让它更稳。',
    [RISK.MEDIUM]:
      '不太容易分辨自己真实的状态，常常被情绪或念头推着走。可以从"一天记三次身体感受"这种小练习开始。',
    [RISK.HIGH]:
      '很少停下来观察自己的状态，很难说清自己到底怎么了。这类情况在面谈里通常推进得很快，建议预约一次。',
  },
  乐观性: {
    [RISK.NONE]:
      '对未来的预期整体积极，相信事情会好起来。这会在低谷时替你兜底。',
    [RISK.LOW]:
      '有时会担心将来，但多数时候仍抱有希望。',
    [RISK.MEDIUM]:
      '对未来的判断偏灰，容易先想到最坏的结果。这不是性格缺陷，而是可以调整的思维习惯，咨询面谈里常会专门处理它。',
    [RISK.HIGH]:
      '对未来的期待持续偏低。这一档建议尽快找人聊，不必一个人扛着这些判断。',
  },
  冲动性: {
    [RISK.NONE]:
      '做决定前会想一想，情绪上头时也能拉住自己。',
    [RISK.LOW]:
      '偶尔会一时冲动做决定，事后略感后悔。给自己定一条"重大决定隔夜再定"的规则，通常就够用。',
    [RISK.MEDIUM]:
      '比较容易被情绪带着做决定，事后常后悔。建议在情绪高点时先离开现场、延迟 24 小时再处理。',
    [RISK.HIGH]:
      '冲动倾向较明显，可能已经带来代价。建议与咨询师一起做一份"情绪上头时的应对清单"。',
  },
  危机评定: {
    [RISK.NONE]:
      '近期没有出现与自伤或放弃生命相关的想法。这是这一维最重要的信息。',
    [RISK.LOW]:
      '偶尔有过一闪而过的念头，但并没有真的想去做什么。这类念头常在极度疲惫或受挫时出现，值得被说出来——可以随时找咨询师，也可以拨打 12356 心理援助热线。',
    [RISK.MEDIUM]:
      '出现过与自伤或放弃生命相关的想法。请把这件事告诉一个具体的人（咨询师、辅导员、家人或朋友），不要一个人消化。紧急情况可拨打 12356 或 120。',
    [RISK.HIGH]:
      '与自伤或放弃生命相关的想法较明确。系统已经通知你所在学院的值班辅导员，会有人来联系你；如果你此刻感到危险，请立即拨打 120 或 12356，或联系身边信任的人陪着你。',
  },
  适应: {
    [RISK.NONE]:
      '在环境、节奏与人际上的适应整体顺利。',
    [RISK.LOW]:
      '适应过程中有些吃力，但基本能跟上。给你自己一点时间，这种吃力通常在几周内会递减。',
    [RISK.MEDIUM]:
      '适应上遇到较多困难，可能影响到学习节奏或人际。和辅导员聊一次"具体卡在哪"，往往比一个人琢磨有效。',
    [RISK.HIGH]:
      '适应上的困难比较突出。建议尽快联系学院或心理健康教育中心，把资源往你这边调一调，不必要求自己"硬适应"。',
  },
  就业: {
    [RISK.NONE]:
      '对就业这件事心态相对平稳，有大致的方向或计划。',
    [RISK.LOW]:
      '偶尔会为就业焦虑，但还影响不到日常。把"找工作"拆成简历、信息、投递几个具体动作，会好受很多。',
    [RISK.MEDIUM]:
      '就业带来的压力已经比较明显。可以约一次学校的就业指导或咨询面谈，先把模糊的担心变成几个能执行的步骤。',
    [RISK.HIGH]:
      '就业相关的不确定感持续且强烈，可能已经影响到情绪与睡眠。建议同时找就业指导与心理咨询两边聊聊。',
  },
}

/** 没有单独写评语的档位，按"是否正向维度"给一句通用说明 */
const GENERIC_BANDS = {
  negative: {
    [RISK.NONE]: '这一维度目前处在平稳范围，不需要额外做什么。',
    [RISK.LOW]: '这一维度有轻度困扰，值得留意但不必紧张。',
    [RISK.MEDIUM]: '这一维度达到明显困扰，建议主动找人聊一聊。',
    [RISK.HIGH]: '这一维度已达到需要关注的程度，建议尽快安排一次面谈。',
  },
  positive: {
    [RISK.NONE]: '这一维度是你的资源，可以在状态不好时主动用它。',
    [RISK.LOW]: '这一维度略低于你自己的常态，留意它的变化即可。',
    [RISK.MEDIUM]: '这一维度低于你自己的常态，可以从具体的小事开始把它找回来。',
    [RISK.HIGH]: '这一维度目前比较缺，建议和专业的人一起想想怎么把它补回来。',
  },
}

/**
 * 会话级建议 —— 按 `riskLevel` 给"整场筛查怎么处理"，
 * 与逐维度的区间评语分工不同（那是解释一个维度）。
 */
export const SESSION_ADVICE = {
  [RISK.CRISIS]:
    '本次筛查检出危机相关条目阳性。这不是诊断，但它意味着现在值得有专业的人陪你聊一聊。系统已同步通知你所在学院的值班辅导员。',
  [RISK.NONE]:
    '本次筛查各维度都在平稳范围。心理状态是动态的，本次结果只代表最近一段时间的情况。',
  [RISK.LOW]:
    '本次筛查提示存在轻度困扰，尚未达到需要专业干预的程度。推荐的调适方案可以帮你把状态稳住。',
  [RISK.MEDIUM]:
    '本次筛查提示有维度达到明显困扰。建议主动预约一次心理咨询面谈——在这个阶段介入，通常几次就能明显缓解。',
  [RISK.HIGH]:
    '本次筛查提示有明显的困扰信号，建议尽快联系学校心理健康教育中心安排面谈，并考虑告知一位你信任的人。',
}

/**
 * 未完成会话的建议。
 *
 * 13 维体系下一级本身就是一个**完整**的结论（6 个题包覆盖主要维度，
 * 一级阴性就是"这次筛查到此结束"），所以"只做了一级"不再是"没做完"。
 * 这条文案只用于**宽松判定**下的真·未完成（一行记录都没有，或只有防伪题包）。
 */
export const UNFINISHED_ADVICE =
  '这份会话没有有效的计分题记录，暂时无法给出结论。' +
  '回到测评中心重新完成本级别即可，之前已经完成的更高级别不会作废。'

/**
 * 这场筛查是不是**没有产生任何计分数据**。
 *
 * ⚠️ 这里的口径与老版本**相反**，务必注意：
 *   老版本"一级必进二级"，所以只有一级行 = 学生 4 道题就退出了 = 未完成；
 *   新版本一级本身就是分流结论：一级各项平稳 → 筛查正常结束，**不是没做完**。
 *   因此这里改成"一行有效的计分题包都没有"才算未完成。
 *
 * 判据用题包编码而不是后端下发的 `level`：编码第二位就是级别，
 * 而 `level` 字段在 mock 与真实后端之间曾经语义不一致（见历史注释）。
 *
 * @param {Array} paperResults 报告里的题包结果行
 * @returns {boolean} 没有任何计分题包行时为 true
 */
export function isUnfinished(paperResults) {
  const rows = (paperResults || []).filter((r) => {
    const code = String(r?.scaleCode || '')
    return levelOfBank(code) > 0 && !isAntiCheatBank(code)
  })
  return rows.length === 0
}

/**
 * 报告里的一行 → 维度的展示模型。
 *
 * 后端 `PaperResultVO` 是**题包级**的投影（一个题包一行，scaleCode 形如
 * "L2-A 抑郁与情绪"），而报告要看的是 13 个维度。这里把行摊平成维度：
 * 同一个维度如果二级、三级都有行（不是常规流程，但数据是外部输入），
 * 取级别更高的一行 —— 与后端 `ScoringEngine.evaluateDimensions` 同一条规则。
 *
 * @param {Array} paperResults 报告里的题包结果行
 * @returns {Array<{dimension,label,negative,level,state,text,banks:string[],questionCount:number,
 *                  reverseCount:number,crisisHit:boolean,sourceLevel:number}>}
 */
export function dimensionsOfRows(paperResults) {
  const byDim = new Map()

  for (const row of paperResults || []) {
    const code = String(row?.scaleCode || '')
    const level = levelOfBank(code)
    if (!level) continue

    // 一个题包可能覆盖多个维度（如 L1-A 同时给抑郁与情绪稳定性），
    // 所以按每个维度的 banks 反查，而不是靠题包名硬拆。
    for (const dimension of DIMENSION_ORDER) {
      const def = DIMENSION_DEFS[dimension]
      const ordered = (def.banks || []).map((b) => String(b || '').trim())
      if (ordered[level - 1] !== code) continue

      const prev = byDim.get(dimension)
      if (prev && prev.sourceLevel > level) continue
      // 后端没有下发逐维度分数时，用题包的粗分百分比作为兜底（只在 mock 场景出现）
      const percent = typeof row.percent === 'number' ? row.percent : null
      const trouble = percent == null ? null : troublePercent(dimension, percent)
      byDim.set(dimension, {
        dimension,
        label: def.label,
        negative: def.negative !== false,
        sourceLevel: level,
        bank: code,
        questionCount: row.questionCount || 0,
        reverseCount: row.reverseCount || 0,
        crisisHit: Boolean(row.crisisHit),
        percent,
        trouble,
        level: row.level || RISK.NONE,
        state: row.state || RISK_TEXT[row.level] || '',
      })
    }
  }

  // 按固定轴序输出，保证雷达图、明细、小结三处的顺序永远一致
  return DIMENSION_ORDER.filter((d) => byDim.has(d)).map((d) => {
    const item = byDim.get(d)
    const def = DIMENSION_DEFS[d]
    const band = item.trouble == null ? null : bandOf(def, item.trouble)
    return {
      ...item,
      level: band ? band.level : item.level,
      state: band ? band.state : item.state,
      banks: [item.bank],
    }
  })
}

/** 取第一个满足 `trouble <= max` 的档 */
function bandOf(def, trouble) {
  const bands = def?.bands || []
  if (!bands.length) return null
  return bands.find((b) => trouble <= b.max) || bands[bands.length - 1]
}

/** 该维度该等级下的一句评语 */
export function textOf(dimension, level) {
  const def = DIMENSION_DEFS[dimension]
  const table = BAND_TEXTS[dimension]
  if (table && table[level]) return table[level]
  const generic = GENERIC_BANDS[def && def.negative === false ? 'positive' : 'negative']
  return generic[level] || ''
}

/** 该维度的完整区间清单（页面上"全部区间、命中高亮"用） */
export function bandsOfDimension(dimension) {
  const def = DIMENSION_DEFS[dimension]
  if (!def) return []
  let next = 0
  return def.bands.map((band) => {
    const label = band.max >= 100 ? `≥${next}` : next === 0 ? `≤${band.max}` : `${next}-${band.max}`
    const row = { label, max: band.max, level: band.level, name: band.state, text: textOf(dimension, band.level) }
    next = band.max + 1
    return row
  })
}

const rankOfLevel = (level) => RISK_RANK[level] ?? 0

/** 需要关注的起点（与全局 MEDIUM 判定同一个常量，不写字面量） */
const NOTABLE_RANK = rankOfLevel(RISK.MEDIUM)

/** 一组维度里最重的一项 */
const heaviestOf = (items) =>
  items.reduce((a, b) => (rankOfLevel(b.level) > rankOfLevel(a.level) ? b : a))

/**
 * 综合小结 —— 报告中部那段"根据全部总结"。
 *
 * 全部事实从记录算出来（测了几个维度、哪几个在需要关注的档），没有一处写死的结论；
 * 只有最后一段建议按会话风险等级取 `SESSION_ADVICE`。
 *
 * @param {Array} paperResults 报告里的题包结果行
 * @param {{riskLevel?:string, crisis?:boolean, level?:number}} session 会话级结论
 */
export function buildSummary(paperResults, session = {}) {
  const dims = dimensionsOfRows(paperResults)
  if (dims.length === 0) return null

  const topLevel = Math.max(...dims.map((d) => d.sourceLevel))
  const crisis = Boolean(session.crisis) || dims.some((d) => d.crisisHit)
  const questionTotal = dims.reduce((n, d) => n + d.questionCount, 0)

  const worstRank = Math.max(...dims.map((d) => rankOfLevel(d.level)), 0)
  const worst = worstRank > 0 ? dims.filter((d) => rankOfLevel(d.level) === worstRank) : []

  const headline = crisis
    ? `本次筛查覆盖 ${dims.length} 个维度，检出危机相关条目阳性，需要有人尽快与你当面聊一聊。`
    : worst.length
      ? `本次筛查覆盖 ${dims.length} 个维度，其中「${worst.map((d) => d.label).join('、')}」落在需要关注的区间（${RISK_TEXT[worst[0].level] || worst[0].level}）。`
      : `本次筛查覆盖 ${dims.length} 个维度，全部在平稳或轻度范围。`

  const facts = [
    `本场筛查为${SCREEN_LEVEL[topLevel] || `第 ${topLevel} 级`}，共完成 ${questionTotal} 道计分题` +
      (topLevel > 1 ? '；一级的题只做分流，结论以更高一级为准。' : '；这一级本身就是完整结论。'),
  ]

  // 分三组讲：需要关注的先说，其次轻度，其余一句带过 —— 13 个维度逐条列会把小结写成流水账
  const notable = dims.filter((d) => rankOfLevel(d.level) >= NOTABLE_RANK && d.dimension !== '危机评定')
  const mild = dims.filter((d) => rankOfLevel(d.level) === rankOfLevel(RISK.LOW))
  const calm = dims.filter(
    (d) => rankOfLevel(d.level) < rankOfLevel(RISK.LOW) && d.dimension !== '危机评定',
  )

  if (notable.length) {
    facts.push(
      `达到"明显困扰"及以上：${notable
        .map((d) => `${d.label}（${d.state}，困扰度 ${d.trouble}）`)
        .join('、')}。`,
    )
  }
  if (mild.length) {
    facts.push(`轻度困扰：${mild.map((d) => d.label).join('、')}。`)
  }
  if (calm.length) {
    facts.push(`处在平稳范围：${calm.map((d) => d.label).join('、')}。`)
  }
  if (crisis) {
    facts.push('危机评定维度检出相关条目阳性，系统已生成高危工单并通知你所在学院的值班辅导员。')
  }

  return {
    headline,
    facts,
    advice: SESSION_ADVICE[crisis ? RISK.CRISIS : session.riskLevel || RISK.NONE] || '',
    crisis,
    unfinished: false,
    worst,
    scaleCount: dims.length,
    questionTotal,
  }
}

/* ─────────────── 维度联动解读：把几个维度放在一起看 ─────────────── */

/** 抑郁 × 焦虑这对儿是最常见的组合，值得单独一段 */
function moodPairInsight(dep, anx) {
  const depRank = rankOfLevel(dep.level)
  const anxRank = rankOfLevel(anx.level)

  if (depRank >= NOTABLE_RANK && anxRank >= NOTABLE_RANK) {
    return {
      key: 'mood-pair',
      tone: 'attention',
      title: '抑郁与焦虑同时偏高',
      text:
        '两个维度都落在需要关注的区间，这是本次最值得处理的一条。它们最容易互相加码：' +
        '睡不好让白天更难集中，注意力下降又反过来加重担心，于是两边一起变重。' +
        '建议在同一次面谈里把两边都讲一遍——只处理其中一头，另一头常常把进度拖住。',
    }
  }
  if (depRank >= NOTABLE_RANK || anxRank >= NOTABLE_RANK) {
    const heavy = depRank >= NOTABLE_RANK ? '抑郁' : '焦虑'
    const light = depRank >= NOTABLE_RANK ? '焦虑' : '抑郁'
    return {
      key: 'mood-pair',
      tone: 'attention',
      title: `以${heavy}为主`,
      text:
        `${heavy}维度落在需要关注的区间，${light}维度相对轻。先从主要的那一头入手：` +
        '它缓解之后，另一头通常会跟着回落。如果两周后仍是这个格局，再把两者放在一起评估。',
    }
  }
  if (depRank === 0 && anxRank === 0) {
    return {
      key: 'mood-pair',
      tone: 'plain',
      title: '情绪的两条主线都在平稳范围',
      text:
        '抑郁与焦虑都没有达到需要关注的区间，这一档不需要额外做什么。' +
        '保持现有的作息、运动与身边的支持关系即可——下一次复测的意义是看趋势，而不是找问题。',
    }
  }
  return {
    key: 'mood-pair',
    tone: 'plain',
    title: '情绪的两条主线都在轻度以内',
    text:
      '抑郁与焦虑都停在轻度及以下，属于"值得留意、尚未到需要干预"。' +
      '这一档常见于近期压力事件（考试、人际、作息紊乱），通常靠规律作息、适度运动，' +
      '以及把事说出来就能缓解。留意它已经持续了多久：两周以内的波动很常见，' +
      '超过两周仍不回落，再考虑预约一次面谈。',
  }
}

/** 正向资源组：自我效能感 / 正念觉察 / 乐观性 / 适应 同时偏低时单独提醒 */
function resourceInsight(dims) {
  const names = ['自我效能感', '正念/觉察', '乐观性', '适应']
  const picked = dims.filter((d) => names.includes(d.dimension))
  if (picked.length < 2) return null

  const low = picked.filter((d) => rankOfLevel(d.level) >= NOTABLE_RANK)
  if (low.length === 0) {
    return {
      key: 'resource',
      tone: 'plain',
      title: '心理资源整体还在',
      text:
        `自我效能感、正念/觉察、乐观性、适应这几项里有 ${picked.length} 项参与本次评估，` +
        '都没有落在需要关注的区间。这些是你状态不好时可以主动调用、也能被进一步放大的资源。',
    }
  }
  return {
    key: 'resource',
    tone: 'attention',
    title: `${low.map((d) => d.label).join('、')}偏低`,
    text:
      '这几个维度衡量的是"你手上有多少可以用的心理资源"，它们偏低时，' +
      '同样一件事会显得更难扛。它们也是最容易通过具体练习改善的一组：' +
      '每天固定时间睡醒、把大任务拆成能立刻开始的小步、每天记一条"今天做成了什么"。' +
      '这些做法不玄，两周左右通常就能感觉到差别。',
  }
}

/** 孤独感与自我效能的组合 —— "没人可说"和"觉得自己不行"常常同时出现 */
function connectionInsight(dims) {
  const loneliness = dims.find((d) => d.dimension === '孤独感')
  const efficacy = dims.find((d) => d.dimension === '自我效能感')
  if (!loneliness || !efficacy) return null

  const lonely = rankOfLevel(loneliness.level) >= NOTABLE_RANK
  const lowEfficacy = rankOfLevel(efficacy.level) >= NOTABLE_RANK
  if (!lonely && !lowEfficacy) return null

  if (lonely && lowEfficacy) {
    return {
      key: 'connection',
      tone: 'attention',
      title: '孤独感与自我效能感同时偏低',
      text:
        '一边觉得没人能说心里话，一边觉得说了也没用——这两种感受叠在一起时会互相加固。' +
        '建议先打破其中一环：找一位具体的人（同学、家人、咨询师）约定一次见面，' +
        '比"等状态好了再去找人"更容易开始。',
    }
  }
  return lonely
    ? {
        key: 'connection',
        tone: 'plain',
        title: '主要是孤独感偏高',
        text:
          '孤独感是这次比较突出的一项，而你的自我效能感还在。这说明你并不缺"能把事做成"的能力，' +
          '缺的是可以一起说说话的人。主动约一次，往往比想象中容易。',
      }
    : {
        key: 'connection',
        tone: 'plain',
        title: '主要是自我效能感偏低',
        text:
          '你身边并不缺可说的人，但对"自己能不能做好"的信心偏弱。' +
          '这种时候最容易掉进的坑是"先不做就不会失败"。' +
          '把目标缩到小得不能再小的一步，先把成功经验攒回来。',
      }
}

/** 就业维度只在临近毕业时有意义，单独提一句，避免大二学生被它吓到 */
function employmentInsight(dims, grade) {
  const employment = dims.find((d) => d.dimension === '就业')
  if (!employment) return null
  const senior = grade === '2023' || grade === '2024'

  if (rankOfLevel(employment.level) >= NOTABLE_RANK) {
    return {
      key: 'employment',
      tone: senior ? 'attention' : 'plain',
      title: '就业相关的压力偏高',
      text: senior
        ? '临近毕业，就业维度的分数偏高很常见，但它确实会持续消耗精力。' +
          '建议把"找工作"拆成几个具体动作（改简历、查岗位、投三份），' +
          '每一件都能在一天内完成——模糊的担心比具体的事更费人。'
        : '就业维度的分数偏高。你离毕业还有时间，' +
          '这一档更适合读作"对将来的不确定感已经在积累"，可以早点开始了解方向，但不必现在就焦虑。',
    }
  }
  return {
    key: 'employment',
    tone: 'plain',
    title: '就业相关心态平稳',
    text: '对就业这件事目前心态相对平稳，有大致的方向或计划。',
  }
}

/**
 * 维度联动解读 —— 单维度的区间评语在"各维度明细"里，
 * 这里回答的是**几个维度放在一起该怎么读**。
 *
 * @param {Array} paperResults 报告里的题包结果行
 * @param {{riskLevel?:string, crisis?:boolean, grade?:string}} session 会话级结论
 * @returns {Array<{key:string, tone:'attention'|'plain'|'pending', title:string, text:string}>}
 */
export function dimensionInsights(paperResults, session = {}) {
  const dims = dimensionsOfRows(paperResults)
  if (dims.length === 0) return []

  const insights = []

  const dep = dims.find((d) => d.dimension === '抑郁')
  const anx = dims.find((d) => d.dimension === '焦虑')
  if (dep && anx) insights.push(moodPairInsight(dep, anx))

  const resource = resourceInsight(dims)
  if (resource) insights.push(resource)

  const connection = connectionInsight(dims)
  if (connection) insights.push(connection)

  const employment = employmentInsight(dims, session.grade)
  if (employment) insights.push(employment)

  return insights.filter(Boolean)
}

/** 13 维按"情绪 / 自我 / 资源 / 风险"分组的标题，页面上的小标题用它 */
export function groupsOf(dims) {
  return DIMENSION_GROUPS.map((g) => ({
    key: g.key,
    title: g.title,
    items: dims.filter((d) => g.dimensions.includes(d.dimension)),
  })).filter((g) => g.items.length > 0)
}

/**
 * 开发期自检：每个维度的区间评语条数与等级必须与 `DIMENSION_DEFS` 对齐。
 *
 * 只 warn 不抛 —— 文案对不上不该让整页白屏，但必须在控制台大声说出来。
 * 生产构建里整段被 tree-shake 掉（`import.meta.env.DEV` 为 false）。
 */
function assertBandsAligned() {
  if (!import.meta.env?.DEV) return
  for (const dim of DIMENSION_ORDER) {
    const def = DIMENSION_DEFS[dim]
    if (!def || !def.bands?.length) continue
    const table = BAND_TEXTS[dim]
    if (!table) {
      console.warn(`[report] 维度 ${dim} 有分档定义但没有区间评语（会退回通用说明）`)
      continue
    }
    for (const band of def.bands) {
      if (!table[band.level]) {
        console.warn(`[report] 维度 ${dim} 的 ${band.level} 档缺少评语`)
      }
    }
  }
}

assertBandsAligned()