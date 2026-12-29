/**
 * `@/mock/data/students` 在**生产构建**下的替身：所有演示数据为空。
 *
 * ── 为什么需要把常量也置空，而不是只把 mock 数据库挡掉 ──
 * 前面已经把 adapter / db 挡住、把 800 人名单生成器也从产物里删掉了，
 * 但 LoginView 里还有这样一段：
 *
 *     const demoAccounts = computed(() =>
 *       SHOW_DEMO ? [
 *         { ...DEMO_ACCOUNTS.studentA, account: DEMO_ACCOUNTS.studentA.phone, ... },
 *         ...
 *       ] : ...
 *     )
 *
 * 问题在于 `SHOW_DEMO` 来自 `utils/env.js`：
 *     export const SHOW_DEMO = import.meta.env.VITE_SHOW_DEMO !== 'false'
 * 它是**运行时变量**（模块级的 const，不是字面量）。打包器看到的是
 * "一个变量控制的分支"，无法证明它恒为 false，因此**不敢消除**
 * 引用 DEMO_ACCOUNTS 的那个分支 —— 结果是演示手机号与明文密码 '123456'
 * 依然留在 LoginView 的 chunk 里。
 *
 * 所以这一层的作用是：生产构建下让 `@/mock/data/students` 解析到本文件，
 * 视图拿到的都是空值。于是：
 *   · 无论 SHOW_DEMO 是什么，产物里都没有真实凭据
 *   · LoginView 的演示区块若真被渲染，只会显示空账号（点了也登不进去），
 *     不会变成"看起来正常但能登进真实系统"的更坏情况
 *
 * ⚠️ 这里**不能删掉导出**、改成空模块 —— 视图里有 `DEMO_ACCOUNTS.studentA.phone`
 *    这样的属性访问，导出 undefined 会在渲染时抛错。给形状相同的空对象最安全。
 */

/** 形状与真实常量一致，但所有字段为空。 */
export const DEMO_ACCOUNTS = {
  studentA: { username: '', phone: '', realName: '', college: '', major: '', grade: '', className: '', gender: null },
  studentB: { username: '', phone: '', realName: '', college: '', major: '', grade: '', className: '', gender: null },
}

export const DEMO_PASSWORD = ''

export const DEMO_COUNSELORS = []

/* 以下是 mock 数据库需要的导出。生产构建不会用到它们，但保留同名导出，
   是为了在"有人误开 useMock 却仍走生产 alias"这类配置错误下不出现
   `does not provide an export named` 这种构建期报错 —— 构建期报错会让人
   以为是打包配置坏了，而真正的问题只是开关写错。 */
export const STUDENT_INFO_LIST = []
export const ALL_STUDENTS = []
export function findStudentInfo() {
  return null
}
export function findStudentInfoByPhone() {
  return null
}
export function classExists() {
  return false
}
export function majorOfClass() {
  return null
}
export function listClassOptions() {
  return []
}
export function buildRegisteredStudents() {
  return []
}
export function scopeStudents() {
  return []
}
export function searchAccounts() {
  return []
}
