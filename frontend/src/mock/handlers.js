/**
 * Mock 接口处理器。
 *
 * ⚠️ 契约要求：每个处理器返回的都是后端统一信封 `{ code, msg, data }`，
 * 与 R.java 逐字段一致。只要守住这一条，把 VITE_USE_MOCK 翻成 false
 * 业务代码就不需要任何改动。
 *
 * 计分与升降级**不在这里重新实现**，一律调用 @/utils/scoring 的纯函数——
 * mock 和后端 ScoringEngine 必须共用同一套规则，否则本地跑通、联调必炸。
 *
 * 13 维体系下这本账更简单也更硬：
 *   每个题包只负责回答"它承担的那几个维度各得几分、这几题的原始百分比是多少"，
 *   真正的结论（某个维度落在哪一档、要不要进下一级、会话级风险、主要标签）
 *   全部由 utils/scoring.js 的 evaluateDimensions / level1Positive / deriveMainTag 算——
 *   那三个函数与后端 ScoringEngine 是同一套规则，mock 不再自己写一遍。
 */

import {
  PAPER,
  RISK,
  RISK_RANK,
  ALERT_STATUS,
  RETEST_INTERVAL_DAYS,
  RISK_TO_TIER,
  DIMENSION_ORDER,
} from '@/utils/constants'
import {
  LEVEL_BANKS,
  QUESTIONS_PER_PAPER,
  evaluateDimensions,
  buildRadar,
  sessionRiskLevel,
  level1Positive,
  level2NeedsLevel3,
  deriveMainTag,
  isAntiCheatBank,
  levelOfBank,
} from '@/utils/scoring'
import { getQuestions } from './data/scales'
import { matchPlans, findPlan, INTERVENTION_PLANS } from './data/plans'
import {
  ALL_STUDENTS,
  DEMO_ACCOUNTS,
  DEMO_COUNSELORS,
  DEMO_PASSWORD,
  classExists,
  findStudentInfo,
  findStudentInfoByPhone,
  listClassOptions,
  majorOfClass,
  scopeStudents,
  searchAccounts,
} from './data/students'
import { getDb, persist, resetDb, mockHash, SCALE_ID, SCALE_CODE_BY_ID } from './db'
// 手机号掩码是**服务端**职责（后端自己算，前端 utils/format.js 的同名函数只是兜底）；
// mock 借用同一个实现，保证两侧看到的字符串一字不差
import { maskPhone } from '@/utils/format'

// ─────────────────────────── 通用工具 ───────────────────────────

/** 成功信封 */
export const ok = (data = null, msg = 'ok') => ({ code: 200, msg, data })

/** 失败信封 */
export const fail = (msg, code = 500) => ({ code, msg, data: null })

/** 业务异常（会被 dispatch 捕获转成 fail 信封） */
export class MockBizError extends Error {
  constructor(msg, code = 400) {
    super(msg)
    this.code = code
  }
}// ─────────────────────────── 题包 / 题目 ───────────────────────────

/**
 * 题包元信息 VO（对齐 scale_info 表 / 后端 ScaleVO）。
 *
 * 13 维体系里"量表"这个概念已经消失，一包就是一段 10 题的题包：
 * 它覆盖一到两个维度，级别由编码决定（L1/L2/L3）。
 */
function scaleVo(code) {
  const level = levelOfBank(code)
  const antiCheat = isAntiCheatBank(code)
  return {
    id: SCALE_ID[code],
    scaleCode: code,
    scaleName: code,
    shortName: code,
    description: antiCheat ? '效度检查题（不计分）' : `覆盖 ${dimensionsOfBank(code).join('、')}`,
    totalQuestions: getQuestions(code).length,
    level,
    scoreBase: 3,
    scoringRule: 'SUM',
    // 与 LEVEL_DURATION（4~14 / 5~16 / 6~18）的中位数一致，改窗口时同步这里
    estimatedMinutes: level === 1 ? 9 : level === 2 ? 10 : 12,
  }
}

/** 该题包承担的维度（从题目反推，避免再抄一份"题包→维度"的关系表） */
function dimensionsOfBank(code) {
  const dims = []
  getQuestions(code).forEach((item) => {
    if (item.dimension && !dims.includes(item.dimension)) dims.push(item.dimension)
  })
  return dims
}

/** 题目 VO（对齐 scale_question 表，字段名用后端的 is_reverse / options_json） */
function questionVo(scaleCode, item) {
  return {
    id: SCALE_ID[scaleCode] * 1000 + item.questionNo,
    scaleId: SCALE_ID[scaleCode],
    scaleCode,
    questionNo: item.questionNo,
    content: item.content,
    dimension: item.dimension || null,
    isReverse: Boolean(item.reverseScored),
    isCrisisItem: Boolean(item.isCrisisItem),
    crisisThreshold: item.crisisThreshold ?? 0,
    optionsJson: JSON.stringify(item.options),
    options: item.options,
  }
}

/**
 * 把前端提交的作答整理成"计分 + 效度"两摞。
 *
 * 返回：
 *   scored  —— 计分题的 { dimension, rawScore, reverseScored, bankLevel }，
 *              直接喂给 utils/scoring.evaluateDimensions
 *   sense   —— 常识判断题的对错（mock 题库里带 mockCorrect，仅演示用）
 *   consistency —— 同源心理题选的选项分值（判"连点同一位置"）
 *   choices —— 所有计分题的原始分值（判"某个选项占比过高"）
 *   paperResults —— 每个计分题包自己的原始分与维度分（报告页摊平用）
 */
function splitAnswers(level, answers) {
  const scores = []
  const sense = []
  const consistency = []
  const choices = []
  const paperResults = []

  LEVEL_BANKS[level].forEach((code) => {
    const bankLevel = levelOfBank(code)
    const questions = getQuestions(code)
    const submitted = (answers || []).filter((a) => SCALE_CODE_BY_ID[a.scaleId] === code)
    if (submitted.length === 0) {
      throw new MockBizError(`${code} 尚有题目未作答`)
    }

    const dimScores = {}
    let rawScore = 0
    let reverseCount = 0
    let crisisHit = false
    let count = 0

    submitted.forEach((a) => {
      const q = questions.find((item) => item.questionNo === a.questionNo)
      if (!q) return
      const raw = Number(a.rawScore)
      count += 1
      choices.push(raw)
      scores.push({
        dimension: q.dimension,
        rawScore: raw,
        reverseScored: Boolean(q.reverseScored),
        bankLevel,
      })
      dimScores[q.dimension] = (dimScores[q.dimension] || 0) + raw
      rawScore += raw
      if (q.reverseScored) reverseCount += 1
      if (q.isCrisisItem && raw > (q.crisisThreshold ?? 0)) crisisHit = true
    })

    paperResults.push({
      paperCode: code,
      paperName: code,
      rawScore,
      standardScore: rawScore,
      score: rawScore,
      questionCount: count || QUESTIONS_PER_PAPER,
      level: RISK.NONE,
      crisisHit,
      reverseCount,
      dimensionScores: dimScores,
    })
  })

  ;['SENSE', 'CONS'].forEach((kind) => {
    const code = `L${level}-${kind}-${kind === 'SENSE' ? '常识' : '同源'}`
    const questions = getQuestions(code)
    const submitted = (answers || []).filter((a) => SCALE_CODE_BY_ID[a.scaleId] === code)
    submitted.forEach((a) => {
      const q = questions.find((item) => item.questionNo === a.questionNo)
      if (!q) return
      if (kind === 'SENSE') {
        sense.push(Number(a.rawScore) === (q.mockCorrect ? 1 : 0))
      } else {
        consistency.push(Number(a.rawScore))
      }
    })
  })

  return { scores, sense, consistency, choices, paperResults }
}

