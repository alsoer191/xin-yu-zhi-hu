/**
 * Mock 运行时数据库。
 *
 * 用 localStorage 持久化，保证刷新页面后测评记录、预警工单、干预记录都还在——
 * 否则"测完个人主页响应式更新""干预状态实时流转"这两条需求在 mock 模式下无法验收。
 *
 * 结构对齐后端表：
 *   records  → assessment_record（一行 = 一次会话 × 一个题包）
 *   warnings → warning_record
 *   logs     → intervention_log
 *   sessions → 后端没有这张表，会话状态就是 assessment_record 里的 session_no；
 *              mock 需要记住"这一级交过没有"，所以单独存一份
 */

import { PAPER, RISK, DIMENSION, DIMENSION_ORDER, POSITIVE_DIMENSIONS } from '@/utils/constants'
import { LEVEL_BANKS, LEVEL_QUESTION_COUNT, QUESTIONS_PER_PAPER } from '@/utils/scoring'
import {
  DEMO_ACCOUNTS,
  DEMO_COUNSELORS,
  buildRegisteredStudents,
  findStudentInfo,
} from './data/students'
import { seededRandom, hashSeed } from './data/colleges'

/**
 * v2 → v3：量表体系从 7 张 PHQ/GAD/SDS 换成 13 维题包，行数、编码、维度字段全变了。
 * 旧库里的行在新代码下既算不出维度也拼不出题包，只能整库重建。
 */
const STORAGE_KEY = 'xinyu_mock_db_v3'

/**
 * mock 用的"密码摘要"。
 *
 * ⚠️ base64 **不是**哈希，它只是让 localStorage 里不出现肉眼可见的明文密码。
 * 真实后端是 BCrypt；这里唯一的要求是"同一个密码每次得到同一个值，
 * 不同密码得到不同的值"——原来那套 `mock${password.length}` 不满足第二条，
 * 会让"密码打错了也能登进去"看起来像个 bug。
 */
export function mockHash(password) {
  return `mockb64:${btoa(unescape(encodeURIComponent(String(password))))}`
}

/**
 * 题包编码 → scale_info.id。
 *
 * 与 `sql/mysql/20b_dimension_bank.sql` 逐行对齐：
 * 一级 L1-A..F = 1..6、二级 L2-A..G = 7..13、三级 L3-A..H = 14..21；
 * 防伪题包刻意排在 900+ 段（SENSE = 900+级别、CONS = 950+级别），
 * 不占用计分包的号段 —— 早期"按顺序推 id"的写法会把防伪包挤进 22..27，
 * 与后端的固定编号错位。
 *
 * 这里刻意写成显式表而不是推导算式：数字本身不重要，
 * **与 SQL 文件一致**才重要（后端 scale_question.id = scaleId*1000+题号）。
 */
export const SCALE_ID = {
  [PAPER.L1_A]: 1,
  [PAPER.L1_B]: 2,
  [PAPER.L1_C]: 3,
  [PAPER.L1_D]: 4,
  [PAPER.L1_E]: 5,
  [PAPER.L1_F]: 6,
  [PAPER.L2_A]: 7,
  [PAPER.L2_B]: 8,
  [PAPER.L2_C]: 9,
  [PAPER.L2_D]: 10,
  [PAPER.L2_E]: 11,
  [PAPER.L2_F]: 12,
  [PAPER.L2_G]: 13,
  [PAPER.L3_A]: 14,
  [PAPER.L3_B]: 15,
  [PAPER.L3_C]: 16,
  [PAPER.L3_D]: 17,
  [PAPER.L3_E]: 18,
  [PAPER.L3_F]: 19,
  [PAPER.L3_G]: 20,
  [PAPER.L3_H]: 21,
  'L1-SENSE-常识': 901,
  'L1-CONS-同源': 951,
  'L2-SENSE-常识': 902,
  'L2-CONS-同源': 952,
  'L3-SENSE-常识': 903,
  'L3-CONS-同源': 953,
}

/** scale_info.id → 题包编码 */
export const SCALE_CODE_BY_ID = Object.fromEntries(
  Object.entries(SCALE_ID).map(([code, id]) => [id, code]),
)

