import request from '@/utils/request'

/**
 * 老师端数据助手（优化7 后半）。
 *
 * 与 `counselStudent` 的区别：那个是"挑一个学生做研判"，这个回答的是
 * "我这届有几个高危""哪个维度最集中"这类面上的问题。两者后端是两套提示词。
 *
 * @param {string} question 问题（≤500 字）
 * @param {Array<{role:string,content:string}>} history 之前的对话，可由后端截断
 * @returns {Promise<{answer:string}>}
 */
export function askStaffAssistant(question, history = []) {
  return request.post('/ai/staff/ask', { question, history })
}