/**
 * 效度闸门（与后端 AntiCheatEngine 同一套规则）。
 *
 * 只有三项在 mock 里能判：常识题、同源题、选项占比。
 * 时长窗口**不判** —— mock 没有服务端时间戳，客户端算出来的"用了 8 分钟"
 * 一个回车就能改，判了也不可信；真实链路的时长判定在服务端做。
 */
function checkValidity(level, { sense, consistency, choices }) {
  if (sense.length === 3) {
    const correct = sense.filter(Boolean).length
    if (correct < 2) {
      return { code: 'COMMON_SENSE', correct }
    }
  }
  if (consistency.length === 3) {
    const distinct = new Set(consistency).size
    if (distinct < 2) {
      return { code: 'CONSISTENCY' }
    }
  }
  if (choices.length >= 10) {
    const counts = {}
    choices.forEach((c) => {
      counts[c] = (counts[c] || 0) + 1
    })
    const max = Math.max(...Object.values(counts))
    if (max / choices.length > 0.65) {
      return { code: 'OPTION_BIAS' }
    }
  }
  return null
}

// ─────────────────────────── 测评 / 题包 ───────────────────────────
/**
 * 把一条已落库的记录（assessment_record 的一行）还原成"这一级交过什么"。
 *
 * 回查历史会话时内存里没有当时的作答明细，只能从记录行的 dimension_scores 还原。
 * 记录的粒度是"会话 × 题包"，所以：
 *   - 题包级别、它承担的维度都能从编码/题包骨架取回来；
 *   - 各维度的原始分就在 dimension_scores 里（值是原始分，不是百分比）。
 */
function resultsOfSession(rows) {
  const byLevel = {}
  rows.forEach((row) => {
    const level = levelOfBank(row.scaleCode)
    if (!level) return
    const dims = row.dimensionScores || {}
    const questionCount = QUESTIONS_PER_PAPER
    ;(byLevel[level] || (byLevel[level] = [])).push({
      paperCode: row.scaleCode,
      paperName: row.scaleCode,
      rawScore: row.totalScore || 0,
      standardScore: row.standardScore ?? row.totalScore ?? 0,
      score: row.totalScore || 0,
      questionCount,
      level: row.riskLevel || RISK.NONE,
      crisisHit: Boolean(row.crisisFlag),
      reverseCount: 0,
      dimensionScores: dims,
    })
  })
  return byLevel
}

/**
 * 记录行 → 13 维分。
 *
 * `dimension_scores` 里存的是**该维度在这包里的原始分之和**，而一包
 * 10 道题由一到两个维度分摊（见 mock/data/scales.js 的 roleOf）。
 * 所以这里按"这一包里承担该维度的题数"还原出每题平均分，
 * 再展开成逐题的 { rawScore, bankLevel } 交给 evaluateDimensions ——
 * 它与后端同一套规则：同一维度跨级时取更高一级，正向维度翻困扰度，按四档定级。
 */
function dimensionsOfResults(resultsByLevel) {
  const answers = []
  Object.values(resultsByLevel).forEach((results) => {
    results.forEach((r) => {
      const level = levelOfBank(r.paperCode) || 1
      const segments = segmentOfBank(r.paperCode)
      Object.entries(r.dimensionScores || {}).forEach(([dimension, raw]) => {
        const perDimCount = segments[dimension] || 1
        const avg = Number(raw) / perDimCount
        for (let i = 0; i < perDimCount; i += 1) {
          answers.push({
            dimension,
            rawScore: Math.round(avg),
            reverseScored: false,
            bankLevel: level,
          })
        }
      })
    })
  })
  return evaluateDimensions(answers)
}

/** 题包 → { 维度: 该维度在这包里的题数 }，与 mock/data/scales.js 的编排保持一致 */
function segmentOfBank(code) {
  const segments = {}
  getQuestions(code).forEach((item) => {
    if (!item.dimension) return
    segments[item.dimension] = (segments[item.dimension] || 0) + 1
  })
  return segments
}