/** 生成记录业务号 */
export function nextRecordNo(prefix = 'AR') {
  const d = new Date()
  const stamp = `${d.getFullYear()}${String(d.getMonth() + 1).padStart(2, '0')}${String(d.getDate()).padStart(2, '0')}`
  return `${prefix}${stamp}${String(Math.floor(Math.random() * 100000)).padStart(5, '0')}`
}

/** 空库骨架 */
function emptyDb() {
  return {
    // user 从 400000 起：避开演示学生 100000/100001 与预置辅导员 9001/9002，
    // 也避开种子账号的 300000 段
    seq: { record: 1, warning: 1, log: 1, session: 1, user: 400000 },
    records: [],
    warnings: [],
    logs: [],
    /** sessionId → { level, finished, crisis, finalRiskLevel, mainTag, resultsByLevel } */
    sessions: {},
    /** 用户在后端"注册"出来的账号（mock 模式下需要自己记） */
    registered: [],
  }
}

// ────────────────────── 演示剧本：按 13 维的"困扰度"造分 ──────────────────────

/**
 * 一次会话的剧本：`trouble` 是各维度的困扰度（0~100），
 * 不是原始分 —— 原始分由 `rawFor` 按维度正负折算，这样剧本里写的数字
 * 与报告页显示的困扰度是同一个量纲，改剧本时不用心算反向。
 */
const STUDENT_B_PLAN = [
  { monthsAgo: 9, trouble: { 抑郁: 18, 焦虑: 20, 压力: 22, 自卑: 20, 情绪稳定性: 25, 自我效能感: 20, 孤独感: 22, 乐观性: 20, 适应: 18, 危机评定: 10 }, crisis: false },
  { monthsAgo: 6, trouble: { 抑郁: 35, 焦虑: 38, 压力: 40, 自卑: 38, 情绪稳定性: 45, 自我效能感: 40, 孤独感: 40, 乐观性: 35, 适应: 32, 危机评定: 18 }, crisis: false },
  { monthsAgo: 3, trouble: { 抑郁: 58, 焦虑: 57, 压力: 60, 自卑: 58, 情绪稳定性: 66, 自我效能感: 62, 孤独感: 60, 乐观性: 52, 适应: 50, 危机评定: 30 }, crisis: false },
  {
    monthsAgo: 0,
    trouble: { 抑郁: 74, 焦虑: 72, 压力: 70, 自卑: 78, 情绪稳定性: 82, 自我效能感: 78, 孤独感: 72, 乐观性: 74, 适应: 68, 危机评定: 88 },
    crisis: true,
  },
]

/** 困扰度 → 该维度的原始百分比（正向维度翻回来） */
function percentFor(dimension, trouble) {
  const t = Math.max(0, Math.min(100, Number(trouble) || 0))
  return POSITIVE_DIMENSIONS.includes(dimension) ? 100 - t : t
}

/** 某维度在某级的原始分（按该级题包承担的题数算满分） */
function rawFor(dimension, level, trouble, jitter = 0) {
  const percent = Math.max(0, Math.min(100, percentFor(dimension, trouble) + jitter))
  const fullMark = QUESTIONS_PER_PAPER * 3
  return Math.round((percent / 100) * fullMark)
}

/**
 * 该维度在这一级是否达到了"要进下一级"的程度。
 * 与后端同一口径：一级看"任一维 ≥ 明显困扰（>55）或危机"，二级看"任一维 ≥ 需要关注（>70）或危机"。
 */
function levelPositiveAt(trouble, dimension, level) {
  const t = Number(trouble?.[dimension]) || 0
  return level === 1 ? t > 55 : t > 70
}

/** 该维度在该级由哪个题包承担（null 表示这一级不测它） */
function bankOf(dimension, level) {
  const code = (LEVEL_BANKS[level] || []).find((c) => BANKS_OF_DIM[dimension]?.includes(c))
  return code || null
}

