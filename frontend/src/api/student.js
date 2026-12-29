import request from '@/utils/request'

/**
 * 学生端聚合接口。
 *
 * `getDashboard` 刻意做成"一次请求渲染整页"：首页需要的最新结果、趋势、雷达、推荐方案
 * 由后端一次返回。若拆成 4 个请求，首屏会出现明显的逐块跳变，而首页恰恰是演示的第一眼。
 */

/** 首页聚合：{ hasAssessment, userInfo, latest, trend, radar, plans } */
export function getDashboard() {
  return request.get('/student/dashboard')
}

/** 个人中心：基本信息 + 测评次数 + 最近测评时间 */
export function getProfile() {
  return request.get('/student/profile')
}

/** 智能推送的图文方案（按 年级 + 学院 + 问题标签 加权匹配） */
export function getRecommendPlans(params) {
  return request.get('/student/plans/recommend', { params })
}

/** 方案详情 */
export function getPlanDetail(id) {
  return request.get(`/student/plans/${id}`)
}