const assessment = {
  /**
   * 开始一级 / 进入下一级。
   * 返回该级别下全部题包及其题目；题目由"服务端"下发，前端不本地查表。
   *
   * 13 维体系下一级不再是"一律进二级"的分流器：一级阴性就是完整结论。
   * 因此这里只负责下发题目，升不升级由 /submit 按维度分算。
   */
  'POST /assessment/start': ({ body, config }) => {
    const user = currentUser(config)
    const level = Number(body?.level || 1)
    const codes = LEVEL_BANKS[level]
    if (!codes) throw new MockBizError(`无效的筛查级别：${level}`)

    const db = getDb()
    // 闸门只开在一级：换级续答不受冷却影响（这时候本来就是"同一次测评"）
    if (level === 1) assertRetestAllowed(user.id)

    const sessionId = `S${db.seq.session++}`
    db.sessions[sessionId] = {
      id: sessionId,
      userId: user.id,
      username: user.username,
      finished: false,
      crisis: false,
      resultsByLevel: {},
      finalRiskLevel: null,
      mainTag: null,
    }
    persist()

    const levelCodes = [...codes, `L${level}-SENSE-常识`, `L${level}-CONS-同源`]

    return ok({
      sessionId,
      level,
      papers: levelCodes.map((code) => ({
        ...scaleVo(code),
        questions: getQuestions(code).map((item) => questionVo(code, item)),
      })),
    })
  },

  /**
   * 当前是否可以开始新的一级筛查。
   *
   * ⚠️ 这个接口的用途是**把等待说出来**，不是拦截——真正的闸门在
   * POST /assessment/start 里（它自己会再算一次）。前端拿到 canRetest=false
   * 应当禁用按钮并显示"还有 N 天"，而不是让用户点了再看报错。
   */
  'GET /assessment/eligibility': ({ config }) => {
    const user = currentUser(config)
    return ok(retestInfoOf(user.id))
  },

  /**
   * 提交某一级的作答。
   *
   * 三道闸门与后端同序：
   *   ① 效度（常识题 / 同源题 / 选项占比）—— 不过就**一行都不落库**，只返回 invalid；
   *   ② 维度计分（evaluateDimensions）—— 跨级取更高一级；
   *   ③ 升降级（level1Positive / level2NeedsLevel3）—— 一级看"明显困扰"，二级看"需要关注"。
   */
  'POST /assessment/submit': ({ body, config }) => {
    const user = currentUser(config)
    const { sessionId, level, answers } = body || {}
    const db = getDb()
    const session = db.sessions[sessionId]
    if (!session) throw new MockBizError('测评会话不存在或已失效')

    const lvl = Number(level || 1)
    if (!LEVEL_BANKS[lvl]) throw new MockBizError(`无效的筛查级别：${lvl}`)

    const { scores, sense, consistency, choices, paperResults } = splitAnswers(lvl, answers)

    // ① 效度闸门
    const invalid = checkValidity(lvl, { sense, consistency, choices })
    if (invalid) {
      return ok({
        sessionId,
        level: lvl,
        finished: false,
        escalate: false,
        invalid: true,
        validityCode: invalid.code,
        reason:
          '本次作答的作答节奏或作答模式与常规不符，系统无法据此给出可信结论。' +
          '本轮不产生分数，也不会影响你的既往记录。请在状态平稳、环境安静时，认真重测本级就好。',
      })
    }

    // ② 维度分：本级 + 之前各级一起算（跨级取更高一级）
    session.resultsByLevel[lvl] = paperResults
    const dims = dimensionsOfResults(session.resultsByLevel)
    const crisis = paperResults.some((r) => r.crisisHit) || Boolean(session.crisis)
    if (crisis) {
      session.crisis = true
      session.crisisReason = '三级危机评估检出危急条目阳性，建议 24 小时内面对面访谈'
    }

    const interimScores = Object.fromEntries(
      DIMENSION_ORDER.filter((d) => dims[d]).map((d) => [d, dims[d].trouble]),
    )

    // ③ 升降级
    let nextLevel = null
    if (lvl === 1 && level1Positive(dims, crisis) && !session.resultsByLevel[2]) {
      nextLevel = 2
    } else if (lvl === 2 && level2NeedsLevel3(dims, crisis) && !session.resultsByLevel[3]) {
      nextLevel = 3
    }

    if (nextLevel) {
      session.level = lvl
      persist()
      const codes = [...LEVEL_BANKS[nextLevel], `L${nextLevel}-SENSE-常识`, `L${nextLevel}-CONS-同源`]
      return ok({
        sessionId,
        level: lvl,
        finished: false,
        escalate: true,
        nextLevel,
        crisis,
        crisisReason: session.crisisReason || null,
        riskLevel: sessionRiskLevel(dims, crisis),
        matchRule: lvl === 1 ? 'LEVEL1_DIMENSION_POSITIVE' : 'LEVEL2_HIGH_RISK',
        reason:
          lvl === 1
            ? '一级普筛里出现了需要进一步确认的信号，建议继续完成二级筛查'
            : '二级筛查里有维度落在需要关注的区间，建议进入三级进一步评估',
        interimScores,
        nextPapers: codes.map((code) => ({
          ...scaleVo(code),
          questions: getQuestions(code).map((item) => questionVo(code, item)),
        })),
      })
    }

    // 收口：落库（一行 = 会话 × 题包）
    const riskLevel = sessionRiskLevel(dims, crisis)
    const profile = profileOfUser(user)
    const mainTag = deriveMainTag(dims, crisis, profile.grade)

    session.finished = true
    session.level = lvl
    session.finalRiskLevel = riskLevel
    session.mainTag = mainTag

    const allResults = Object.values(session.resultsByLevel).flat()
    const recordIds = []
    allResults.forEach((r) => {
      const id = db.seq.record++
      recordIds.push(id)
      db.records.push({
        id,
        userId: profile.userId,
        studentNo: profile.studentNo,
        realName: profile.realName,
        college: profile.college,
        grade: profile.grade,
        className: profile.className,
        scaleId: SCALE_ID[r.paperCode],
        scaleCode: r.paperCode,
        totalScore: r.rawScore,
        standardScore: r.standardScore,
        // 行级等级取会话结论：mock 不再逐行复算（后端才是判定方）
        riskLevel,
        crisisFlag: r.crisisHit,
        mainTag,
        // 行上的 level 与题包级别一一对应，不是"这场会话做到哪一级"
        level: levelOfBank(r.paperCode) || lvl,
        dimensionScores: r.dimensionScores,
        sessionId,
        createTime: new Date().toISOString(),
      })
    })

    // 中风险及以上建工单（与后端 createWarningIfNeeded 同阈值）
    let warningId = null
    if (RISK_RANK[riskLevel] >= RISK_RANK[RISK.MEDIUM]) {
      warningId = db.seq.warning++
      db.warnings.push({
        id: warningId,
        warningNo: `RA${new Date().getFullYear()}${String(warningId).padStart(6, '0')}`,
        userId: profile.userId,
        recordId: recordIds[0],
        studentNo: profile.studentNo,
        realName: profile.realName,
        college: profile.college,
        grade: profile.grade,
        className: profile.className,
        riskLevel,
        status: ALERT_STATUS.PENDING,
        triggerType: crisis ? (lvl === 3 ? 'CRISIS_INTERVIEW' : 'CRISIS_ITEM') : 'SCORE_THRESHOLD',
        triggerDetail: crisis
          ? session.crisisReason || '危急条目阳性'
          : '多个维度超过关注阈值，建议安排一次面谈',
        handlerId: DEMO_COUNSELORS.find((c) => c.college === profile.college)?.id || null,
        createTime: new Date().toISOString(),
        updateTime: new Date().toISOString(),
        closeTime: null,
      })
    }

    persist()

    return ok({
      sessionId,
      level: lvl,
      finished: true,
      escalate: false,
      nextLevel: null,
      crisis,
      crisisReason: session.crisisReason || null,
      riskLevel,
      mainTag,
      matchRule: lvl === 3 ? 'LEVEL3_NEGATIVE' : lvl === 2 ? 'LEVEL2_NEGATIVE' : 'LEVEL1_CONTINUE',
      reason: '本轮筛查已完成，结论以上面的风险等级为准',
      interimScores,
      recordId: sessionId,
      warningId,
      paperResults: allResults.map((r) => ({
        scaleCode: r.paperCode,
        scaleName: r.paperName,
        rawScore: r.rawScore,
        standardScore: r.standardScore,
        score: r.score,
        level: riskLevel,
        crisisHit: r.crisisHit,
        reverseCount: r.reverseCount,
        questionCount: r.questionCount,
        percent: Math.round((r.rawScore * 100) / ((r.questionCount || QUESTIONS_PER_PAPER) * 3)),
      })),
      radar: buildRadar(dims),
    })
  },

  /** 测评结果（结果页 & 个人主页复用） */
  'GET /assessment/result/{sessionId}': ({ params, config }) => {
    currentUser(config)
    const db = getDb()
    const session = db.sessions[params.sessionId]
    const records = db.records.filter((r) => r.sessionId === params.sessionId)
    if (!session && records.length === 0) throw new MockBizError('测评记录不存在', 404)

    // 归属从记录的**快照**取，不去学籍库反查：自助注册的学生在学籍库里没有对应行，
    // 反查会得到 undefined，方案匹配的范围会被悄悄放宽成全校
    const owner = records[0] || null

    const resultsByLevel =
      session?.resultsByLevel && Object.keys(session.resultsByLevel).length
        ? session.resultsByLevel
        : resultsOfSession(records)

    const allResults = Object.values(resultsByLevel).flat()
    const dims = dimensionsOfResults(resultsByLevel)
    const crisis = allResults.some((r) => r.crisisHit)
    const riskLevel = session?.finalRiskLevel || sessionRiskLevel(dims, crisis)

    // 会话的 level = **已提交题包的最高级别**，不是"下一级要答的级别"：
    // 只做完一级就退出的会话给 1；报告页判断"这次做完了没有"靠的就是这个语义
    const submittedLevels = Object.keys(resultsByLevel).map(Number)
    const reachedLevel = submittedLevels.length ? Math.max(1, ...submittedLevels) : 1
    const mainTag = session?.mainTag || deriveMainTag(dims, crisis, owner?.grade)

    return ok({
      sessionId: params.sessionId,
      level: reachedLevel,
      riskLevel,
      crisis,
      crisisReason: session?.crisisReason || null,
      mainTag,
      createTime: records[0]?.createTime || session?.createTime || new Date().toISOString(),
      radar: buildRadar(dims),
      paperResults: allResults.map((r) => ({
        scaleCode: r.paperCode,
        scaleName: r.paperName,
        rawScore: r.rawScore,
        standardScore: r.standardScore,
        score: r.score,
        level: riskLevel,
        crisisHit: r.crisisHit,
        reverseCount: r.reverseCount,
        questionCount: r.questionCount,
        percent: Math.round((r.rawScore * 100) / ((r.questionCount || QUESTIONS_PER_PAPER) * 3)),
      })),
      plans: mainTag
        ? matchPlans(mainTag, {
            college: owner?.college,
            grade: owner?.grade,
            limit: 3,
          })
        : [],
      /*
       * ⚠️ 这里**刻意不下发** knowledge（按年级 + 评分差异匹配的科普内容）。
       *
       * 它的源数据是后端 knowledge_topic 表（含详解与解决方法的长文本），
       * 前端这边没有等价的数据文件。要在这里补齐，就得把上百条内容再抄一份到 JS 里 ——
       * 那正是 30_plan_seed.sql 花力气避免的事（"改了源真忘了改副本"没有任何报错）。
       *
       * 因此 mock 模式下报告页不显示这一块（AssessmentResult.vue 用
       * `v-if="result.knowledge"` 判空，缺字段只是少一块，不会报错）。
       */
    })
  },

  /**
   * 13 维评测解读报告。
   *
   * mock 没有模型，也不能假装有：直接给一份**规则引擎口径**的模板报告，
   * `source: 'FALLBACK'`，与后端 ReportService 的兜底分支同形状。
   */
  'GET /assessment/report/{sessionId}': ({ params, config }) => {
    currentUser(config)
    const db = getDb()
    const records = db.records.filter((r) => r.sessionId === params.sessionId)
    const session = db.sessions[params.sessionId]
    if (!session && records.length === 0) throw new MockBizError('测评记录不存在', 404)

    const resultsByLevel =
      session?.resultsByLevel && Object.keys(session.resultsByLevel).length
        ? session.resultsByLevel
        : resultsOfSession(records)
    const dims = dimensionsOfResults(resultsByLevel)
    const ordered = Object.values(dims).sort((a, b) => b.trouble - a.trouble)
    const top = ordered[0]
    const crisis = Object.values(resultsByLevel)
      .flat()
      .some((r) => r.crisisHit)
    const riskLevel = session?.finalRiskLevel || sessionRiskLevel(dims, crisis)
    const stateText = {
      NONE: '一切平稳',
      LOW: '有一些波动',
      MEDIUM: '需要留意',
      HIGH: '需要支持',
      CRISIS: '需要马上有人陪着你',
    }

    return ok({
      sessionId: params.sessionId,
      title: '关于最近这段时间的你',
      state: stateText[riskLevel] || '需要留意',
      riskLevel,
      crisis,
      sections: [
        {
          heading: '先说一句',
          body: '这份报告只是把你在量表上打过的勾整理成一份自述，不是诊断。你怎么评价自己，比任何一个分数都更接近真相。',
        },
        {
          heading: top ? `最值得留意的是「${top.dimension}」` : '各维度都比较平稳',
          body: top
            ? `这次「${top.dimension}」的困扰度是 ${top.trouble}（状态：${top.state}）。它更多说明你最近在这方面花了不少力气，而不是你哪里不好。`
            : '这次的各个维度都落在平稳区间，说明你整体状态不错。',
        },
        {
          heading: '现在可以做的',
          body: '把困扰度最高的那一维写下来，问问自己"这周有没有一件小事能让我轻松一点点"。找不到就从最容易的一条开始：睡够、出门走走、约一个能说话的人。',
        },
      ],
      encounters: [
        '一两次失眠或早醒，白天有点提不起劲',
        '在人多的地方突然想一个人待着',
        '对原本喜欢的事失去兴趣，持续一两周',
        '比起"想开点"，更需要有人听你把话说完',
      ],
      readings: [
        '把情绪当成信号，而不是缺陷',
        '写三行日记：今天发生了什么、我当时什么感受、我希望什么',
        '每周固定一次"离线时段"，不带手机散步',
        '如果困扰持续超过两周并影响睡眠与学习，去心理中心聊一次',
      ],
      generatedAt: new Date().toISOString(),
      source: 'FALLBACK',
      notice: '当前为离线演示模式，解读由规则模板生成；接入后端后会由 DeepSeek 按你的实际分数撰写。',
    })
  },

  /** 情绪趋势折线（13 维口径：每个维度一条线，值 = 困扰度） */
  'GET /assessment/trend': ({ config }) => {
    const user = currentUser(config)
    const db = getDb()
    const mine = db.records
      .filter((r) => r.userId === user.id)
      .sort((a, b) => new Date(a.createTime) - new Date(b.createTime))

    // 同一天可能有多个题包 → 先按会话归组算维度分，再按日期摊平
    const byDate = new Map()
    const bySession = new Map()
    mine.forEach((r) => {
      const key = r.sessionId || `legacy-${r.id}`
      if (!bySession.has(key)) bySession.set(key, { rows: [], date: r.createTime.slice(0, 10) })
      bySession.get(key).rows.push(r)
    })
    bySession.forEach(({ rows, date }) => {
      const dims = dimensionsOfResults(resultsOfSession(rows))
      if (!byDate.has(date)) byDate.set(date, { date, dims: {} })
      const point = byDate.get(date)
      Object.values(dims).forEach((d) => {
        point.dims[d.dimension] = d.trouble
      })
    })

    return ok(
      [...byDate.values()]
        .sort((a, b) => a.date.localeCompare(b.date))
        .map((row) => ({
          date: row.date,
          dims: Object.fromEntries(
            DIMENSION_ORDER.filter((d) => row.dims[d] != null).map((d) => [d, row.dims[d]]),
          ),
        })),
    )
  },

  /** 最近一次测评的雷达图 */
  'GET /assessment/radar': ({ config }) => {
    const user = currentUser(config)
    const db = getDb()
    const mine = db.records
      .filter((r) => r.userId === user.id)
      .sort((a, b) => new Date(b.createTime) - new Date(a.createTime))
    if (mine.length === 0) return ok([])

    const latestSession = mine[0].sessionId
    const sameSession = latestSession
      ? mine.filter((r) => r.sessionId === latestSession)
      : mine.slice(0, 20)

    return ok(buildRadar(dimensionsOfResults(resultsOfSession(sameSession))))
  },

  /** 历史测评列表 */
  'GET /assessment/history': ({ config, params }) => {
    const user = currentUser(config)
    const db = getDb()
    const page = Number(params?.page || 1)
    const size = Number(params?.size || 10)

    const mine = db.records
      .filter((r) => r.userId === user.id)
      .sort((a, b) => new Date(b.createTime) - new Date(a.createTime))

    // 按 session 归组，一次测评算一条历史
    const grouped = new Map()
    for (const r of mine) {
      const key = r.sessionId || `legacy-${r.id}`
      if (!grouped.has(key)) {
        grouped.set(key, {
          sessionId: key,
          createTime: r.createTime,
          scales: [],
          riskLevel: r.riskLevel,
        })
      }
      const g = grouped.get(key)
      g.scales.push(r.scaleCode)
      if (RISK_RANK[r.riskLevel] > RISK_RANK[g.riskLevel]) g.riskLevel = r.riskLevel
    }

    const list = [...grouped.values()]
    const start = (page - 1) * size
    return ok({ total: list.length, records: list.slice(start, start + size), page, size })
  },
}
const student = {
  /** 首页聚合：一次请求渲染整页 */
  'GET /student/dashboard': ({ config }) => {
    const user = currentUser(config)
    const db = getDb()
    const mine = db.records
      .filter((r) => r.userId === user.id)
      .sort((a, b) => new Date(b.createTime) - new Date(a.createTime))

    if (mine.length === 0) {
      // 未测评 → 前端走 el-empty 空状态分支
      return ok({
        hasAssessment: false,
        userInfo: userInfoVO(user),
        latest: null,
        trend: [],
        radar: [],
        plans: [],
      })
    }

    const latestSession = mine[0].sessionId
    const latestRows = latestSession ? mine.filter((r) => r.sessionId === latestSession) : mine.slice(0, 4)
    // crisis 与 riskLevel 是**两个口径**，不要用一个去推另一个：
    //   crisis    —— 本会话是否出现过危机条目阳性（粘性的事实，首页横幅用它）
    //   riskLevel —— 会话结论，与辅导员名单/班级卡片同一份计算（latestRiskOf）
    const latestCrisis = latestRows.some((r) => r.crisisFlag)
    const latestRisk = latestRiskOf(user.id).riskLevel
    // 13 维：记录行只存"题包 × 维度"的原始分，主标签要先把它们摊平成维度分再判
    const latestDims = dimensionsOfResults(resultsOfSession(latestRows))
    const mainTag =
      latestRows.find((r) => r.mainTag)?.mainTag ||
      deriveMainTag(latestDims, latestCrisis, user.grade)

    return ok({
      hasAssessment: true,
      userInfo: userInfoVO(user),
      latest: {
        sessionId: latestSession,
        createTime: mine[0].createTime,
        riskLevel: latestRisk,
        crisis: latestCrisis,
        mainTag,
      },
      // 趋势与雷达复用同一套计算，避免多处口径不一致
      trend: assessment['GET /assessment/trend']({ config }).data,
      radar: buildRadar(latestDims),
      plans: matchPlans(mainTag, { college: user.college, grade: user.grade, limit: 3 }),
    })
  },

  'GET /student/profile': ({ config }) => {
    const user = currentUser(config)
    const db = getDb()
    const mine = db.records.filter((r) => r.userId === user.id)
    return ok({
      userInfo: userInfoVO(user),
      assessmentCount: new Set(mine.map((r) => r.sessionId)).size,
      lastAssessmentTime: mine.length
        ? mine.sort((a, b) => new Date(b.createTime) - new Date(a.createTime))[0].createTime
        : null,
    })
  },

  /** 智能推送：按 年级 + 学院 + 主要问题标签 匹配 */
  'GET /student/plans/recommend': ({ config, params }) => {
    const user = currentUser(config)
    const tag = params?.tag
    const list = tag ? matchPlans(tag, { college: user.college, grade: user.grade, limit: 5 }) : INTERVENTION_PLANS.slice(0, 5)
    return ok(list)
  },

  'GET /student/plans/{id}': ({ params }) => {
    const plan = findPlan(params.id)
    if (!plan) throw new MockBizError('方案不存在', 404)
    return ok(plan)
  },
}

