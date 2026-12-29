import request from '@/utils/request'

/**
 * 预警工单接口（辅导员端）。
 *
 * ⚠️ 数据权限：学院/年级范围由后端从 JWT 里取，**不读请求参数**。
 * 前端即使传 college 也无效——这正是答辩时"改 URL 参数结果不变"的演示点。
 */

/** 分页查询（高危置顶由后端排序，前端不重排） */
export function getAlertPage(params) {
  return request.get('/alert/page', { params })
}

/** 值班通道：危机且待处理的工单 */
export function getCrisisPending() {
  return request.get('/alert/crisis/pending')
}

/** 工单基础信息 */
export function getAlertDetail(id) {
  return request.get(`/alert/${id}`)
}

/**
 * ★ 分级信息披露（Tiered Disclosure）。
 *
 * 返回字段随风险等级递增：
 *   LOW            → totalScore、riskLevel
 *   MEDIUM         → + dimensionScores、historyTrend
 *   HIGH / CRISIS  → + keyItemHints[]、referralSuggestion（并写审计日志）
 *
 * 低/中风险时 keyItemHints **整个字段不存在**（不是 null，是不序列化）。
 * 前端不要用 v-if 去"隐藏"它 —— 那样数据仍在响应体里，抓包就能看到。
 */
export function getTieredDetail(id) {
  return request.get(`/alert/${id}/detail`)
}

/** 看板统计概览（待处理/干预中/已转介/已结案/危机/高危） */
export function getAlertStatistics() {
  return request.get('/alert/statistics/overview')
}
