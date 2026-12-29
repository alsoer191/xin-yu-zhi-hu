/**
 * 13 维计分规格（前端唯一真源）。
 *
 * 后端 {@code scoring} 包是判定方，本文件是它的**镜像规格**，用途只有一个：
 * 让前端在"还没提交"的时候也能把维度分算出来给 mock、给预览、给页面做即时反馈。
 * 真正的结论（风险等级、是否升级、是否建工单）永远以 `/assessment/submit` 的响应为准，
 * 前端算错了不会影响落库数据 —— 这一点是这份文件能存在的前提。
 *
 * 与老版本的区别：判定主体从"量表"换成了"13 个维度"。老版本按 PHQ-9/SDS 这样的
 * 量表算总分再套阈值；新版本每个维度有自己的满分（用几个题包覆盖它）与四档阈值，
 * 维度分是百分比（困扰度 0~100，正向维度会翻过来），阈值也是百分比。
 *
 * ⚠️ 四条口径必须与后端逐字一致，否则前端预览会跟报告页对不上：
 *   1. 反向题换算：`scoreMin + scoreBase - raw`（不是 `scoreBase + 1 - raw`，
 *      后者在 0~3 制上会算出 4，是个不报错的静默错值）；
 *   2. 正向维度（自我效能感/正念/乐观性/适应）的困扰度 = 100 - 原始百分比；
 *   3. 同一维度在两级都测过时，**取更高一级**（不是取更大值）；
 *   4. 档位取第一个满足 `困扰度 <= max` 的档，都不满足落到最后一档。
 *
 * 本文件为纯函数，不依赖 Vue / Pinia / axios。
 */

import { DIMENSION, RISK, RISK_RANK, GRADE_SENIOR, GRADE_JUNIOR } from './constants'

/** 每个题包的题目数（后端 ScaleDefs.QUESTIONS_PER_PAPER） */
export const QUESTIONS_PER_PAPER = 10

/** 每个选项的最高分（0~3 四档） */
export const OPTION_MAX = 3

/**
 * 13 维定义。
 *
 * bands 为升序数组，取第一个满足 `trouble <= max` 的档；最后一项 max 恒为 100。
 * negative=false 的维度是正向维度（分越高越好），困扰度要翻过来算。
 * banks[n] 是第 n+1 级覆盖该维度的题包编码，null 表示该级不测这一维。
 */