// ─────────────────────────── 辅导员端 ───────────────────────────

/** 数据权限：只从登录用户取范围，绝不读请求参数里的 college */
function scopedWarnings(user) {
  const db = getDb()
  return db.warnings.filter((w) => {
    if (user.role === 'counselor' && user.college && w.college !== user.college) return false
    if (user.role === 'counselor' && user.grade && w.grade !== user.grade) return false
    return true
  })
}

const dayMs = 24 * 60 * 60 * 1000

const alert = {
  /** 预警列表：高危置顶（SQL Server 下用 CASE WHEN 而非 MySQL 的 FIELD） */
  'GET /alert/page': ({ config, params }) => {
    const user = currentUser(config)
    let list = scopedWarnings(user)

    if (params?.status) list = list.filter((w) => w.status === params.status)
    if (params?.riskLevel) list = list.filter((w) => w.riskLevel === params.riskLevel)
    if (params?.grade) list = list.filter((w) => w.grade === params.grade)
    if (params?.className) list = list.filter((w) => w.className === params.className)
    if (params?.keyword) {
      const kw = String(params.keyword)
      list = list.filter((w) => w.realName.includes(kw) || w.studentNo.includes(kw))
    }

    list = [...list].sort((a, b) => {
      const byRisk = RISK_RANK[b.riskLevel] - RISK_RANK[a.riskLevel]
      if (byRisk !== 0) return byRisk
      return new Date(b.createTime) - new Date(a.createTime)
    })

    const page = Number(params?.page || 1)
    const size = Number(params?.size || 10)
    const start = (page - 1) * size

    return ok({
      total: list.length,
      records: list.slice(start, start + size).map(warningVo),
      page,
      size,
    })
  },

  /** 值班通道：危机且待处理，按处置时限升序 */
  'GET /alert/crisis/pending': ({ config }) => {
    const user = currentUser(config)
    const list = scopedWarnings(user)
      .filter((w) => w.riskLevel === RISK.CRISIS && w.status === ALERT_STATUS.PENDING)
      .sort((a, b) => new Date(a.createTime) - new Date(b.createTime))
    return ok(list.map(warningVo))
  },

  'GET /alert/{id}': ({ params, config }) => {
    const user = currentUser(config)
    const w = scopedWarnings(user).find((item) => String(item.id) === String(params.id))
    if (!w) throw new MockBizError('预警工单不存在或不在你的管辖范围内', 404)
    return ok(warningVo(w))
  },

  /**
   * ★ 分级信息披露（Tiered Disclosure）。
   *
   * 关键：低/中风险时 keyItemHints 字段**整个不存在**（不是 null，是不序列化），
   * 即使抓包也拿不到。这是隐私合规设计，不能靠前端 v-if 隐藏。
   */
  'GET /alert/{id}/detail': ({ params, config }) => {
    const user = currentUser(config)
    const w = scopedWarnings(user).find((item) => String(item.id) === String(params.id))
    if (!w) throw new MockBizError('预警工单不存在或不在你的管辖范围内', 404)

    const tier = RISK_TO_TIER[w.riskLevel] || 1
    const detail = {
      ...warningVo(w),
      discloseTier: tier,
      tierDescription: {
        1: '仅可见总分与风险等级',
        2: '可见总分、维度得分与历史趋势',
        3: '可见关键条目提示与转介建议（本次查看已记入审计日志）',
      }[tier],
    }

    if (tier >= 2) {
      detail.dimensionScores = { 抑郁: 76, 焦虑: 68, 危机风险: 80 }
      detail.historyTrend = [
        { date: '2025-12-21', SDS: 48, SAS: 45 },
        { date: '2026-03-21', SDS: 55, SAS: 52 },
        { date: '2026-06-21', SDS: 66, SAS: 61 },
        { date: '2026-09-21', SDS: 76, SAS: 68 },
      ]
    }

    if (tier >= 3) {
      detail.keyItemHints = ['PHQ-9 第 9 题阳性：存在自伤/自杀意念条目阳性']
      detail.referralSuggestion = '建议 24 小时内完成首次面谈并评估转介至校心理咨询中心'
      // 高危查看留痕
      detail.auditNotice = '本次查看已记入审计日志'
    }

    return ok(detail)
  },

  'GET /alert/statistics/overview': ({ config }) => {
    const user = currentUser(config)
    const list = scopedWarnings(user)
    return ok({
      total: list.length,
      pending: list.filter((w) => w.status === ALERT_STATUS.PENDING).length,
      following: list.filter((w) => w.status === ALERT_STATUS.FOLLOWING).length,
      referred: list.filter((w) => w.status === ALERT_STATUS.REFERRED).length,
      closed: list.filter((w) => w.status === ALERT_STATUS.CLOSED).length,
      crisis: list.filter((w) => w.riskLevel === RISK.CRISIS).length,
      high: list.filter((w) => w.riskLevel === RISK.HIGH).length,
    })
  },
}

