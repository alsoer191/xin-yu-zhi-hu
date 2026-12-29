import request from '@/utils/request'

/**
 * 年度个人心理年报（任务6）。
 *
 * @param {number} [year] 不传 = 今年
 * @param {boolean} [ai]  false = 不要 AI 那一段（导出/打印时省一次额度）
 */
export function getAnnualReport(year, ai = true) {
  return request.get('/assessment/annual', { params: { year, ai } })
}