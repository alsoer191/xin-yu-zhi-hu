import request from '@/utils/request'

/**
 * 数据大屏接口。
 * 统计口径全部在后端：辅导员收窄到自己学院年级，心理老师是全库。
 * 前端**不要**用 userStore.scope 去拼参数 —— 那会让"能看到什么"变成前端的事。
 */

/** 总量指标卡 */
export function getOverview() {
  return request.get('/stats/overview')
}

/** 学院分布（饼图）；传 college 则下钻为该学院的年级分布 */
export function getCollegeDistribution(params) {
  return request.get('/stats/college-distribution', { params })
}

/** 近 12 个月各年级预警趋势（折线） */
export function getGradeTrend(params) {
  return request.get('/stats/grade-trend', { params })
}

/** 风险等级分布（环形） */
export function getRiskPie(params) {
  return request.get('/stats/risk-pie', { params })
}

/**
 * 问题标签排行（柱状）。
 * ⚠️ 已被 {@link getDimensionRanking} 取代：标签是"每人一个"，看不出维度上的普遍偏高。
 * 保留是因为旧的大屏快照与 mock 还在用，新页面不要再接这个。
 */
export function getTagRanking(params) {
  return request.get('/stats/tag-ranking', { params })
}

/**
 * 13 维度排行（优化11）：管辖范围内每个学生最近一次测评，13 个维度各自有多少人偏高。
 * 后端固定返回**全部 13 个维度**（0 人的也在，用来区分"没人偏高"和"没人测到"），
 * 已按人数降序；前端要取前 5 自己 `slice(0, 5)`。
 */
export function getDimensionRanking(params) {
  return request.get('/stats/dimension-ranking', { params })
}