/** 维度 → 覆盖它的题包（从 constants 的 PAPER 反查，避免再抄一份关系表） */
const BANKS_OF_DIM = {
  [DIMENSION.DEPRESSION]: [PAPER.L1_A, PAPER.L2_A, PAPER.L3_A],
  [DIMENSION.ANXIETY]: [PAPER.L1_B, PAPER.L2_B, PAPER.L3_B],
  [DIMENSION.STRESS]: [PAPER.L2_B, PAPER.L3_B],
  [DIMENSION.INFERIORITY]: [PAPER.L1_C, PAPER.L2_C, PAPER.L3_C],
  [DIMENSION.EMOTION_STABILITY]: [PAPER.L1_E, PAPER.L2_E, PAPER.L3_H],
  [DIMENSION.SELF_EFFICACY]: [PAPER.L1_D, PAPER.L2_D, PAPER.L3_D],
  [DIMENSION.LONELINESS]: [PAPER.L1_C, PAPER.L2_C, PAPER.L3_C],
  [DIMENSION.MINDFULNESS]: [PAPER.L1_E, PAPER.L2_D, PAPER.L3_D],
  [DIMENSION.OPTIMISM]: [PAPER.L1_D, PAPER.L2_E, PAPER.L3_E],
  [DIMENSION.IMPULSIVITY]: [PAPER.L2_E, PAPER.L3_E],
  [DIMENSION.CRISIS]: [PAPER.L1_F, PAPER.L2_G, PAPER.L3_G],
  [DIMENSION.ADAPTATION]: [PAPER.L1_F, PAPER.L2_F, PAPER.L3_F],
  [DIMENSION.EMPLOYMENT]: [PAPER.L2_F, PAPER.L3_F],
}

/** 给一次会话生成「级别 → 题包结果数组」 */
function planLevels(trouble, crisis) {
  const levels = {}
  const jitterOf = seededRandom(hashSeed(`session-${JSON.stringify(trouble)}`))

  const build = (level, codes) =>
    codes.map((code) => {
      const dims = Object.keys(BANKS_OF_DIM).filter((d) => BANKS_OF_DIM[d][level - 1] === code)
      const dimScores = {}
      let crisisHit = false
      dims.forEach((d) => {
        const score = rawFor(d, level, trouble[d] ?? 0, Math.round((jitterOf() - 0.5) * 4))
        dimScores[d] = score
        if (d === DIMENSION.CRISIS && crisis) crisisHit = true
      })
      if (crisisHit) {
        // 危急条目阳性：该维度按满分记（"想过并有计划"）
        dimScores[DIMENSION.CRISIS] = QUESTIONS_PER_PAPER * 3
      }
      const rawScore = Object.values(dimScores).reduce((a, b) => a + b, 0)
      return {
        paperCode: code,
        paperName: code,
        rawScore,
        standardScore: rawScore,
        score: rawScore,
        questionCount: QUESTIONS_PER_PAPER,
        level: crisis ? RISK.CRISIS : RISK.NONE,
        crisisHit,
        // 反向题数：与 mock 题库骨架的编排一致（每个题包 2 道反向表述）
        reverseCount: 2,
        dimensionScores: dimScores,
      }
    })

  levels[1] = build(1, LEVEL_BANKS[1])
  const need2 = crisis || DIMENSION_ORDER.some((d) => levelPositiveAt(trouble, d, 1))
  if (need2) {
    levels[2] = build(2, LEVEL_BANKS[2])
    const need3 = crisis || DIMENSION_ORDER.some((d) => levelPositiveAt(trouble, d, 2))
    if (need3) levels[3] = build(3, LEVEL_BANKS[3])
  }
  return levels
}

/** 会话级结论（与后端 sessionRiskLevel 同口径：危机优先，否则取最差维度） */
function sessionLevelOf(resultsByLevel, crisis) {
  if (crisis) return RISK.CRISIS
  const rank = { NONE: 0, LOW: 1, MEDIUM: 2, HIGH: 3, CRISIS: 4 }
  let worst = RISK.NONE
  for (const results of Object.values(resultsByLevel)) {
    for (const r of results) {
      // 题包行里存的是各维度**原始分**，先折成本题包的原始百分比，
      // 再按维度正负翻成困扰度（与 utils/scoring.js 的 troublePercent 同一算法）
      for (const [dim, raw] of Object.entries(r.dimensionScores || {})) {
        const percent = QUESTIONS_PER_PAPER * 3 > 0 ? Math.round((raw * 100) / (QUESTIONS_PER_PAPER * 3)) : 0
        const trouble = POSITIVE_DIMENSIONS.includes(dim) ? 100 - percent : percent
        const lv = trouble > 70 ? RISK.HIGH : trouble > 55 ? RISK.MEDIUM : trouble > 40 ? RISK.LOW : RISK.NONE
        if (rank[lv] > rank[worst]) worst = lv
      }
    }
  }
  return worst
}

