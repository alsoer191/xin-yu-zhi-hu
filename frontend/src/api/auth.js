import request from '@/utils/request'

/**
 * 认证接口。
 *
 * 契约（前端只依赖 data 里的字段，后端必须逐字段返回）：
 *   login/register/counselorRegister → { token, role, userInfo }
 *   classes → [{ college, grade, className, major }]
 *
 * ⚠️ **注册与登录的账号标识都是手机号**（学生的学号不再是登录凭据）。
 * 登录的 wire 字段仍叫 `username` —— 它是一个"通用账号位"，
 * 后端先按 sys_user.username 查、查不到再按 phone 回退，
 * 因此存量账号（username 仍是学号）用学号也还能登进来。
 * 改这个字段名的代价是 HTTP 契约、mock 与 e2e 三处一起动，收益只是"看起来更贴切"。
 */

/**
 * 学生 / 辅导员登录。
 * @param {{ username: string, password: string, role: 'student'|'counselor' }} data
 *   ⚠️ `role` 是必填的：后端按它决定去查学生还是辅导员，并给出不同文案。
 *   不传会被当成学生 —— 用辅导员手机号登录时会得到"该账号尚未注册"这种误导性提示。
 */
export function login(data) {
  return request.post('/auth/login', data)
}

/**
 * 学生注册。
 * @param {{ phone, realName, college, grade, className, password, agreePrivacy }} data
 *   不再校验学号与姓名，但**必须**校验「学院 + 年级 + 班级」能在学籍库中匹配到 ——
 *   否则辅导员按班级统计时会出现归属不明的学生。
 */
export function register(data) {
  return request.post('/auth/register', data)
}

/**
 * 辅导员注册。
 * @param {{ phone, realName, college, grade, password, inviteCode }} data
 *   `inviteCode` **必填**，与后端配置的固定口令比对（application.yml 的
 *   app.counselor.register.invite-code），不符时后端返回业务错误"邀请码错误"。
 *   它是全平台统一的一个演示口令，注册页直接显示 —— 作用是让"随手填一张表"
 *   变成"知道这是辅导员入口"，**不是**访问控制。
 *   代价明说：任何人填对学院 + 年级就能看到该范围的学生风险数据（含高危工单）。
 */
export function counselorRegister(data) {
  return request.post('/auth/counselor/register', data)
}

/**
 * 心理老师注册（任务10）。
 * @param {{ phone, realName, department?, inviteCode, password }} data
 *   邀请码与辅导员那条**是两份独立的配置**（app.psych.register.invite-code），
 *   不是同一个口令：心理老师能看全校高危数据，辅导员的口令泄露不该连带这一端。
 *   成功后直接返回 { token, role, userInfo }，但前端仍让用户回登录页手登一次 ——
 *   "注册完自动登录进后台"会让人以为自己设的密码没生效。
 */
export function registerPsych(data) {
  return request.post('/auth/psych/register', data)
}

/** 辅导员凭邀请码激活预置账号（预置账号无默认弱密码） */
export function activateCounselor(data) {
  return request.post('/auth/counselor/activate', data)
}

/**
 * 注册页三级联动的选项源。
 *
 * 从学籍库派生，**与后端注册时的归属校验同源** —— 这样不会出现
 * "下拉里能选、提交却说不在学籍库"的矛盾（两处读同一张表）。
 * 未登录也能调（注册页在白名单里）。
 *
 * @returns {Promise<Array<{ college: string, grade: string, className: string, major: string }>>}
 *   扁平列表，由前端自己组装成三级级联（数据量小，不值得引级联组件）。
 */
export function getClasses() {
  return request.get('/auth/classes')
}

/** 取当前登录用户（刷新页面后恢复会话） */
export function getMe() {
  return request.get('/auth/me')
}

export function logout() {
  return request.post('/auth/logout')
}
