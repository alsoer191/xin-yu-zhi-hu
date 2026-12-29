import request from '@/utils/request'

/**
 * 情绪打卡（任务8）接口。
 *
 *   - `GET    /mood/overview`          → 今天、连续天数、本周进度、最近 14 天
 *   - `POST   /mood/checkin`           → 入参 { moodLevel: 1~5, tags?, note?, date? }
 *                                        返回 true=新建 / false=覆盖了当天记录
 *   - `GET    /mood/week?date=YYYY-MM-DD` → 某一周的情绪单（7 天定长）
 *   - `DELETE /mood/checkin?date=...`  → 删掉某天的记录
 *
 * ⚠️ 契约要点：
 *   1. **一天一条**：同一天重复提交是"改"，不是"多一条"。后端返回的 bool 就是这个区分，
 *      前端据此提示"打卡成功"还是"已更新今天的记录"；
 *   2. 打卡**不参与**任何预警判定 —— 这点必须让用户看到（页面上明说），
 *      否则学生会写"安全答案"，数据就失去意义；
 *   3. 补录只允许往回 7 天、不允许未来，越界后端会 400 并给出人话原因。
 */

/** 打卡页首屏 */
export function getMoodOverview() {
  return request.get('/mood/overview')
}

/**
 * 提交打卡。
 * @param {{ moodLevel: number, tags?: string, note?: string, date?: string }} data
 */
export function submitMood(data) {
  return request.post('/mood/checkin', data)
}

/**
 * 某一周的情绪单。
 * @param {string} [date] 这一周里的任意一天（YYYY-MM-DD）；不传取本周
 */
export function getMoodWeek(date) {
  return request.get('/mood/week', { params: date ? { date } : {} })
}

/** 删掉某天的打卡 */
export function deleteMood(date) {
  return request.delete('/mood/checkin', { params: { date } })
}