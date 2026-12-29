import request from '@/utils/request'

/**
 * 高危学生推送（任务11）。
 *
 * <p>辅导员与心理老师**共用同一组接口**，区别只在服务端按角色返回不同的含义：
 * 同样是 {@code GET /referral/mine}，辅导员看到的是"我推出去的"，
 * 心理老师看到的是"推给我的（含还没人接的公海）"。
 * 前端不用判断角色去拼不同的 URL —— 这一点和后端的注释保持一致。
 */

/** 辅导员：把一条高危工单推给心理老师 */
export function pushReferral(warningId, data) {
  return request.post('/referral', data || {}, { params: { warningId } })
}

/** 我的推送单：辅导员=我推的，心理老师=推给我的 + 公海 */
export function getMyReferrals() {
  return request.get('/referral/mine')
}

/** 某条工单的推送状态；没推过时 data 为 null */
export function getReferralOfWarning(warningId) {
  return request.get(`/referral/by-warning/${warningId}`)
}

/** 心理老师工作台三个数：待处理 / 跟进中 / 本周结案 */
export function getReferralOverview() {
  return request.get('/referral/overview')
}

/** 心理老师：接单 */
export function claimReferral(id) {
  return request.post(`/referral/${id}/claim`)
}

/** 心理老师：记录跟进进度 */
export function progressReferral(id, data) {
  return request.post(`/referral/${id}/progress`, data)
}

/** 心理老师：结案 */
export function resolveReferral(id, data) {
  return request.post(`/referral/${id}/resolve`, data)
}

/** 心理老师：退回 */
export function rejectReferral(id, data) {
  return request.post(`/referral/${id}/reject`, data)
}