/**
 * 造演示数据。
 *
 * 核心是让「计算机学院 2023 级（大四）」这条线有故事：
 *   - 账号 B（李婷）有 4 次历史测评，各维度困扰度逐次升高，最后一次检出危机条目阳性
 *   - 对应生成一条 CRISIS 预警工单，供辅导员端演示干预闭环
 *   - 再撒一批不同等级的预警，让看板有内容、能筛选、能看分布
 */
function seedDb() {
  const db = emptyDb()
  const userB = DEMO_ACCOUNTS.studentB
  const counselor = DEMO_COUNSELORS[0]

  STUDENT_B_PLAN.forEach((step, idx) => {
    const createTime = monthsAgoToIso(step.monthsAgo)
    const isLatest = idx === STUDENT_B_PLAN.length - 1
    const sessionId = `SB${idx + 1}`
    const levels = planLevels(step.trouble, step.crisis)
    const finalRiskLevel = step.crisis ? RISK.CRISIS : sessionLevelOf(levels, false)
    const mainTag = step.crisis ? '危机' : finalRiskLevel === RISK.NONE ? '适应' : '抑郁'

    db.sessions[sessionId] = {
      id: sessionId,
      userId: 100001, // DEMO_ACCOUNTS.studentB 的固定 id
      username: userB.username,
      level: Math.max(...Object.keys(levels).map(Number)),
      finished: true,
      crisis: step.crisis,
      crisisReason: step.crisis
        ? '三级危机评估 第 10 题阳性（自伤/自杀意念条目），已触发危机响应'
        : null,
      resultsByLevel: levels,
      finalRiskLevel,
      mainTag,
      createTime,
    }

    let firstRecordId = null
    Object.entries(levels).forEach(([level, results]) => {
      results.forEach((r) => {
        const id = db.seq.record++
        if (firstRecordId == null) firstRecordId = id
        db.records.push({
          id,
          userId: 100001,
          studentNo: userB.username,
          realName: userB.realName,
          college: userB.college,
          grade: userB.grade,
          className: userB.className,
          scaleId: SCALE_ID[r.paperCode],
          scaleCode: r.paperCode,
          totalScore: r.rawScore,
          standardScore: r.standardScore,
          // 行级等级取会话结论：mock 不再逐行复算 13 维（后端才是判定方）
          riskLevel: finalRiskLevel,
          crisisFlag: Boolean(r.crisisHit),
          mainTag,
          // 行上的 level 与题包级别一一对应（不是"这场会话做到哪一级"）
          level: Number(level),
          dimensionScores: r.dimensionScores,
          sessionId,
          createTime,
        })
      })
    })

    // 最后一次测评触发高危工单
    if (isLatest) {
      const warningId = db.seq.warning++
      db.warnings.push({
        id: warningId,
        warningNo: nextWarningNo(warningId),
        userId: 100001,
        recordId: firstRecordId,
        studentNo: userB.username,
        realName: userB.realName,
        college: userB.college,
        grade: userB.grade,
        className: userB.className,
        riskLevel: RISK.CRISIS,
        status: 'pending',
        triggerType: 'CRISIS_INTERVIEW',
        triggerDetail: '三级危机评估检出危急条目阳性，建议 24 小时内面对面访谈',
        handlerId: counselor.id,
        createTime,
        updateTime: createTime,
        closeTime: null,
      })
    }
  })

  // ── 撒一批预警，让看板有内容、能筛选、能看分布 ──────────────────────
  const rand = seededRandom(hashSeed('warning-seed-2026'))
  const riskPool = [
    { level: RISK.CRISIS, weight: 5, status: 'pending' },
    { level: RISK.HIGH, weight: 10, status: 'pending' },
    { level: RISK.MEDIUM, weight: 15, status: 'following' },
    { level: RISK.LOW, weight: 20, status: 'closed' },
  ]
  const pool = riskPool.flatMap((r) => Array.from({ length: r.weight }, () => r))

  const scopes = [
    { college: '计算机学院', grade: '2023' },
    { college: '计算机学院', grade: '2024' },
    { college: '文学院', grade: '2023' },
    { college: '数学科学学院', grade: '2025' },
    { college: '外国语学院', grade: '2024' },
  ]

  for (let i = 0; i < 26; i += 1) {
    const scope = scopes[Math.floor(rand() * scopes.length)]
    const picked = pool[Math.floor(rand() * pool.length)]
    const id = db.seq.warning++
    const daysAgo = Math.floor(rand() * 45)
    const createTime = daysAgoToIso(daysAgo)
    const seq = String(i + 1).padStart(3, '0')

    db.warnings.push({
      id,
      warningNo: nextWarningNo(id),
      userId: 200000 + i,
      recordId: 500000 + i,
      studentNo: `${scope.grade}09${String(i + 1).padStart(4, '0')}`,
      realName: mockName(rand),
      college: scope.college,
      grade: scope.grade,
      className: `${scope.college.slice(0, 2)}${scope.grade.slice(2)}${seq}班`,
      riskLevel: picked.level,
      status: picked.status,
      triggerType: picked.level === RISK.CRISIS ? 'CRISIS_INTERVIEW' : 'SCORE_THRESHOLD',
      triggerDetail:
        picked.level === RISK.CRISIS
          ? '三级危机评估检出危急条目阳性'
          : '多个维度超过关注阈值，建议安排一次面谈',
      handlerId: counselor.id,
      createTime,
      updateTime: createTime,
      closeTime: picked.status === 'closed' ? createTime : null,
    })
  }

  // 已结案的工单补一条干预记录，让时间轴有内容
  db.warnings
    .filter((w) => w.status === 'closed')
    .slice(0, 6)
    .forEach((w) => {
      db.logs.push({
        id: db.seq.log++,
        warningId: w.id,
        counselorId: counselor.id,
        counselorName: counselor.realName,
        logType: 'TALK',
        content: '已约谈学生，情绪状态较前期有所缓解，约定两周后回访。',
        target: null,
        contactTime: w.createTime,
        fromStatus: 'pending',
        toStatus: 'following',
        createTime: w.createTime,
      })
      db.logs.push({
        id: db.seq.log++,
        warningId: w.id,
        counselorId: counselor.id,
        counselorName: counselor.realName,
        logType: 'FOLLOWUP',
        content: '回访确认状态稳定，未见新的风险信号，予以结案归档。',
        target: null,
        contactTime: w.createTime,
        fromStatus: 'following',
        toStatus: 'closed',
        createTime: w.updateTime,
      })
    })

  // ── 自助注册的学生账号（登录标识是手机号）──────────────────────────
  // 学生名单现在从**账号**取，所以必须有一批账号能让辅导员的名单、
  // 班级下钻、筛选、分页在 mock 下有内容。见 data/students.js 的说明。
  const accounts = buildRegisteredStudents().map((a) => ({
    ...a,
    passwordHash: mockHash(a.mockPassword),
    mockPassword: undefined,
  }))
  db.registered.push(...accounts)

  // 让前 3 个账号各有一条已完成的一级记录：否则班级卡片上"已测评 K"恒为 0，
  // 覆盖率这条演示路径就走不通（记录按 userId 归属，与后端 assessment_record 一致）。
  // 这三条刻意只做一级 —— 一级阴性本身就是完整结论，不需要凑二级。
  accounts.slice(0, 3).forEach((a, i) => {
    const createTime = daysAgoToIso(20 + i * 5)
    const trouble = { 抑郁: 25 + i * 8, 焦虑: 22 + i * 6, 压力: 30, 情绪稳定性: 28 + i * 5 }
    const results = LEVEL_BANKS[1].map((code) => {
      const dims = Object.keys(BANKS_OF_DIM).filter((d) => BANKS_OF_DIM[d][0] === code)
      const dimScores = {}
      dims.forEach((d) => {
        dimScores[d] = rawFor(d, 1, trouble[d] ?? 20)
      })
      const rawScore = Object.values(dimScores).reduce((x, y) => x + y, 0)
      return {
        paperCode: code,
        paperName: code,
        rawScore,
        standardScore: rawScore,
        score: rawScore,
        questionCount: QUESTIONS_PER_PAPER,
        level: i === 2 ? RISK.LOW : RISK.NONE,
        crisisHit: false,
        reverseCount: 2,
        dimensionScores: dimScores,
      }
    })
    const risk = i === 2 ? RISK.LOW : RISK.NONE
    db.sessions[`SEED-${a.id}`] = {
      id: `SEED-${a.id}`,
      userId: a.id,
      username: a.username,
      level: 1,
      finished: true,
      crisis: false,
      resultsByLevel: { 1: results },
      finalRiskLevel: risk,
      mainTag: '适应',
      createTime,
    }
    results.forEach((r) => {
      db.records.push({
        id: db.seq.record++,
        userId: a.id,
        studentNo: null,
        realName: a.realName,
        college: a.college,
        grade: a.grade,
        className: a.className,
        scaleId: SCALE_ID[r.paperCode],
        scaleCode: r.paperCode,
        totalScore: r.rawScore,
        standardScore: r.standardScore,
        riskLevel: risk,
        crisisFlag: false,
        mainTag: '适应',
        level: 1,
        dimensionScores: r.dimensionScores,
        sessionId: `SEED-${a.id}`,
        createTime,
      })
    })
  })

  // 账号 A（大一新生）刻意不造任何记录 → 首页走空状态（图表位显示「还未测试哦！」）
  return db
}

