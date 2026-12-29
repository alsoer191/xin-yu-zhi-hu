import request from '@/utils/request'

/**
 * 心理科普知识推荐接口。
 *
 * 内容是"按年级筛 + 按评分差异补"两组：
 *   - grade 组：该年级的常见焦虑成因（年级是**过滤条件**，不是排序权重）
 *   - score 组：本次评分里相对偏高的那个维度对应的内容
 *
 * 每组都带 `reason`，说明"为什么把这一条给你"。推荐理由由服务端算好下发，
 * 前端不做二次判断 —— 两处各判一次，就会出现"界面上说因为焦虑分高、
 * 实际是按抑郁分推的"这种无法自查的错。
 */

/**
 * 按最近一次测评推荐（学生首页）。
 *
 * 没有测过任何一次也不报错：返回年级那一组，score 组为空数组。
 * @returns {Promise<{gradeLabel:string|null, grade:Array, score:Array,
 *   basis:string, context:Array, excludedDimensions:Array}>}
 */
export function getKnowledgeLatest() {
  return request.get('/knowledge/recommend')
}

/** 按指定的一次测评推荐（报告页 / 历史回看） */
export function getKnowledgeBySession(sessionId) {
  return request.get(`/knowledge/recommend/${sessionId}`)
}

/**
 * 「各阶段你可能会遇到的事」—— 年级阶段推荐（学生首页）。
 *
 * 与上面 `getKnowledgeLatest` 的区别：那个返回"年级一组 + 评分一组"两摊并列，
 * 学生得自己理解两组的关系；这个合成**一个排序**——年级是硬约束（只出本年级 + 通用），
 * 评分决定组内先后与每条的理由。
 *
 * 排序完全在服务端确定性完成（同一个人、同一份成绩，任何时候都是同一批、同一顺序），
 * 模型只负责把结果翻译成一句开场话。所以 `items` 的顺序可以直接信，前端不要再排。
 *
 * @param {number} [limit] 要几条，默认 3
 * @returns {Promise<{gradeLabel:string|null, intro:string, basis:string[],
 *   items:Array, more:Array, aiGenerated:boolean}>}
 */
export function getStageKnowledge(limit) {
  return request.get('/knowledge/agent/recommend', { params: { limit } })
}

/** 「各阶段」的「更多」抽屉：同一套排序，给更长的列表 */
export function getStageKnowledgeMore() {
  return request.get('/knowledge/agent/more')
}
