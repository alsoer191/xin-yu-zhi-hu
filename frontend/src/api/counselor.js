import request from '@/utils/request'

/**
 * 辅导员端「班级总览 + 学生档案」接口。
 *
 * ── 关于范围参数：college 永不接受，grade / className 只在范围开放时才生效 ──
 *
 * 管辖范围由后端从登录凭证里取（ScopeHelper），**请求参数只能在其中收窄**，
 * 不能放宽。具体规则：
 *   - `college` 没有这个参数 —— 不是没实现，是不接受。传了也不读。
 *   - `className` 永远是收窄条件，与范围是与的关系。传别的学院的班级名
 *     越不过去，结果是**空集**而不是越权。
 *   - `grade` 只在账号的管辖范围**没有锁死年级**时才生效。若账号本身
 *     限定了年级（如"计算机学院 2023"），传 grade=2026 会被静默忽略，
 *     结果仍在范围内 —— 忽略而不是报错，是为了不把范围策略泄露给调用方。
 *
 * 所以：前端放"班级"筛选器是合理的（服务端真的读它），但放"学院"下拉框是
 * 自欺欺人 —— 那个参数根本不存在。F12 改 URL 里的任何值，返回的数据都不会
 * 越出登录账号的管辖范围，这一点是答辩时要演示的。
 */

/**
 * 班级卡片：本院（+ 本年级）的班级清单与覆盖率。
 *
 * @returns {Promise<Array<{ college, grade, className, major,
 *   rosterCount, registeredCount, assessedCount }>>}
 *   - `rosterCount` 学籍人数（来自学籍库，含尚未注册的学生）
 *   - `registeredCount` 已注册账号数（来自 sys_user）
 *   - `assessedCount` 已测评人数
 *   ⚠️ 三个数各自回答一个不同的问题，差值本身就是信息：
 *   「学籍 30 / 已注册 12」说明这个班还有 18 人没注册，
 *   而不是"这个班只有 12 个人"。
 */
export function getClassOverview() {
  return request.get('/counselor/classes')
}

/**
 * 学生分页列表。
 *
 * @param {{ className?, grade?, keyword?, page?, size? }} params
 *   `keyword` 匹配姓名 / 手机号 / 学号。
 * @returns {Promise<{ total, records, page, size }>}
 *   ⚠️ 账号是**手机号**。列表里的 phone 是**服务端掩码后**的（138****0011），
 *   完整号码只在档案详情里给 —— 批量视图没必要铺满完整号码，
 *   而辅导员要联系高危学生时有详情页可用。
 */
export function getStudentPage(params) {
  return request.get('/counselor/students', { params })
}

/**
 * 学生档案详情：{ student, records }（records 为该生全部测评记录，倒序）。
 *
 * `student.latestRiskLevel` 是**会话级**结论，抽屉头部的徽标要用它。
 * 不要用 `records[0].riskLevel` —— 那是"最近一行量表"的等级，
 * 一级行按阈值算出来是 LOW，但它表达的是"需要进一步查"这个分流动作，
 * 不是结论；用它会得到「抽屉说低风险、学生自己首页说未见异常」。
 *
 * 范围之外的学生返回 **404（不是 403）**：403 等于承认"这个 id 存在，
 * 但不在你的范围里"，那本身就是一条可枚举的信息。
 */
export function getStudentRecords(userId) {
  return request.get(`/counselor/students/${userId}/records`)
}
