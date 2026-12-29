import request from '@/utils/request'

/**
 * 总智能体助手（用户 2026-11-16：「做一个总智能体助手配合服务」）。
 *
 * 一个入口，内部按问题类型转交给：
 * - 数据助手（聚合数字）
 * - 个案会诊（某一位具体学生）
 *
 * 返回：
 * {
 *   source: 'stats' | 'counsel' | 'smalltalk',
 *   sourceLabel: '数据助手 · 聚合数字' | '个案会诊 · 张明' | '总助手',
 *   answer: '…',        // source=counsel 时为空
 *   counsel: {...}      // 只有 source=counsel 时有值（与 /ai/counsel 同结构）
 * }
 */
export function askHub(question, history = []) {
  return request.post('/ai/hub/ask', { question, history })
}