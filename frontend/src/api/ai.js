import request from '@/utils/request'

/**
 * AI 模块接口。
 *
 * 树洞已接入 DeepSeek（后端 AiService 服务端调用，key 不下发前端）：
 *   - `GET  /ai/status`  → { enabled, provider, model, msg }，前端据此渲染"在线/开发中"
 *   - `POST /ai/chat`    → 入参 { message, sessionId? }，返回
 *                          { reply, crisis, sessionId, longTermMemory, historyTurns }
 *   - `GET  /ai/history` → 入参 ?sessionId=xx，返回 [{ role, content, crisis, createTime }]
 *   - `DELETE /ai/session` → 入参 ?sessionId=xx，清空这段会话
 *
 * ⚠️ 契约要点（与后端 AiService / mock 逐字段一致，改一处要改三处）：
 *   1. 模型调用在**后端**，前端拿到的只是回复文本，永远接触不到 API key；
 *   2. 危机词命中时后端**不调模型**，直接返回固定陪伴 + 求助渠道文案；
 *   3. 后端模型调用失败会兜底成一段安稳话 + 热线，**不会** 500 ——
 *      前端 catch 里的"请求失败"文案是最后一道，正常不应走到；
 *   4. **多轮上下文由服务端按 sessionId 从 ai_chat_message 表里取**，
 *      前端只负责把上一轮拿到的 sessionId 带回来，**绝不自己拼历史发给后端**
 *      （历史一旦可伪造，模型就能被诱导扮演不受限定的角色）。
 */

/** AI 模块可用状态 */
export function getAiStatus() {
  return request.get('/ai/status')
}

/**
 * 树洞单轮对话。
 * @param {{ message: string, sessionId?: string }} data
 *   `sessionId` 留空 = 新开会话（后端会下发一个）；带上就往这段会话里接。
 */
export function chat(data) {
  return request.post('/ai/chat', data)
}

/** 读一段会话的历史（用于刷新页面后把聊天记录恢复出来） */
export function getAiHistory(sessionId) {
  return request.get('/ai/history', { params: { sessionId } })
}

/** 清空一段会话（"换个话题/重新开始"） */
export function clearAiSession(sessionId) {
  return request.delete('/ai/session', { params: { sessionId } })
}
// ─────────────────────── 老师端 AI 个案会诊 ───────────────────────
//
// 只有辅导员与心理老师能调（SecurityConfig 里 `/ai/counsel/**` 限 hasAnyRole）。
//
// ⚠️ 三条边界，前端也要守住：
//   1. 会诊**不读学生的树洞对话**。学生在树洞里说的是"可以随便说"的话，
//      一旦老师能看见，树洞就不再是树洞。后端不查 ai_chat_message。
//   2. AI 给的是**沟通建议，不是诊断**。页面文案里不要出现"评估结论""诊断"，
//      展示时也不要用红色告警样式，否则会强化"AI 下了判断"的印象。
//   3. AI 挂了不能挡路：后端会返回 materials（系统算的事实）+ sections 为空 +
//      note 一句说明。前端据此**只渲染材料**，不要显示"加载失败"。

/** 会诊候诊名单（辅导员=管辖学生；心理老师=推送来的 + 约过我） */
export function getCounselStudents(keyword) {
  return request.get('/ai/counsel/students', { params: { keyword } })
}

/**
 * 生成个案会诊。
 * @param {number} studentId
 * @param {string} [focus] 老师想了解的方向（可空）
 */
export function counselStudent(studentId, focus) {
  return request.post('/ai/counsel', { focus }, { params: { studentId } })
}