function warningVo(w) {
  const overdueHours =
    w.status === ALERT_STATUS.PENDING ? (Date.now() - new Date(w.createTime).getTime()) / 3600000 : null
  return {
    id: w.id,
    warningNo: w.warningNo,
    userId: w.userId,
    recordId: w.recordId,
    studentNo: w.studentNo,
    realName: w.realName,
    college: w.college,
    grade: w.grade,
    className: w.className,
    riskLevel: w.riskLevel,
    status: w.status,
    triggerType: w.triggerType,
    triggerDetail: w.triggerDetail,
    createTime: w.createTime,
    updateTime: w.updateTime,
    closeTime: w.closeTime,
    // 高危 24 小时处置时限
    deadline: new Date(new Date(w.createTime).getTime() + dayMs).toISOString(),
    overdueHours: overdueHours != null && overdueHours > 24 ? Math.floor(overdueHours) : null,
  }
}

const intervention = {
  /** 干预工作台聚合 */
  'GET /intervention/workbench/{warningId}': ({ params, config }) => {
    const user = currentUser(config)
    const w = scopedWarnings(user).find((item) => String(item.id) === String(params.warningId))
    if (!w) throw new MockBizError('预警工单不存在', 404)
    const db = getDb()
    const logs = db.logs
      .filter((l) => l.warningId === w.id)
      .sort((a, b) => new Date(a.createTime) - new Date(b.createTime))

    return ok({
      warning: warningVo(w),
      logs,
      // 合法下一步由服务端给出，前端只渲染
      nextStatuses: nextStatusesOf(w),
    })
  },

  /**
   * 写干预记录并触发状态流转
   *
   * ⚠️ 曾经这里还有一个 `GET /intervention/logs/{warningId}`。它与真实后端不一致
   * （后端从来没有这个接口），而且没有任何调用点 —— 记录已经随 workbench 一起返回。
   * mock 多支持一个接口，等于把"以后有人照着 mock 写调用、上线才发现 404"埋进仓库，
   * 所以删掉而不是留着。
   */
  'POST /intervention/log': ({ body, config }) => {
    const user = currentUser(config)
    const { warningId, logType, content, target, contactTime } = body || {}
    if (!content || !content.trim()) throw new MockBizError('请填写干预记录内容')

    const db = getDb()
    const w = db.warnings.find((item) => String(item.id) === String(warningId))
    if (!w) throw new MockBizError('预警工单不存在', 404)
    if (w.status === ALERT_STATUS.CLOSED) throw new MockBizError('工单已结案，无法继续添加记录')

    const fromStatus = w.status
    let toStatus = fromStatus
    if (fromStatus === ALERT_STATUS.PENDING) toStatus = ALERT_STATUS.FOLLOWING
    else if (fromStatus === ALERT_STATUS.FOLLOWING && logType === 'REFERRAL') toStatus = ALERT_STATUS.REFERRED

    const log = {
      id: db.seq.log++,
      warningId: w.id,
      counselorId: user.id,
      counselorName: user.realName,
      logType: logType || 'TALK',
      content: content.trim(),
      target: target || null,
      contactTime: contactTime || new Date().toISOString(),
      fromStatus,
      toStatus,
      createTime: new Date().toISOString(),
    }
    db.logs.push(log)
    w.status = toStatus
    w.updateTime = log.createTime
    persist()

    return ok({ log, warning: warningVo(w) })
  },

  /** 结案归档（校验非法流转） */
  'POST /intervention/close': ({ body, config }) => {
    const user = currentUser(config)
    const { warningId, summary } = body || {}
    const db = getDb()
    const w = db.warnings.find((item) => String(item.id) === String(warningId))
    if (!w) throw new MockBizError('预警工单不存在', 404)

    // 高危/危机不允许从"待处理"直接结案，必须经过干预
    if (
      w.status === ALERT_STATUS.PENDING &&
      RISK_RANK[w.riskLevel] >= RISK_RANK[RISK.HIGH]
    ) {
      throw new MockBizError('高危工单必须先填写干预记录后才能结案，不允许直接归档')
    }
    if (w.status === ALERT_STATUS.CLOSED) throw new MockBizError('工单已结案')

    const fromStatus = w.status
    w.status = ALERT_STATUS.CLOSED
    w.closeTime = new Date().toISOString()
    w.updateTime = w.closeTime

    db.logs.push({
      id: db.seq.log++,
      warningId: w.id,
      counselorId: user.id,
      counselorName: user.realName,
      logType: 'FOLLOWUP',
      content: summary?.trim() || '情况稳定，予以结案归档。',
      target: null,
      contactTime: w.closeTime,
      fromStatus,
      toStatus: ALERT_STATUS.CLOSED,
      createTime: w.closeTime,
    })
    persist()

    return ok({ warning: warningVo(w) }, '已结案归档')
  },
}