/** 一级题量自检：剧本依赖 LEVEL_QUESTION_COUNT 与题包数一致 */
export const SCORED_TOTAL = LEVEL_QUESTION_COUNT

function mockName(rand) {
  const surnames = ['王', '李', '张', '刘', '陈', '杨', '赵', '周', '吴', '徐']
  const given = ['明', '婷', '浩', '雨欣', '子轩', '思远', '嘉怡', '宇轩', '梦琪', '俊杰']
  return `${surnames[Math.floor(rand() * surnames.length)]}${given[Math.floor(rand() * given.length)]}`
}

function nextWarningNo(id) {
  const d = new Date()
  return `RA${d.getFullYear()}${String(id).padStart(6, '0')}`
}

function monthsAgoToIso(months) {
  const d = new Date()
  d.setMonth(d.getMonth() - months)
  return d.toISOString()
}

function daysAgoToIso(days) {
  const d = new Date()
  d.setDate(d.getDate() - days)
  return d.toISOString()
}

// ────────────────────────────── 读写 ──────────────────────────────

let cache = null

/** 读取数据库（首次访问时播种） */
export function getDb() {
  if (cache) return cache
  try {
    const raw = localStorage.getItem(STORAGE_KEY)
    if (raw) {
      cache = JSON.parse(raw)
      return cache
    }
  } catch {
    // 解析失败则重新播种，不让脏数据卡死演示
  }
  cache = seedDb()
  persist()
  return cache
}

/** 落盘 */
export function persist() {
  if (!cache) return
  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(cache))
  } catch {
    // 超配额时忽略：mock 数据丢了不影响演示流程
  }
}

/** 重置为初始演示数据 */
export function resetDb() {
  cache = seedDb()
  persist()
  return cache
}

/** 学生 id 常量（与 students.js 中演示账号一致） */
export const USER_ID = {
  studentA: 100000,
  studentB: 100001,
  counselor01: 9001,
  counselor02: 9002,
}

/** 由 username 解析出学生档案快照（用于写入记录时冗余学院/年级） */
export function profileOf(username) {
  const info = findStudentInfo(username)
  if (!info) return null
  return {
    userId: info.studentNo === DEMO_ACCOUNTS.studentB.username ? USER_ID.studentB : info.id,
    studentNo: info.studentNo,
    realName: info.realName,
    college: info.college,
    grade: info.grade,
    className: info.className,
  }
}