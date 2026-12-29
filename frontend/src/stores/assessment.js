import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import * as assessmentApi from '@/api/assessment'

/**
 * 三级筛查答题状态机。
 *
 * ── 为什么是「单路由 + 单宿主组件 + Pinia 状态机」而不是三级三个路由 ──
 * 1. 跳路由会卸载重建组件，答题进度、滚动位置、选中动画全丢；
 * 2. level2/3 的题目由服务端下发，跳路由得把 sessionId+level 塞进 query，
 *    用户按后退键会回到已作废的 level1；
 * 3. 升级是一次「事件」，需要的是过渡动效与文案，不是一次页面切换。
 *
 * 唯一例外：结果页独立成路由（可回看、可分享），答题完成时用 router.replace 跳过去，
 * 防止后退键退回答题态。
 *
 * ── 前端的职责边界 ──
 * 本 store **不做任何升级/危机判定**，只把答案 POST 上去照指令执行。
 * 判定规则只有一份：utils/scoring.js（前端）与后端 ScoringEngine，两侧结果必须逐字段相等。
 */

const PHASE = {
  IDLE: 'idle',
  BOOT: 'boot',
  DOING: 'doing',
  SUBMITTING: 'submitting',
  ANALYZING: 'analyzing',
  ESCALATING: 'escalating',
  RESULT: 'result',
  /** 本级效度判定未通过：这一轮作废，只重测本级 */
  INVALID: 'invalid',
  ERROR: 'error',
}

/** 「智能分析中」的最短展示时长：后端更快也不闪屏，后端更慢则等后端 */
const MIN_ANALYZING_MS = 1000
/** 升级过渡时长，用于渲染「正在加载二级筛查」的仪式感 */
const ESCALATE_MS = 1500

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms))