/** 由状态机推导合法下一步 */
function nextStatusesOf(w) {
  switch (w.status) {
    case ALERT_STATUS.PENDING:
      return [ALERT_STATUS.FOLLOWING]
    case ALERT_STATUS.FOLLOWING:
      return [ALERT_STATUS.REFERRED, ALERT_STATUS.CLOSED]
    case ALERT_STATUS.REFERRED:
      return [ALERT_STATUS.CLOSED]
    default:
      return []
  }
}

/**
 * 管辖范围（college + grade）。
 *
 * ⚠️ **只从登录凭证取，永不读请求参数**。grade 为 null 表示该学院全部年级，
 * 与后端 Scope.of() 的语义一致。
 * 这是"改 URL 参数不能放宽范围"那条答辩演示的 mock 侧实现。
 */
function scopeOf(user) {
  return { college: user.college || null, grade: user.grade || null }
}

/** 账号是否落在管辖范围内 */
function inScope(scope, row) {
  if (scope.college && row.college !== scope.college) return false
  if (scope.grade && row.grade !== scope.grade) return false
  return true
}

/**
 * 收窄条件：**只在 scope 于该维度上开放时才生效**。
 * scope 已经锁定了年级时，参数里的 grade 直接被忽略——否则一个填了年级的
 * 辅导员把 URL 改成别的年级就能看别人的学生。
 */
function narrowing(scope, paramGrade) {
  return scope.grade ? null : paramGrade || null
}

/**
 * 每个学生的最近一次**会话结论**（学生名单、班级卡片、班级风险分布共用）。
 *
 * 口径逐条对齐后端的 `AssessmentService.sessionRiskLevel`：
 *
 *   1. 只认**二级及以上**的行。一级只做分流，它的行表达的是"要继续查"而不是临床结论；
 *      把一级行算进来，一个二级未见异常的学生会被记成低风险 —— 而低风险是要进
 *      辅导员工作台的，等于凭空造出一批假工单。
 *      ⚠️ 13 维体系下，**行上的 `level` 是"题包级别"而不是"这次做到哪一级"**：
 *      只做完一级的学生，他的行 level 就是 1，落在"不予采信"的那一侧是对的
 *      （一级阴性本身就是完整结论，不需要进辅导员工作台）。
 *   2. **危机不在等级里表达**。"是否出现过危机条目阳性"是独立的 `crisis` 字段
 *      （学生首页的横幅、结果页的警示、名单上的"阳性"标签都用它）。
 *      这里以前是"任一行 crisisFlag 就直接判 CRISIS"，于是同一个会话
 *      在学生首页能是 CRISIS、在结果页却是它当时存下的档位 —— 后端不会这样自相矛盾。
 *      后端拿到 CRISIS 结论的唯一途径是**三级危机题包里有过危急条目阳性**
 *      （`ScoreResult.of`：crisisHit 时 level = CRISIS），第 3 条之所以成立靠的就是这条。
 *   3. 已收口的会话直接读**当时存下的结论**（`/submit` 用的是与后端同一条公式），
 *      只有遗留的种子行（没有 session 记录）才退回按行取最重。
 *   3. 已收口的会话直接读**当时存下的结论**（`/submit` 用的是与后端同一条公式），
 *      只有遗留的种子行（没有 session 记录）才退回按行取最重。
 *
 * 逐行取最重的口径同样按 MAX(id) 定位最近一次，与 `latestSessionRows` 的
 * `orderByDesc(id)` 一致 —— 用 create_time 会在同值时分不出先后。
 */
