/**
 * 13 维题库（前端 mock 用）。
 *
 * 与后端 `src/main/java/com/psy/xinyuzhihu/scoring/ScaleDefs.java` 的题包编排**同一份设计**：
 *   一级 6 包 × 10 题 = 60 题，二级 7 包 = 70 题，三级 8 包 = 80 题；
 *   每级另有 6 道效度题（3 道常识判断 + 3 道同源心理题），不计分、不进分数表。
 *
 * ⚠️ 这里只放**题面骨架**，不放正式题库：
 *   正式题库在数据库 `scale_question` 表里（由 `sql/mysql/20b_dimension_bank.sql` 生成），
 *   后端下发时按 paper_code 分组。mock 再抄一份 330 道题，改一处漏改另一处的风险
 *   远大于它带来的演示价值。
 *
 *   因此 mock 模式下：**题数与题包编排是真的**（前端据此渲染进度、区间、分组），
 *   题干则由每题的角色（负向/正向/反向/危机）生成一句占位描述。要看真实题目请接后端。
 *
 * 题包 → 维度 的对应关系必须与 `utils/scoring.js` 的 `DIMENSION_DEFS.banks` 一致，
 * 不一致时报告页摊平维度会得到空表 —— 那里就是唯一真源，这里只做反向索引。
 */

import { DIMENSION_DEFS, DIMENSION_ORDER, QUESTIONS_PER_PAPER, isAntiCheatBank } from '@/utils/scoring'
import { PAPER } from '@/utils/constants'

/** 0~3 级评分（负向 / 正向题通用） */
const OPT_NEG = [
  { label: '完全不符合', score: 0 },
  { label: '有点符合', score: 1 },
  { label: '比较符合', score: 2 },
  { label: '完全符合', score: 3 },
]

/** 三级危机题的四档（0 分即"没有"，> crisisThreshold 触发危机响应） */
const OPT_CRISIS = [
  { label: '没有', score: 0 },
  { label: '有过念头', score: 1 },
  { label: '想过并考虑过', score: 2 },
  { label: '想过并有计划', score: 3 },
]

/** 常识判断题：对/错（score=1 表示"是"，与后端一致） */
const OPT_SENSE = [
  { label: '是', score: 1 },
  { label: '否', score: 0 },
]

/** 同源心理题：四个同义选项，用于"连点同一位置"的判定 */
const OPT_CONSISTENCY = [
  { label: '非常符合', score: 3 },
  { label: '比较符合', score: 2 },
  { label: '不太符合', score: 1 },
  { label: '完全不符合', score: 0 },
]

/** 题包编码 → 该包承担的维度列表 */
const DIMS_BY_BANK = (() => {
  const map = new Map()
  for (const dimension of DIMENSION_ORDER) {
    const def = DIMENSION_DEFS[dimension]
    ;(def.banks || []).forEach((code, idx) => {
      const key = String(code || '').trim()
      if (!key) return
      if (!map.has(key)) map.set(key, { level: idx + 1, dimensions: [] })
      map.get(key).dimensions.push(dimension)
    })
  }
  return map
})()

/**
 * 一包 10 道题的"角色"编排。
 *
 * 题 2 与题 4 在负向维度上写成反向表述（"我很少…" 这类），
 * 这就是报告页"含 N 道反向计分题"的来源；
 * 危机维度吃掉自己那一份，并把**最后一题**设为危急条目。
 */
function roleOf(dimension, indexInDim, perDim) {
  const crisis = dimension === '危机评定'
  if (crisis) return indexInDim === perDim - 1 ? 'crisis' : 'negative'
  if (indexInDim === 1 || indexInDim === 3) return 'reverse'
  return 'negative'
}

function contentOf(bank, dimension, role, no) {
  const label = role === 'crisis' ? '危急条目' : role === 'reverse' ? '反向表述' : '自我描述'
  return `【${bank} · ${dimension}】第 ${no} 题（${label}示例题干，接入后端后显示正式题目）`
}