export const DIMENSION_DEFS = {
  [DIMENSION.DEPRESSION]: {
    dimension: DIMENSION.DEPRESSION,
    label: '抑郁',
    negative: true,
    bands: [
      { max: 40, level: RISK.NONE, state: '平稳' },
      { max: 55, level: RISK.LOW, state: '轻度困扰' },
      { max: 70, level: RISK.MEDIUM, state: '明显困扰' },
      { max: 100, level: RISK.HIGH, state: '需要关注' },
    ],
    banks: ['L1-A 抑郁与情绪', 'L2-A 抑郁与情绪', 'L3-A 抑郁深度'],
  },
  [DIMENSION.ANXIETY]: {
    dimension: DIMENSION.ANXIETY,
    label: '焦虑',
    negative: true,
    bands: [
      { max: 40, level: RISK.NONE, state: '平稳' },
      { max: 55, level: RISK.LOW, state: '轻度困扰' },
      { max: 70, level: RISK.MEDIUM, state: '明显困扰' },
      { max: 100, level: RISK.HIGH, state: '需要关注' },
    ],
    banks: ['L1-B 焦虑与压力', 'L2-B 焦虑与压力', 'L3-B 焦虑与压力'],
  },
  [DIMENSION.STRESS]: {
    dimension: DIMENSION.STRESS,
    label: '压力',
    negative: true,
    bands: [
      { max: 40, level: RISK.NONE, state: '平稳' },
      { max: 55, level: RISK.LOW, state: '轻度困扰' },
      { max: 70, level: RISK.MEDIUM, state: '明显困扰' },
      { max: 100, level: RISK.HIGH, state: '需要关注' },
    ],
    banks: [null, 'L2-B 焦虑与压力', 'L3-B 焦虑与压力'],
  },
  [DIMENSION.INFERIORITY]: {
    dimension: DIMENSION.INFERIORITY,
    label: '自卑',
    negative: true,
    bands: [
      { max: 40, level: RISK.NONE, state: '平稳' },
      { max: 55, level: RISK.LOW, state: '轻度困扰' },
      { max: 70, level: RISK.MEDIUM, state: '明显困扰' },
      { max: 100, level: RISK.HIGH, state: '需要关注' },
    ],
    banks: ['L1-C 自卑与孤独', 'L2-C 自卑与孤独', 'L3-C 自卑与孤独'],
  },
  [DIMENSION.EMOTION_STABILITY]: {
    dimension: DIMENSION.EMOTION_STABILITY,
    label: '情绪稳定性',
    negative: true,
    bands: [
      { max: 35, level: RISK.NONE, state: '平稳' },
      { max: 50, level: RISK.LOW, state: '轻度困扰' },
      { max: 65, level: RISK.MEDIUM, state: '明显困扰' },
      { max: 100, level: RISK.HIGH, state: '需要关注' },
    ],
    banks: ['L1-E 正念与情绪稳定', 'L2-E 乐观与冲动', 'L3-H 情绪稳定与复测对照'],
  },
  [DIMENSION.SELF_EFFICACY]: {
    dimension: DIMENSION.SELF_EFFICACY,
    label: '自我效能感',
    negative: false,
    bands: [
      { max: 35, level: RISK.NONE, state: '稳定' },
      { max: 50, level: RISK.LOW, state: '轻度不足' },
      { max: 65, level: RISK.MEDIUM, state: '明显不足' },
      { max: 100, level: RISK.HIGH, state: '需要支持' },
    ],
    banks: ['L1-D 自我效能与乐观', 'L2-D 自我效能与正念', 'L3-D 自我效能与正念'],
  },
  [DIMENSION.LONELINESS]: {
    dimension: DIMENSION.LONELINESS,
    label: '孤独感',
    negative: true,
    bands: [
      { max: 40, level: RISK.NONE, state: '平稳' },
      { max: 55, level: RISK.LOW, state: '轻度困扰' },
      { max: 70, level: RISK.MEDIUM, state: '明显困扰' },
      { max: 100, level: RISK.HIGH, state: '需要关注' },
    ],
    banks: ['L1-C 自卑与孤独', 'L2-C 自卑与孤独', 'L3-C 自卑与孤独'],
  },
  [DIMENSION.MINDFULNESS]: {
    dimension: DIMENSION.MINDFULNESS,
    label: '正念/觉察',
    negative: false,
    bands: [
      { max: 35, level: RISK.NONE, state: '稳定' },
      { max: 50, level: RISK.LOW, state: '轻度不足' },
      { max: 65, level: RISK.MEDIUM, state: '明显不足' },
      { max: 100, level: RISK.HIGH, state: '需要支持' },
    ],
    banks: ['L1-E 正念与情绪稳定', 'L2-D 自我效能与正念', 'L3-D 自我效能与正念'],
  },
  [DIMENSION.OPTIMISM]: {
    dimension: DIMENSION.OPTIMISM,
    label: '乐观性',
    negative: false,
    bands: [
      { max: 35, level: RISK.NONE, state: '稳定' },
      { max: 50, level: RISK.LOW, state: '轻度不足' },
      { max: 65, level: RISK.MEDIUM, state: '明显不足' },
      { max: 100, level: RISK.HIGH, state: '需要支持' },
    ],
    banks: ['L1-D 自我效能与乐观', 'L2-E 乐观与冲动', 'L3-E 乐观与冲动'],
  },
  [DIMENSION.IMPULSIVITY]: {
    dimension: DIMENSION.IMPULSIVITY,
    label: '冲动性',
    negative: true,
    bands: [
      { max: 40, level: RISK.NONE, state: '平稳' },
      { max: 55, level: RISK.LOW, state: '轻度困扰' },
      { max: 70, level: RISK.MEDIUM, state: '明显困扰' },
      { max: 100, level: RISK.HIGH, state: '需要关注' },
    ],
    banks: [null, 'L2-E 乐观与冲动', 'L3-E 乐观与冲动'],
  },
  [DIMENSION.CRISIS]: {
    dimension: DIMENSION.CRISIS,
    label: '危机评定',
    negative: true,
    bands: [
      { max: 20, level: RISK.NONE, state: '平稳' },
      { max: 40, level: RISK.LOW, state: '轻度困扰' },
      { max: 60, level: RISK.MEDIUM, state: '明显困扰' },
      { max: 100, level: RISK.HIGH, state: '需要关注' },
    ],
    banks: ['L1-F 适应与危机', 'L2-G 危机与安全', 'L3-G 危机评估'],
  },
  [DIMENSION.ADAPTATION]: {
    dimension: DIMENSION.ADAPTATION,
    label: '适应',
    negative: false,
    bands: [
      { max: 35, level: RISK.NONE, state: '稳定' },
      { max: 50, level: RISK.LOW, state: '轻度不足' },
      { max: 65, level: RISK.MEDIUM, state: '明显不足' },
      { max: 100, level: RISK.HIGH, state: '需要支持' },
    ],
    banks: ['L1-F 适应与危机', 'L2-F 适应与就业', 'L3-F 适应与就业'],
  },
  [DIMENSION.EMPLOYMENT]: {
    dimension: DIMENSION.EMPLOYMENT,
    label: '就业',
    negative: true,
    bands: [
      { max: 40, level: RISK.NONE, state: '平稳' },
      { max: 55, level: RISK.LOW, state: '轻度困扰' },
      { max: 70, level: RISK.MEDIUM, state: '明显困扰' },
      { max: 100, level: RISK.HIGH, state: '需要关注' },
    ],
    banks: [null, 'L2-F 适应与就业', 'L3-F 适应与就业'],
  },
}