function latestRiskOf(userId) {
  const db = getDb()
  let latest = null
  for (const r of db.records) {
    if (r.userId !== userId) continue
    if (!latest || r.id > latest.id) latest = r
  }
  if (!latest) return null

  const session = latest.sessionId ? db.sessions[latest.sessionId] : null
  if (session?.finalRiskLevel) {
    return { riskLevel: session.finalRiskLevel, createTime: latest.createTime, hasAssessment: true }
  }

  const rows = db.records.filter(
    (r) => r.userId === userId && r.sessionId && r.sessionId === latest.sessionId && r.level >= 2,
  )
  const riskLevel = (rows.length ? rows : [latest]).reduce(
    (worst, r) => (RISK_RANK[r.riskLevel] > RISK_RANK[worst] ? r.riskLevel : worst),
    RISK.NONE,
  )
  return { riskLevel, createTime: latest.createTime, hasAssessment: true }
}

/** 未结案的工单数（与学生名单上的"待处理"角标对应） */
function openAlertCount(userId) {
  return getDb().warnings.filter((w) => w.userId === userId && w.status !== ALERT_STATUS.CLOSED)
    .length
}

/**
 * 辅导员看到的学生档案 —— **逐字段对齐后端 `CounselorStudentVO`**：
 * `id / phone / realName / studentNo / college / major / grade / className /
 *  hasAssessment / latestRiskLevel / latestAssessmentTime / alertCount`。
 *
 * 列表与详情共用这一个出口（列表掩码手机号、详情给完整号码），两处的字段集
 * 因此不可能分叉。此前详情是 `{ ...target }` 把账号行整个摊开 ——
 * 那会把 `passwordHash` 一起发给前端，而后端的 VO 里根本没有这个字段。
 */
function counselorStudentVo(a, latest, { mask = true } = {}) {
  return {
    id: a.id,
    phone: mask ? maskPhone(a.phone) : a.phone,
    realName: a.realName,
    // 存量账号有学号，自助注册的为 null —— 前端按有无决定是否显示
    studentNo: a.studentNo || null,
    college: a.college,
    major: a.major || null,
    grade: a.grade,
    className: a.className,
    hasAssessment: Boolean(latest),
    latestRiskLevel: latest?.riskLevel || null,
    latestAssessmentTime: latest?.createTime || null,
    alertCount: openAlertCount(a.id),
  }
}

const counselor = {
  /**
   * 班级总览：本院（+ 本年级）的**全部班级**，含覆盖率。
   *
   * 班级清单来自**学籍库**（未注册学生的班级也必须出现），
   * 已注册/已测评计数来自**账号与记录**——这两个来源不同是刻意的，
   * 差异本身就是这张卡要展示的信息。
   */
  'GET /counselor/classes': ({ config }) => {
    const user = currentUser(config)
    const scope = scopeOf(user)
    const db = getDb()

    const groups = new Map()
    const keyOf = (c, g, n) => `${c}\u0000${g}\u0000${n}`
    const ensure = (college, grade, className) => {
      const key = keyOf(college, grade, className)
      if (!groups.has(key)) {
        groups.set(key, {
          college,
          grade,
          className,
          major: null,
          rosterCount: 0,
          registeredCount: 0,
          assessedCount: 0,
        })
      }
      return groups.get(key)
    }

    // ① 学籍：班级全集 + 学籍人数
    for (const s of scopeStudents(scope)) {
      if (s.status !== 1) continue
      const g = ensure(s.college, s.grade, s.className)
      g.rosterCount += 1
      if (!g.major) g.major = s.major
    }

    // ② 账号：已注册人数（列表为空时也保留班级，覆盖率卡片要显示"0 人已注册"）
    for (const a of studentAccounts()) {
      if (!inScope(scope, a)) continue
      if (!a.className) continue
      ensure(a.college, a.grade, a.className).registeredCount += 1
    }

    // ③ 记录：已测评人数（按人去重）
    for (const r of db.records) {
      if (!inScope(scope, r)) continue
      if (!r.className) continue
      const g = ensure(r.college, r.grade, r.className)
      if (!g.assessedUsers) g.assessedUsers = new Set()
      // 一级行只是分流动作，不当作"测过了"的凭据 → 只统计 level >= 2。
      // ⚠️ 真实后端的 countAssessedByClass 是"有任何 assessment_record 行即算"
      //    （COUNT(DISTINCT user_id)），所以"只交了 4 题就退出"的学生在那边算已测评、
      //    在 mock 里不算。演示数据里没有这种学生，两处数值一致；
      //    真要统一，改这一行即可（不是改 SQL 就是改这里，别两边都改）。
      if (r.level >= 2) g.assessedUsers.add(r.userId)
    }

    // ⚠️ 这里**只**给后端 ClassOverviewVO 里存在的七个字段。
    //    曾经多吐过 highRiskCount / mediumRiskCount（而且是按**记录行**数的，
    //    同一名学生测两次会数成两个人）—— 后端 VO 里没有这两个字段，
    //    前端也没有任何一处读它们，属于"mock 独有"的假字段，一并删掉。
    //    班级卡片上的风险计数若要真做，应当在后端按**每名学生最近一次会话结论**
    //    聚合（与 latestRiskOf 同一口径），不是把记录行数当人数。
    const list = [...groups.values()].map((g) => ({
      college: g.college,
      grade: g.grade,
      className: g.className,
      major: g.major,
      rosterCount: g.rosterCount,
      registeredCount: g.registeredCount,
      assessedCount: g.assessedUsers ? g.assessedUsers.size : 0,
    }))

    list.sort(
      (a, b) =>
        a.college.localeCompare(b.college, 'zh') ||
        b.grade.localeCompare(a.grade) ||
        a.className.localeCompare(b.className, 'zh'),
    )
    return ok(list)
  },

  /**
   * 学生名单：**只列已注册账号**，不列学籍。
   *
   * 自助注册的学生没有学号，无法与学籍行一一对应，硬列学籍会堆出一批
   * 匹配不上的孤儿行。覆盖率（学籍 N / 已注册 M / 已测评 K）在班级总览表达。
   */
  'GET /counselor/students': ({ config, params }) => {
    const user = currentUser(config)
    const scope = scopeOf(user)

    let list = studentAccounts().filter((a) => inScope(scope, a))

    // className 是"从班级总览点进来"的收窄条件；grade 只在 scope 未锁定年龄时生效
    if (params?.className) list = list.filter((a) => a.className === params.className)
    const grade = narrowing(scope, params?.grade)
    if (grade) list = list.filter((a) => a.grade === grade)
    list = searchAccounts(list, params?.keyword)

    // 列表里手机号**掩码**（服务端脱敏）；完整号码在详情接口里给
    const records = list.map((a) => counselorStudentVo(a, latestRiskOf(a.id)))

    const page = Number(params?.page || 1)
    const size = Number(params?.size || 10)
    const start = (page - 1) * size
    return ok({ total: records.length, records: records.slice(start, start + size), page, size })
  },

  /**
   * 学生档案：范围复核用 **404 而不是 403** ——
   * 403 会泄露"这个 id 存在但不在你范围内"，404 对越权与不存在给同一个回答。
   * 同时复核 college 与 grade 两个维度（早先只比了 college）。
   */
  'GET /counselor/students/{userId}/records': ({ params, config }) => {
    const user = currentUser(config)
    const scope = scopeOf(user)
    const target = studentAccounts().find((a) => String(a.id) === String(params.userId))
    if (!target || !inScope(scope, target)) throw new MockBizError('学生不存在', 404)

    const db = getDb()
    const list = db.records
      .filter((r) => r.userId === target.id)
      .sort((a, b) => b.id - a.id)

    const latest = latestRiskOf(target.id)
    return ok({
      // 详情给**完整**手机号：辅导员要联系高危学生时用得上。
      // 徽标用的是 latestRiskLevel 这个**会话级**结论，不是 records[0].riskLevel（那是行级的）
      student: counselorStudentVo(target, latest, { mask: false }),
      records: list,
    })
  },
}

// ─────────────────────────── 数据大屏 ───────────────────────────

