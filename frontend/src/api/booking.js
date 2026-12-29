import request from '@/utils/request'

/**
 * 预约心理老师（任务9 / 任务10）。
 *
 * 契约要点（后端 BookingController / PsychController 逐条对应）：
 * 1. **学生端拿不到老师姓名**，只有匿名编号 P1/P2…。编对同一老师稳定，
 *    所以"上次聊的是 P2，这次还能找 P2"是成立的。
 * 2. 时段是**老师自己一段一段开的**，没开的时间就是老师那天真的没空。
 * 3. 一天只能约一次（同一时段不能重复约）；同时最多 2 个未完成的预约。
 * 4. 取消只有学生自己或老师能取消；辅导员代办的单也在学生的"我的预约"里。
 */

/** 未来 28 天内所有开放空档 */
export function getBookingSlots() {
  return request.get('/booking/slots')
}

/**
 * 学生下单
 * @param {{slotId: number, topic?: string}} data
 */
export function createBooking(data) {
  return request.post('/booking', data)
}

/** 我的预约（活跃 + 历史终态） */
export function getMyBookings() {
  return request.get('/booking/mine')
}

/** 取消我的预约 */
export function cancelBooking(id) {
  return request.delete(`/booking/${id}`)
}

/**
 * 辅导员替学生代办（把高危学生推给心理老师）
 * @param {number} studentId
 * @param {{slotId: number, topic?: string, warningId?: number}} data
 */
export function createBookingForStudent(studentId, data) {
  return request.post('/booking/for-student', data, { params: { studentId } })
}

// ── 心理老师端 ────────────────────────────────────────────────────────────

/** 我的日程（默认今天起 14 天） */
export function getPsychCalendar(params) {
  return request.get('/psych/calendar', { params })
}

/** 开放一个可约时段 */
export function openPsychSlot(data) {
  return request.post('/psych/slot', data)
}

/** 关闭一个时段（有活跃预约时后端会拒绝） */
export function closePsychSlot(id) {
  return request.post(`/psych/slot/${id}/close`)
}

/**
 * 修改一个已有时段的日期或起止时间（优化12）。
 *
 * ⚠️ `date/startTime/endTime` 一律传字符串（`2026-11-12` / `14:00`）。
 * 后端用宽容的时间解析器接收（`JacksonConfig`），但传 Date 对象会被序列化成
 * `2026-11-12T14:00:00.000Z` —— 带时区偏移，在 GMT+8 下会差 8 小时。
 */
export function updatePsychSlot(id, data) {
  return request.post(`/psych/slot/${id}`, data)
}

/** 我的预约单 */
export function getPsychBookings() {
  return request.get('/psych/bookings')
}

export function confirmBooking(id) {
  return request.post(`/psych/bookings/${id}/confirm`)
}

export function completeBooking(id) {
  return request.post(`/psych/bookings/${id}/complete`)
}

export function markNoShow(id) {
  return request.post(`/psych/bookings/${id}/no-show`)
}