/** 维度轴序（任务书顺序 = 后端 Dimension 枚举顺序，雷达图固定用它） */
export const DIMENSION_ORDER = Object.keys(DIMENSION_DEFS)

/** 三级分别覆盖的题包（计分题包，不含防伪） */
export const LEVEL_BANKS = {
  1: ['L1-A 抑郁与情绪', 'L1-B 焦虑与压力', 'L1-C 自卑与孤独',
    'L1-D 自我效能与乐观', 'L1-E 正念与情绪稳定', 'L1-F 适应与危机'],
  2: ['L2-A 抑郁与情绪', 'L2-B 焦虑与压力', 'L2-C 自卑与孤独', 'L2-D 自我效能与正念',
    'L2-E 乐观与冲动', 'L2-F 适应与就业', 'L2-G 危机与安全'],
  3: ['L3-A 抑郁深度', 'L3-B 焦虑与压力', 'L3-C 自卑与孤独', 'L3-D 自我效能与正念',
    'L3-E 乐观与冲动', 'L3-F 适应与就业', 'L3-G 危机评估', 'L3-H 情绪稳定与复测对照'],
}

/** 每级计分题量（不含 6 道防伪题） */
export const LEVEL_QUESTION_COUNT = { 1: 60, 2: 70, 3: 80 }

/** 每级防伪题包编码（3 道常识判断 + 3 道同源心理题） */
export const LEVEL_ANTI_CHEAT_BANKS = {
  1: ['L1-SENSE-常识', 'L1-CONS-同源'],
  2: ['L2-SENSE-常识', 'L2-CONS-同源'],
  3: ['L3-SENSE-常识', 'L3-CONS-同源'],
}

/**
 * 三级时长窗口（分钟），与后端 AntiCheatEngine.DURATION_WINDOW 逐项对齐。
 *
 * ⚠️ 这是**判定口径**，不是"建议用时"：低于下限判秒答、超过上限判挂机。
 * 一级 4~14、二级 5~16、三级 6~18。
 */
export const LEVEL_DURATION = {
  1: { min: 4, max: 14 },
  2: { min: 5, max: 16 },
  3: { min: 6, max: 18 },
}

/**
 * 三级预期用时（分钟）—— 取窗口的中位数，只用于"约 X 分钟"这类展示。
 *
 * ⚠️ 早先写死 {1: 7, 2: 9, 3: 12}，与 4~14 / 5~16 的判定窗口对不上：
 * 学生看到"约 7 分钟"，却可能因为 14 分 30 秒被拦，完全无法理解原因。
 * 现在展示值与判定值出自同一张表，改窗口只需改 LEVEL_DURATION。
 */
