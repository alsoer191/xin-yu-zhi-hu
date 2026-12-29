import request from '@/utils/request'

/**
 * 测评接口 —— 三级分级筛查的核心。
 *
 * ★ 关键设计：**前端不做任何升级判定**。提交答案后照服务端指令执行：
 *   - escalate === true  → 切到 nextLevel，用 nextPapers 渲染下一级
 *   - finished === true  → 跳结果页
 *   - crisis    === true → 弹危机响应横幅
 * 判定规则只在 utils/scoring.js（前端）与后端 ScoringEngine 各一份，两侧用同一组
 * 固定答案跑出的结果必须逐字段相等。
 */

/**
 * 开始测评（或进入下一级）。
 * @returns {Promise<{sessionId:string, level:number, papers:Array}>}
 */
export function startAssessment(data) {
  return request.post('/assessment/start', data)
}

/**
 * 提交某一级的全部作答。
 *
 * @param {{sessionId:string, level:number,
 *          answers:Array<{scaleId:number, questionNo:number, rawScore:number}>}} data
 * @returns {Promise<{
 *   sessionId:string, level:number, finished:boolean, escalate:boolean,
 *   nextLevel:number|null, crisis:boolean, crisisReason:string|null,
 *   riskLevel:string|null, matchRule:string, reason:string,
 *   interimScores:Object, nextPapers?:Array, paperResults?:Array, radar?:Array
 * }>}
 */
export function submitAssessment(data) {
  return request.post('/assessment/submit', data)
}

/** 某次测评的完整结果（结果页 / 历史回看） */
export function getResult(sessionId) {
  return request.get(`/assessment/result/${sessionId}`)
}

/**
 * 某次测评的文字解读（评测解读智能体）。
 *
 * 规则引擎的结论（风险等级、各维度分档、主标签）不会因为这个接口改变 ——
 * 后端只是把已经算好的分数交给 DeepSeek，让它换成一段学生读得进去的话。
 * `source === 'AI'` 表示模型确有产出，`'FALLBACK'` 表示上游失败、返回的是
 * 模板文案（此时页面会提示"服务正在恢复中"并给一个重新生成的入口）。
 *
 * 服务端会把成功生成的解读缓存在 audit_log 里，所以重复打开报告页不会反复烧额度；
 * 只有显式传 `{ force: true }` 才会重新生成。
 *
 * @returns {Promise<{sessionId:string, title:string, state:string, riskLevel:string,
 *   crisis:boolean, sections:Array<{heading:string, body:string}>,
 *   encounters:Array<string>, readings:Array<string>,
 *   generatedAt:string, source:string, notice:string|null}>}
 */
export function getReport(sessionId, params) {
  return request.get(`/assessment/report/${sessionId}`, { params })
}

/** 情绪趋势折线（按日期聚合，每张量表一个系列） */
export function getTrend() {
  return request.get('/assessment/trend')
}

/** 最近一次测评的雷达图数据 */
export function getRadar() {
  return request.get('/assessment/radar')
}

/** 历史测评分页 */
export function getHistory(params) {
  return request.get('/assessment/history', { params })
}

/**
 * 当前是否可以开始新的一次一级筛查（复测冷却）。
 *
 * @returns {Promise<{canRetest:boolean, nextRetestDate:string|null,
 *   remainingDays:number, intervalDays:number}>}
 *
 * ⚠️ 这个接口的用途是**把等待说出来**，不是拦截 ——
 * 真正的闸门在服务端的 /assessment/start（它自己会再算一次）。
 * 前端拿到 canRetest=false 时应当禁用按钮并显示"还有 N 天"，
 * 而不是允许点击再去弹一个错误：那等于把服务端的规则当成交互反馈。
 * 反过来说，绕过这个接口直接 POST /assessment/start 也一定会被拒 ——
 * 这一条是答辩要演示的（改前端不改后端行为）。
 *
 * 从未测评过的学生不受此限制，返回 canRetest=true。
 */
export function getEligibility() {
  return request.get('/assessment/eligibility')
}
