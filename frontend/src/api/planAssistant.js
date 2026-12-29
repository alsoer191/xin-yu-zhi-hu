import request from '@/utils/request'

/**
 * 适配方案智能体（任务5，用户 2026-11-16 要求"做成真正的智能体"）。
 *
 * 与 `/student/recommend` 的区别：
 * - 那个回答"这个话题有什么"（检索）；
 * - 这里回答"凭我现在的状态，你最该给我哪几篇，为什么"（判断）。
 *
 * 返回结构：
 * {
 *   items: [{ plan, reason, dimension, matchScore }],
 *   intro: '…',            // 智能体对学生说的一句话，可能为空
 *   basis: ['按最近一次测评：焦虑 95%、就业 60%'],
 *   aiGenerated: true,     // false 表示模型不可用、这批是按规则挑的
 *   suggestions: ['…']     // 对话里的建议问题
 * }
 */

/**
 * 按当前画像推荐
 * @param {number} [limit] 最多几篇，默认 3（首页），"更多"抽屉传 6
 */
export function getPlanRecommend(limit) {
  return request.get('/plan/recommend', { params: limit ? { limit } : {} })
}

/**
 * 用自然语言商量：「最近睡不着有相关的吗」「换一批」「这篇我不想看」
 * @param {string} question
 * @param {{question: string, history?: Array<{role:string, content:string}>, exclude?: string[], limit?: number}} payload
 */
export function askPlanAssistant({ question, history = [], exclude = [], limit } = {}) {
  return request.post('/plan/ask', { question, history, exclude, limit })
}