export const useAssessmentStore = defineStore('assessment', () => {
  const phase = ref(PHASE.IDLE)
  const level = ref(1)
  const sessionId = ref('')
  const queue = ref([])
  const index = ref(0)
  /** 答题：`${scaleId}:${questionNo}` → 原始分值 */
  const answers = ref({})

  const crisis = ref(false)
  const crisisReason = ref('')
  const interimScores = ref({})
  const finalResult = ref(null)
  const errorMessage = ref('')
  /** 本轮作废的原因（友好文案）与判定码，只在 PHASE.INVALID 时有值 */
  const invalidReason = ref('')
  const validityCode = ref('')
  /**
   * 本轮开始作答的时间戳（毫秒）。
   *
   * 上报给服务端做时长闸门。⚠️ 它当然可以被客户端篡改，后端的注释里也写明
   * "客户端上报不可信、只作闸门"——真正的防线是常识题、同源题与选项占比三条，
   * 时长只负责拦住"1 分钟刷完 66 题"这种最粗糙的情形。这里上报只是为了
   * 让学生不必为系统故障背锅（后端拿不到时长时会跳过时长判定）。
   */
  const startedAt = ref(0)
  /**
   * 本轮卷面是怎么选出来的（可读的策略说明）。
   *
   * `{headline, reasons[], swapped, totalQuestions, antiCheatSet, personalized}`
   * 选题本身是服务端的确定性算法，这个对象只是把决策翻成人话 ——
   * 学生看到"60 题"时能知道"为什么这轮多问了焦虑"。
   * 旧后端不带这个字段时为 null，页面自动不显示。
   */
  const strategy = ref(null)

  // ─────────────────────────── 派生状态 ───────────────────────────

  const current = computed(() => queue.value[index.value] || null)
  const total = computed(() => queue.value.length)
  const answeredCount = computed(() => Object.keys(answers.value).length)
  const progress = computed(() =>
    total.value === 0 ? 0 : Math.round((answeredCount.value / total.value) * 100),
  )
  const isLast = computed(() => index.value >= total.value - 1)
  const canSubmit = computed(() => total.value > 0 && answeredCount.value === total.value)

  /** 当前题目所属量表在本级中的序号，用于「第 2 张量表」这类提示 */
  const paperGroups = computed(() => {
    const groups = []
    for (const q of queue.value) {
      let g = groups[groups.length - 1]
      if (!g || g.paperCode !== q.paperCode) {
        g = { paperCode: q.paperCode, shortName: q.shortName, paperName: q.paperName, items: [] }
        groups.push(g)
      }
      g.items.push(q)
    }
    return groups
  })

  const currentPaperGroupIndex = computed(() =>
    paperGroups.value.findIndex((g) => g.paperCode === current.value?.paperCode),
  )

  const answering = computed(() => phase.value === PHASE.DOING)
  const busy = computed(() =>
    [PHASE.BOOT, PHASE.SUBMITTING, PHASE.ANALYZING, PHASE.ESCALATING].includes(phase.value),
  )

  // ─────────────────────────── 动作 ───────────────────────────

  function keyOf(item) {
    return `${item.scaleId}:${item.questionNo}`
  }

  /**
   * 把服务端下发的题目拍平成一条线性题目队列。
   *
   * 优先用 `data.questions`：后端已经把计分题和防伪题（常识题、同源题）按均匀间隔
   * 混好了，并且给了卷面序号 `paperSeq`。防伪题连成一块放在最后时，学生做到末尾
   * 会连着碰上三道"是/否"题，识破防伪机制的成本很低。
   *
   * `papers` 是兜底：老版本后端、或 questions 为空时，仍然按题包依次铺开。
   */
  function buildQueue(data) {
    const flat = data?.questions
    if (Array.isArray(flat) && flat.length) {
      return flat.map((q, i) => ({
        ...q,
        paperCode: q.scaleCode,
        paperName: q.paperName || q.scaleName,
        shortName: q.shortName,
        paperTotal: null,
        indexInPaper: null,
        seq: q.paperSeq ?? i + 1,
      }))
    }
    const papers = data?.papers || []
    return papers.flatMap((paper) =>
      paper.questions.map((q, i) => ({
        ...q,
        paperCode: paper.scaleCode,
        paperName: paper.scaleName,
        shortName: paper.shortName,
        paperTotal: paper.questions.length,
        indexInPaper: i + 1,
      })),
    )
  }

  /**
   * 开始一级筛查，或（升级时）进入下一级。
   * @param {number} targetLevel
   * @param {boolean} reset 是否清空已有作答（首次开始为 true，升级为 false）
   */
  async function start(targetLevel = 1) {
    phase.value = PHASE.BOOT
    errorMessage.value = ''
    try {
      const data = await assessmentApi.startAssessment({ level: targetLevel })
      sessionId.value = data.sessionId
      level.value = data.level
      queue.value = buildQueue(data)
      strategy.value = data.strategy || null
      index.value = 0
      answers.value = {}
      invalidReason.value = ''
      validityCode.value = ''
      // 计时从"题目真正下发到手里"开始，不包含网络等待
      startedAt.value = Date.now()
      phase.value = PHASE.DOING
      return true
    } catch (err) {
      errorMessage.value = err?.message || '测评加载失败'
      phase.value = PHASE.ERROR
      return false
    }
  }

  /** 作答当前题并自动前进到下一题 */
  function answer(rawScore) {
    const item = current.value
    if (!item) return
    answers.value[keyOf(item)] = rawScore

    // 最后一题停下，等用户点提交——自动提交会让用户来不及回看
    if (!isLast.value) index.value += 1
  }

  /** 回上一题 */
  function prev() {
    if (index.value > 0) index.value -= 1
  }

  /** 跳题（进度条点击 / 答题卡） */
  function jump(target) {
    if (target >= 0 && target < total.value) index.value = target
  }

  /** 跳到第一道未作答的题目（提交失败后回跳用） */
  function jumpToFirstUnanswered() {
    const i = queue.value.findIndex((q) => answers.value[keyOf(q)] === undefined)
    if (i >= 0) index.value = i
  }

  function reset() {
    phase.value = PHASE.IDLE
    level.value = 1
    sessionId.value = ''
    queue.value = []
    index.value = 0
    answers.value = {}
    crisis.value = false
    crisisReason.value = ''
    interimScores.value = {}
    finalResult.value = null
    errorMessage.value = ''
    invalidReason.value = ''
    validityCode.value = ''
    startedAt.value = 0
    strategy.value = null
  }

  /**
   * 重测本级：清掉本级作答、重新拉取题库（服务端会重新打乱顺序）。
   *
   * 与 start() 的区别只有一个语义：它是"作废后重来"，所以保留会话外的一切状态，
   * 并且**不检查冷却**——冷却只拦"开一次新测评"，不拦"同一轮里重测本级"。
   * 服务端对此的支持方式是把 sessionId 丢掉、按 level 重新 start 一次：
   * level>1 时会认领最近那轮未收口的会话。
   */
  async function retryLevel() {
    return start(level.value)
  }

  /**
   * 提交本级作答。
   *
   * @returns {Promise<{finished:boolean, sessionId:string, crisis:boolean}|null>}
   *          返回 null 表示提交失败（错误已写入 errorMessage）
   */
  async function submit() {
    if (!canSubmit.value) {
      jumpToFirstUnanswered()
      errorMessage.value = '还有题目未作答'
      return null
    }

    phase.value = PHASE.SUBMITTING
    errorMessage.value = ''

    const payload = {
      sessionId: sessionId.value,
      level: level.value,
      // 秒级时间戳差；服务端只拿它过时长闸门，不落业务表
      elapsedSeconds: startedAt.value ? Math.max(0, Math.round((Date.now() - startedAt.value) / 1000)) : null,
      answers: queue.value.map((q) => ({
        scaleId: q.scaleId,
        questionNo: q.questionNo,
        rawScore: answers.value[keyOf(q)],
      })),
    }

    let data
    try {
      phase.value = PHASE.ANALYZING
      // 最短展示 1 秒：后端更快也不闪屏，后端更慢就等后端。
      // 不要写成 setTimeout(1000) 之后再发请求——那会变成「1s + 后端耗时」。
      ;[data] = await Promise.all([assessmentApi.submitAssessment(payload), sleep(MIN_ANALYZING_MS)])
    } catch (err) {
      errorMessage.value = err?.message || '提交失败，请重试'
      phase.value = PHASE.DOING
      jumpToFirstUnanswered()
      return null
    }

    interimScores.value = data.interimScores || {}
    if (data.crisis) {
      crisis.value = true
      crisisReason.value = data.crisisReason || ''
    }

    // 效度闸拦下：本轮作废，只重测本级。
    // 故意不提示"疑似作弊"——文案由服务端按具体原因给出（见 AntiCheatEngine 的
    // tooFast/tooSlow/commonSense/consistency/biasMessage），前端只负责展示 + 给重测按钮。
    // 服务端此时没有写任何业务数据，所以这里的 sessionId 已经无处可用。
    if (data.invalid) {
      validityCode.value = data.validityCode || ''
      invalidReason.value = data.reason || '本轮不计分，请重新完成本级。'
      phase.value = PHASE.INVALID
      return { finished: false, invalid: true, sessionId: sessionId.value, crisis: crisis.value }
    }

    // 升级：同一组件实例内换题，不跳路由
    if (data.escalate && data.nextLevel) {
      phase.value = PHASE.ESCALATING
      await sleep(ESCALATE_MS)
      const started = await start(data.nextLevel)
      if (!started) return null
      // start() 会清空 answers，但危机标记要保留到结果页
      return { finished: false, sessionId: sessionId.value, crisis: crisis.value, escalate: true }
    }

    // 收口
    finalResult.value = data
    phase.value = PHASE.RESULT
    return { finished: true, sessionId: sessionId.value, crisis: crisis.value, escalate: false }
  }

  return {
    PHASE,
    phase,
    level,
    sessionId,
    queue,
    index,
    answers,
    crisis,
    crisisReason,
    interimScores,
    finalResult,
    errorMessage,
    invalidReason,
    validityCode,
    startedAt,
    strategy,
    current,
    total,
    answeredCount,
    progress,
    isLast,
    canSubmit,
    paperGroups,
    currentPaperGroupIndex,
    answering,
    busy,
    keyOf,
    start,
    answer,
    prev,
    jump,
    jumpToFirstUnanswered,
    reset,
    retryLevel,
    submit,
  }
})