const stats = {
  'GET /stats/overview': ({ config }) => {
    const user = currentUser(config)
    const list = scopedWarnings(user)
    const students = scopeStudents({ college: user.college, grade: user.grade })
    return ok({
      studentTotal: students.length,
      warningTotal: list.length,
      crisisTotal: list.filter((w) => w.riskLevel === RISK.CRISIS).length,
      highTotal: list.filter((w) => w.riskLevel === RISK.HIGH).length,
      closedTotal: list.filter((w) => w.status === ALERT_STATUS.CLOSED).length,
    })
  },

  /** 学院预警占比（饼图） */
  'GET /stats/college-distribution': ({ config, params }) => {
    const user = currentUser(config)
    // 下钻：传入 college 则收窄到该学院的年级分布
    let list = scopedWarnings(user)
    if (params?.college) list = list.filter((w) => w.college === params.college)

    const keyOf = (w) => params?.college ? w.grade : w.college
    const grouped = new Map()
    for (const w of list) {
      const key = keyOf(w)
      grouped.set(key, (grouped.get(key) || 0) + 1)
    }
    return ok(
      [...grouped.entries()]
        .map(([name, value]) => ({ name, value }))
        .sort((a, b) => b.value - a.value),
    )
  },

  /** 年级心理趋势（折线，近 12 个月） */
  'GET /stats/grade-trend': ({ config, params }) => {
    const user = currentUser(config)
    let list = scopedWarnings(user)
    if (params?.college) list = list.filter((w) => w.college === params.college)

    const grades = [...new Set(list.map((w) => w.grade))].sort()
    const months = []
    for (let i = 11; i >= 0; i -= 1) {
      const d = new Date()
      d.setMonth(d.getMonth() - i)
      months.push(`${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`)
    }

    return ok({
      months,
      series: grades.map((grade) => ({
        grade,
        data: months.map(
          (m) => list.filter((w) => w.grade === grade && w.createTime.slice(0, 7) === m).length,
        ),
      })),
    })
  },

  /** 风险等级分布 */
  'GET /stats/risk-pie': ({ config, params }) => {
    const user = currentUser(config)
    let list = scopedWarnings(user)
    if (params?.college) list = list.filter((w) => w.college === params.college)
    if (params?.grade) list = list.filter((w) => w.grade === params.grade)
    return ok(
      [RISK.CRISIS, RISK.HIGH, RISK.MEDIUM, RISK.LOW]
        .map((level) => ({ name: level, value: list.filter((w) => w.riskLevel === level).length }))
        .filter((item) => item.value > 0),
    )
  },

  /** 问题标签排行（柱状） */
  'GET /stats/tag-ranking': ({ config, params }) => {
    const user = currentUser(config)
    const db = getDb()
    let records = db.records
    if (user.college) records = records.filter((r) => r.college === user.college)
    if (params?.college) records = records.filter((r) => r.college === params.college)
    if (params?.grade) records = records.filter((r) => r.grade === params.grade)

    const grouped = new Map()
    for (const r of records) {
      if (!r.mainTag) continue
      grouped.set(r.mainTag, (grouped.get(r.mainTag) || 0) + 1)
    }
    const list = [...grouped.entries()]
      .map(([name, value]) => ({ name, value }))
      .sort((a, b) => b.value - a.value)

    // 没有真实标签数据时给一组演示值，保证大屏不空
    if (list.length === 0) {
      return ok([
        { name: '就业', value: 42 },
        { name: '焦虑', value: 35 },
        { name: '抑郁', value: 28 },
        { name: '适应', value: 21 },
        { name: '睡眠', value: 14 },
      ])
    }
    return ok(list)
  },

  /**
   * 13 维度排行（优化11）。
   *
   * 与真实后端保持同一个契约：**永远返回全部 13 个维度**（0 人的也在，按人数降序），
   * 前端自己取前 5。演示数据也保持 13 根柱子 —— 否则开发时看不到"补 0"这条分支。
   */
  'GET /stats/dimension-ranking': ({ config, params }) => {
    const user = currentUser(config)
    const db = getDb()
    let records = db.records
    if (user.college) records = records.filter((r) => r.college === user.college)
    if (params?.college) records = records.filter((r) => r.college === params.college)
    if (params?.grade) records = records.filter((r) => r.grade === params.grade)

    const grouped = new Map(DIMENSION_ORDER.map((label) => [label, 0]))
    for (const r of records) {
      let dims = r.dimensionScores
      if (typeof dims === 'string') {
        try { dims = JSON.parse(dims) } catch { continue }
      }
      if (!dims || typeof dims !== 'object') continue
      for (const [raw, value] of Object.entries(dims)) {
        // 老数据里"正念・觉察"与"正念/觉察"两种写法都有，去分隔符再对上标准维度
        const loose = (s) => String(s).replace(/[・/\\-\\s]/g, '')
        const key = DIMENSION_ORDER.find((label) => loose(label) === loose(raw))
        if (!key) continue
        if (Number(value) >= 40) grouped.set(key, (grouped.get(key) || 0) + 1)
      }
    }
    const list = [...grouped.entries()]
      .map(([name, value]) => ({ name, value }))
      .sort((a, b) => b.value - a.value)

    // 一条可统计的都没有时给演示值，保证仪表盘不空；仍然保持 13 根柱子
    if (list.every((d) => d.value === 0)) {
      const demo = { 焦虑: 35, 抑郁: 28, 就业: 24, 适应: 21, 孤独感: 18, 自卑: 14, 压力: 12 }
      return ok(DIMENSION_ORDER.map((name) => ({ name, value: demo[name] ?? 0 })).sort((a, b) => b.value - a.value))
    }
    return ok(list)
  },
}

// ─────────────────────────── AI 树洞 ───────────────────────────
//
// mock 没有模型，只能返回固定文案 —— 这里刻意**不假装**有模型：
// status 如实报告 enabled:false（真实后端接 DeepSeek 后才是 true），
// chat 返回一段写死的陪伴文案 + 危机词命中时的固定求助文案，
// 让 UI 在无后端时也能完整走一遍交互。字段形状与后端 AiService 完全一致。

const AI_CRISIS_WORDS = ['自杀', '自残', '割腕', '跳楼', '不想活', '活不下去', '结束生命', '想死', '轻生', '了断']

const ai = {
  'GET /ai/status': () =>
    ok({
      enabled: false,
      provider: 'DeepSeek',
      model: 'deepseek-chat',
      msg: '当前为离线演示模式，未连接真实模型；接入后端后即可进行共情陪伴对话。',
    }),
  'POST /ai/chat': ({ body }) => {
    const message = body?.message ?? ''
    const crisis = AI_CRISIS_WORDS.some((w) => message.includes(w))
    if (crisis) {
      return ok({
        reply:
          '我听见了，你现在一定很不好受。请先不要一个人待着：拨打全国心理援助热线 12356，或联系你所在学院的值班辅导员。你此刻不是一个人。',
        crisis: true,
      })
    }
    return ok({
      reply: '（离线演示）我在听。接入真实后端后，这里会由 DeepSeek 接住你的情绪；现在先去找身边信任的人说说话，也欢迎去「心理测评」页完成一次筛查。',
      crisis: false,
    })
  },
}

// ─────────────────────────── 其他 ───────────────────────────

const misc = {
  /** 重置演示数据（答辩前恢复初始状态用） */
  'POST /mock/reset': () => {
    resetDb()
    return ok(null, '演示数据已重置')
  },
  'GET /mock/meta': () => {
    const db = getDb()
    return ok({ records: db.records.length, warnings: db.warnings.length, logs: db.logs.length })
  },
}

/** 全部业务处理器 */
export const handlers = {
  ...auth,
  ...scale,
  ...assessment,
  ...student,
  ...alert,
  ...intervention,
  ...counselor,
  ...stats,
  ...ai,
  ...misc,
}
