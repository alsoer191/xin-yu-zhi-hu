import request from '@/utils/request'

/**
 * 基础配置（任务12）接口。
 *
 *   - `GET  /settings`          → 读当前用户的六项偏好（后端读不到时返回默认值，不落库）
 *   - `PUT  /settings`          → 部分更新：**只传要改的字段**，没传的保持原值
 *   - `POST /settings/password` → 改密码，必须先验旧密码
 *
 * ⚠️ 契约要点：
 *   1. `PUT /settings` 是**部分更新**语义，所以前端切换单个开关时只发 `{ petEnabled: false }`，
 *      不要先把整份配置拼回去再提交 —— 那样会把并发期间别人改的字段覆盖掉；
 *   2. 缩放/语速的范围（0.6~1.6）由后端兜底校验，前端 el-slider 的 min/max 只是提前挡一下；
 *   3. 密码改完后**不会**把当前会话踢下线（JWT 无状态，后端也做不到），
 *      所以前端改完提示"下次登录请用新密码"即可，不要自动登出。
 */

/** 读基础配置（含 longTermTurns / shortTermTurns 两个只读的轮数上限，用于文案） */
export function getSettings() {
  return request.get('/settings')
}

/**
 * 部分更新基础配置。
 * @param {object} data 只带要改的字段，例如 { petEnabled: false } 或 { petScale: 1.2 }
 */
export function updateSettings(data) {
  return request.put('/settings', data)
}

/**
 * 修改密码。
 * @param {{ oldPassword: string, newPassword: string }} data
 */
export function changePassword(data) {
  return request.post('/settings/password', data)
}