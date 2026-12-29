import request from '@/utils/request'

/**
 * 辅导员「心理知识」助手（用户 2026-11-19 第 2 条）。
 *
 * 它不查任何学生数据，只回答"这种情绪该怎么接、话该怎么说"。
 * 所以这个接口**不传学生 id**，也不该传 —— 辅导员问的往往是一个还没建档、
 * 只是最近有点低落的孩子。
 *
 * @param {string} question 辅导员的描述或问题
 * @param {Array<{role:string, content:string}>} history 之前的对话（不落库）
 * @returns {Promise<{answer:string, aiGenerated:boolean, crisis:boolean, topics:Array}>}
 */
export function askKnowledgeAssistant(question, history = []) {
  return request.post('/ai/knowledge/ask', { question, history })
}