export const LEVEL_MINUTES = {
  1: Math.round((LEVEL_DURATION[1].min + LEVEL_DURATION[1].max) / 2),
  2: Math.round((LEVEL_DURATION[2].min + LEVEL_DURATION[2].max) / 2),
  3: Math.round((LEVEL_DURATION[3].min + LEVEL_DURATION[3].max) / 2),
}

/** 某一级的时长窗口文案，如 "4~14 分钟"；非法级别返回空串 */
export function durationText(level) {
  const d = LEVEL_DURATION[Number(level)]
  return d ? `${d.min}~${d.max} 分钟` : ''
}

/** 该级别的完整题包列表：计分包在前、防伪包在后（与后端 paperCodes 同序） */
export function banksOfLevel(level) {
  const n = Number(level)
  if (!LEVEL_BANKS[n]) {
    throw new Error(`无效的筛查级别：${level}`)
  }
  return [...LEVEL_BANKS[n], ...LEVEL_ANTI_CHEAT_BANKS[n]]
}

/** 从题包编码反推级别；不是新体系编码时返回 0 */
export function levelOfBank(code) {
  const s = String(code || '')
  if (s.length < 2 || s[0] !== 'L') {
    return 0
  }
  const n = Number(s[1])
  return n >= 1 && n <= 3 ? n : 0
}

/** 是否防伪题包 */
export function isAntiCheatBank(code) {
  const s = String(code || '')
  return s.includes('-SENSE-') || s.includes('-CONS-')
}

/** 反向计分：0~3 制下即 `3 - raw`，用参数化写法避免换量表时出错 */
export function applyReverse(rawScore, scoreMin, scoreMax, reverseScored) {
  const raw = Number(rawScore)
  return reverseScored ? Number(scoreMin) + Number(scoreMax) - raw : raw
}

/** 取第一个满足 `value <= max` 的档；都不满足时取最后一档 */
export function bandFromBands(value, bands = []) {
  if (!bands.length) {
    return null
  }
  for (const band of bands) {
    if (value <= band.max) {
      return band
    }
  }
  return bands[bands.length - 1]
}

/** 正向维度的困扰度要翻过来：自我效能感 92% 意味着困扰度 8 */
export function troublePercent(dimension, percent) {
  const def = DIMENSION_DEFS[dimension]
  const p = Math.max(0, Math.min(100, Number(percent) || 0))
  return def && def.negative === false ? 100 - p : p
}

/** 按困扰度定档 */
export function levelOf(dimension, trouble) {
  const def = DIMENSION_DEFS[dimension]
  const band = def ? bandFromBands(trouble, def.bands) : null
  return band ? band.level : RISK.NONE
}

/** 该维度在该级覆盖几个题包 → 满分题数 */
export function questionsOf(dimension, level) {
  const def = DIMENSION_DEFS[dimension]
  if (!def) {
    return 0
  }
  const bank = def.banks[Number(level) - 1]
  // 一个题包 10 题；同一维度在不同级别只由一个题包覆盖
  return bank ? QUESTIONS_PER_PAPER : 0
}

/**
 * 从逐题作答还原 13 维分数。
 *
 * @param answers 每项 { dimension, rawScore, reverseScored, bankLevel }
 * @returns { [dimension]: { dimension, label, percent, trouble, level, state, count, sourceLevel, negative } }
 *
 * 跨级取更高一级：同一维度在一级和二级都测过时，二级的题更多、更贴近该维度，
 * 用二级的结果替换一级（不是取最大值 —— 取最大值会让"一级虚高、二级正常"的人
 * 被永久钉在一级的档位上）。
 */
export function evaluateDimensions(answers = []) {
  const acc = {}
  for (const a of answers) {
    const dim = a && a.dimension
    const def = DIMENSION_DEFS[dim]
    if (!def) {
      continue
    }
    const level = Number(a.bankLevel) || 1
    const cur = acc[dim]
    if (cur && level < cur.sourceLevel) {
      continue
    }
    if (cur && level > cur.sourceLevel) {
      delete acc[dim]
    }
    const item = acc[dim] || (acc[dim] = { raw: 0, count: 0, sourceLevel: level })
    item.raw += Number(a.rawScore) || 0
    item.count += 1
  }

  const out = {}
  for (const dimension of DIMENSION_ORDER) {
    const item = acc[dimension]
    if (!item) {
      continue
    }
    const def = DIMENSION_DEFS[dimension]
    const fullMark = item.count * OPTION_MAX
    const rawPercent = fullMark > 0 ? Math.round((item.raw * 100) / fullMark) : 0
    const trouble = troublePercent(dimension, rawPercent)
    const band = bandFromBands(trouble, def.bands)
    out[dimension] = {
      dimension,
      label: def.label,
      negative: def.negative !== false,
      percent: rawPercent,
      trouble,
      level: band ? band.level : RISK.NONE,
      state: band ? band.state : '平稳',
      count: item.count,
      sourceLevel: item.sourceLevel,
    }
  }
  return out
}

