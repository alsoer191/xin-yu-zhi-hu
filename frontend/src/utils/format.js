/**
 * 通用格式化。页面里只调这里的函数，不写内联的日期拼接 ——
 * 否则"2026-9-1"和"2026-09-01"会在不同页面同时出现。
 */

import { ALERT_STATUS_TEXT, LOG_TYPE_TEXT, RISK_TEXT, gradeLabel } from './constants'

/** 补零 */
const pad = (n) => String(n).padStart(2, '0')

function toDate(value) {
  if (!value) return null
  if (value instanceof Date) return value
  const d = new Date(value)
  return Number.isNaN(d.getTime()) ? null : d
}

/** 2026-09-21 */
export function formatDate(value) {
  const d = toDate(value)
  if (!d) return '—'
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
}

/** 2026-09-21 14:30 */
export function formatDateTime(value) {
  const d = toDate(value)
  if (!d) return '—'
  return `${formatDate(d)} ${pad(d.getHours())}:${pad(d.getMinutes())}`
}

/** 09-21 */
export function formatMonthDay(value) {
  const d = toDate(value)
  if (!d) return '—'
  return `${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
}

/** 相对时间：刚刚 / 5 分钟前 / 3 小时前 / 2 天前 / 具体日期 */
export function fromNow(value) {
  const d = toDate(value)
  if (!d) return '—'
  const diff = Date.now() - d.getTime()
  const min = Math.floor(diff / 60000)
  if (min < 1) return '刚刚'
  if (min < 60) return `${min} 分钟前`
  const hour = Math.floor(min / 60)
  if (hour < 24) return `${hour} 小时前`
  const day = Math.floor(hour / 24)
  if (day < 30) return `${day} 天前`
  return formatDate(d)
}

/** 风险等级中文名 */
export function riskText(level) {
  return RISK_TEXT[level] || level || '—'
}

/** 工单状态中文名 */
export function alertStatusText(status) {
  return ALERT_STATUS_TEXT[status] || status || '—'
}

/** 干预记录类型中文名 */
export function logTypeText(type) {
  return LOG_TYPE_TEXT[type] || type || '—'
}

/** 年级中文名（大四 / 大三 …） */
export function gradeText(grade) {
  return grade ? gradeLabel(grade) : '—'
}

/** 学院 + 年级 + 班级 的紧凑写法 */
export function classLabel(row) {
  if (!row) return '—'
  return [row.college, gradeText(row.grade), row.className].filter(Boolean).join(' · ')
}

/** 手机号脱敏：138****0001 */
export function maskPhone(phone) {
  if (!phone) return '—'
  const s = String(phone)
  return s.length >= 8 ? `${s.slice(0, 3)}****${s.slice(-4)}` : s
}

/** 姓名脱敏：张*明 → 张* */
export function maskName(name) {
  if (!name) return '—'
  const s = String(name)
  if (s.length <= 1) return s
  return `${s[0]}${'*'.repeat(s.length - 1)}`
}

/** 数值区间 → 0~100 百分比（雷达图/进度条用） */
export function toPercent(value, max) {
  if (!max) return 0
  return Math.min(100, Math.max(0, Math.round((value / max) * 100)))
}