/** 生成一个题包的题目数组（10 道计分题） */
function buildBank(bank) {
  const meta = DIMS_BY_BANK.get(bank)
  const dimensions = meta?.dimensions?.length ? meta.dimensions : ['抑郁']
  const perDim = Math.max(1, Math.floor(QUESTIONS_PER_PAPER / dimensions.length))

  const items = []
  dimensions.forEach((dimension, di) => {
    // 除不尽的余数补给最后一维，保证正好 10 题
    const count = di === dimensions.length - 1 ? QUESTIONS_PER_PAPER - perDim * (dimensions.length - 1) : perDim
    for (let i = 0; i < count; i += 1) {
      items.push({ dimension, role: roleOf(dimension, i, count) })
    }
  })

  return items.map((item, i) => {
    const questionNo = i + 1
    const crisis = item.role === 'crisis'
    return {
      questionNo,
      content: contentOf(bank, item.dimension, item.role, questionNo),
      dimension: item.dimension,
      options: (crisis ? OPT_CRISIS : OPT_NEG).map((o) => ({ ...o })),
      reverseScored: item.role === 'reverse',
      isCrisisItem: crisis,
      crisisThreshold: 0,
    }
  })
}

/** 效度题包：3 道常识判断 + 3 道同源心理题 */
const SENSE_STEMS = {
  1: ['每个人生活中都要喝水', '太阳从西边升起', '冬天一般会比夏天冷'],
  2: ['一年通常有 12 个月', '水的沸点大约是 50 度', '早上起床后通常会感到饥饿'],
  3: ['人在睡眠中会做梦', '月亮本身会发光', '普通感冒多由病毒引起'],
}

const SENSE_ANSWERS = {
  // true 表示这句话是对的
  1: [true, false, true],
  2: [true, false, true],
  3: [true, false, true],
}

const CONS_STEMS = {
  1: ['最近我常常提不起精神', '最近我很容易感到疲惫', '最近我做什么都少了点劲头'],
  2: ['这段时间我睡得不踏实', '这段时间我的睡眠质量不高', '这段时间我夜里容易醒'],
  3: ['最近我对未来有些担心', '最近我常为将来的事发愁', '最近我对自己以后的路没底'],
}

/** 取某题包的全部题目（计分包 10 道；效度包 6 道） */
export function getQuestions(paperCode) {
  if (!paperCode) throw new Error('题包编码为空')

  if (isAntiCheatBank(paperCode)) {
    const level = Number(String(paperCode).charAt(1)) || 1
    if (String(paperCode).includes('SENSE')) {
      return SENSE_STEMS[level].map((stem, i) => ({
        questionNo: i + 1,
        content: stem,
        dimension: null,
        options: OPT_SENSE.map((o) => ({ ...o })),
        reverseScored: false,
        isCrisisItem: false,
        crisisThreshold: 0,
        // 正确答案只用于 mock 演示；真实链路里正确答案**永远不下发**
        mockCorrect: SENSE_ANSWERS[level][i],
      }))
    }
    return CONS_STEMS[level].map((stem, i) => ({
      questionNo: i + 1,
      content: stem,
      dimension: null,
      options: OPT_CONSISTENCY.map((o) => ({ ...o })),
      reverseScored: false,
      isCrisisItem: false,
      crisisThreshold: 0,
    }))
  }

  return buildBank(paperCode)
}

/** 题包承担的维度（报告页不直接用它，摊平走 utils/report.js） */
export function dimensionsOfBank(paperCode) {
  return [...(DIMS_BY_BANK.get(paperCode)?.dimensions || [])]
}

/** 题包级别（1 / 2 / 3），效度包也能取到 */
export function levelOfBankCode(paperCode) {
  return DIMS_BY_BANK.get(paperCode)?.level || Number(String(paperCode).charAt(1)) || 0
}

/** 题包全称（mock 里题包编码本身就是可读名字，见 utils/scoring.js 的注释） */
export const PAPER_NAMES = Object.fromEntries(
  Object.values(PAPER).map((code) => [code, code]),
)

/** 题型自检：计分题 210（60 + 70 + 80）+ 效度题 18 */
export const TOTAL_QUESTION_COUNT = Object.values(PAPER).reduce(
  (sum, code) => sum + getQuestions(code).length,
  0,
)