/** 13 维 → 雷达图轴（只输出测到的维度，按固定轴序） */
export function buildRadar(dimensions = {}) {
  return DIMENSION_ORDER
    .filter((dim) => dimensions[dim])
    .map((dim) => {
      const d = dimensions[dim]
      return {
        dimension: d.label,
        code: dim,
        raw: d.percent,
        fullMark: 100,
        score: d.trouble,
        percent: d.trouble,
        level: d.level,
        state: d.state,
        negative: d.negative,
      }
    })
}

/** 会话级风险：危机优先，否则取最差档 */
export function sessionRiskLevel(dimensions = {}, crisisHit = false) {
  const labels = Object.values(RISK)
  let worst = RISK.NONE
  for (const key of Object.keys(dimensions)) {
    const level = dimensions[key] && dimensions[key].level
    if (level && RISK_RANK[level] > RISK_RANK[worst]) {
      worst = level
    }
  }
  if (crisisHit && RISK_RANK[RISK.CRISIS] > RISK_RANK[worst]) {
    return RISK.CRISIS
  }
  return labels.includes(worst) ? worst : RISK.NONE
}

/** 一级阳性：任一维度 ≥ 中度，或命中危机条目 */
export function level1Positive(dimensions = {}, crisisHit = false) {
  if (crisisHit) {
    return true
  }
  return Object.values(dimensions).some((d) => RISK_RANK[d.level] >= RISK_RANK[RISK.MEDIUM])
}

/** 二级是否需要进三级：任一维度 ≥ 高危，或命中危机条目（中度不进三级） */
export function level2NeedsLevel3(dimensions = {}, crisisHit = false) {
  if (crisisHit) {
    return true
  }
  return Object.values(dimensions).some((d) => RISK_RANK[d.level] >= RISK_RANK[RISK.HIGH])
}

/** 主要标签：危机 > 抑郁 > 焦虑 > 就业(大三大四) > 压力 > 适应 */
export function deriveMainTag(dimensions = {}, crisisHit = false, grade) {
  if (crisisHit) {
    return '危机'
  }
  const at = (dim, min) => dimensions[dim] && RISK_RANK[dimensions[dim].level] >= RISK_RANK[min]
  if (at(DIMENSION.DEPRESSION, RISK.MEDIUM)) return '抑郁'
  if (at(DIMENSION.ANXIETY, RISK.MEDIUM)) return '焦虑'
  const senior = grade === GRADE_SENIOR || grade === GRADE_JUNIOR
  if (senior && at(DIMENSION.EMPLOYMENT, RISK.MEDIUM)) return '就业'
  if (at(DIMENSION.STRESS, RISK.MEDIUM)) return '压力'
  if (at(DIMENSION.ADAPTATION, RISK.MEDIUM)) return '适应'

  let worst = null
  for (const dim of DIMENSION_ORDER) {
    const d = dimensions[dim]
    if (!d || d.negative === false) {
      continue
    }
    if (!worst || d.trouble > worst.trouble) {
      worst = d
    }
  }
  if (!worst) {
    return '适应'
  }
  if (worst.dimension === DIMENSION.DEPRESSION) return '抑郁'
  if (worst.dimension === DIMENSION.ANXIETY || worst.dimension === DIMENSION.STRESS) return '焦虑'
  if (worst.dimension === DIMENSION.EMPLOYMENT) return senior ? '就业' : '适应'
  return '适应'
}

/** 是否高危及以上 */
export function isHighRisk(level) {
  return RISK_RANK[level] >= RISK_RANK[RISK.HIGH]
}

/** 取维度定义的便捷方法（未知返回 null） */
export function getDimensionMeta(dimension) {
  return DIMENSION_DEFS[dimension] || null
}