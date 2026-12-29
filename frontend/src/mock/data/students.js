/**
 * 学生学籍库 + 演示账号。
 *
 * 同一份数据同时充当 sys_student_info（**注册时的班级归属校验源**）与
 * sys_user（登录账号），与后端的设计一致。
 *
 * ⚠️ 注册时校验的是**班级归属**（学院 + 年级 + 班级能在学籍库中匹配到），
 * 不再校验学号与姓名 —— 学籍库不是账号源，账号源是 sys_user。
 * 因此本文件里的学生**默认没有账号**，必须先按手机号自助注册。
 *
 * 全部数据由固定种子生成，刷新后完全一致——演示时"上次看到的学生"不会跑丢。
 */

import { COLLEGE_LIST, COLLEGE_MAJORS, getClassNames, hashSeed, seededRandom } from './colleges'
import { GRADES } from '@/utils/constants'

const SURNAMES = [
  '王', '李', '张', '刘', '陈', '杨', '赵', '黄', '周', '吴',
  '徐', '孙', '马', '朱', '胡', '郭', '何', '高', '林', '罗',
  '郑', '梁', '谢', '宋', '唐', '许', '邓', '冯', '韩', '曹',
]

const GIVEN_NAMES = [
  '明', '婷', '浩', '雨欣', '子轩', '思远', '嘉怡', '宇轩', '梦琪', '俊杰',
  '欣怡', '泽宇', '诗涵', '浩然', '静怡', '博文', '雅静', '天佑', '晓彤', '沐辰',
  '一鸣', '婉如', '亦辰', '若曦', '宸宇', '清扬', '逸凡', '安琪', '昊然', '芷若',
]

/**
 * 演示账号（答辩剧本专用，学号固定，不要改动）。
 *
 * 账号 A：大一新生，无任何测评记录 → 用于展示 el-empty 空状态与完整答题流程
 * 账号 B：大四学生，已有历史测评与高危预警 → 用于展示趋势折线、图文方案与干预闭环
 *
 * ⚠️ 院系已从「临床医学院」整体换到「计算机学院 / 软件工程」。
 * 这次更换必须**前后端同步**：登录页与注册页的「一键填充」填的是这里的
 * phone / college / grade / className，而真实后端会拿它们去比对
 * sys_user 与 sys_class_option —— 只改一边，按钮填进去的账号就登不进、
 * 或注册提交时被"班级不在学籍库中"挡回来。
 * 数据库侧的对应种子在 tools/DemoSeedRunner.java（后端 seedtool profile）。
 */
/**
 * 演示账号常量**已迁到 ./demoAccounts.js**（见下）。
 *
 * 迁移原因：本文件包含 800 人学籍名单生成器（姓名表 + buildStudentInfoList 等函数）。
 * 而 LoginView / RegisterView 的演示辅助区块只需要 DEMO_ACCOUNTS / DEMO_PASSWORD /
 * DEMO_COUNSELORS 这三个纯常量。放在一起时，视图引用常量会把
 * **整个本文件及其依赖树**拖进生产产物 —— 实测生产包里因此出现了演示手机号与明文密码。
 *
 * 现在：常量在 demoAccounts.js（轻量、无副作用），视图只引它；
 * 本文件只剩 mock 需要，而 mock 的入口被 vite.config.js 的构建时 alias 挡在生产构建之外。
 */

// ⚠️ 必须**同时 import 一份**，不能只写 `export { ... } from './demoAccounts'`。
//    原因：`export { X } from './y'` 是**转发**（re-export），它只把 X 挂到本模块的
//    导出表上，**不会在本模块作用域里绑定 X**。而本文件下面多处直接用到了
//    DEMO_ACCOUNTS / DEMO_PASSWORD（withDemoAccounts、buildRegisteredStudents 等），
//    只有转发没有 import 的话，这些引用就是未定义标识符 ——
//    ESLint 的 no-undef 会直接报错，运行时则是 ReferenceError。
//    （这正是本次改造中 eslint 抓出来的问题。）
import { DEMO_ACCOUNTS, DEMO_COUNSELORS, DEMO_PASSWORD } from './demoAccounts'

/**
 * 继续对外导出这三个常量，让 mock 内部（db.js / handlers.js）的
 * `from './data/students'` 引用保持可用 —— 它们本就属于 mock 侧，
 * 多一层转发不影响生产包（整个 mock 目录都不进生产构建）。
 *
 * ⚠️ **视图侧不要从这里 import**，直接引 './demoAccounts'：
 *    否则会把本文件（及其 800 人名单生成器）重新拖回生产包，
 *    等于把这套改造又拆掉了。
 */
export { DEMO_ACCOUNTS, DEMO_COUNSELORS, DEMO_PASSWORD }

/** 生成全部学籍记录 */
function buildStudentInfoList() {
  const list = []
  let globalSeq = 0

  COLLEGE_LIST.forEach((college, collegeIdx) => {
    const majors = COLLEGE_MAJORS[college]
    majors.forEach((major, majorIdx) => {
      GRADES.forEach((grade) => {
        getClassNames(college, grade, major).forEach((className) => {
          // 每班 2 名学生，够筛选与分页演示，也不至于让 mock 数据过大
          for (let i = 0; i < 2; i += 1) {
            globalSeq += 1
            const rand = seededRandom(hashSeed(`${college}-${major}-${grade}-${className}-${i}`))
            const surname = SURNAMES[Math.floor(rand() * SURNAMES.length)]
            const given = GIVEN_NAMES[Math.floor(rand() * GIVEN_NAMES.length)]

            const cc = String(collegeIdx + 1).padStart(2, '0')
            const mm = String(majorIdx + 1).padStart(2, '0')
            const seq = String(globalSeq).padStart(3, '0')

            list.push({
              id: globalSeq,
              studentNo: `${grade}${cc}${mm}${seq}`,
              realName: `${surname}${given}`,
              college,
              major,
              grade,
              className,
              gender: rand() > 0.5 ? 1 : 2,
              enrollYear: Number(grade),
              status: 1,
            })
          }
        })
      })
    })
  })

  return list
}

export const STUDENT_INFO_LIST = buildStudentInfoList()

/**
 * 把演示账号并入列表（保证学号与剧本一致，且不会因生成规则变化而丢失）。
 * 若生成列表里已存在相同学号则覆盖。
 */
function withDemoAccounts(list) {
  const demoNos = new Set(Object.values(DEMO_ACCOUNTS).map((a) => a.username))
  const filtered = list.filter((s) => !demoNos.has(s.studentNo))
  const demos = Object.values(DEMO_ACCOUNTS).map((a, idx) => ({
    id: 100000 + idx,
    studentNo: a.username,
    realName: a.realName,
    college: a.college,
    major: a.major,
    grade: a.grade,
    className: a.className,
    gender: a.gender,
    enrollYear: Number(a.grade),
    status: 1,
  }))
  return [...demos, ...filtered]
}

export const ALL_STUDENTS = withDemoAccounts(STUDENT_INFO_LIST)

/** 按学号查学籍 */
export function findStudentInfo(studentNo) {
  return ALL_STUDENTS.find((s) => s.studentNo === studentNo) || null
}

/** 按手机号查学籍（只对附带了手机号的演示学籍有效；学籍库本身没有 phone 列） */
export function findStudentInfoByPhone(phone) {
  if (!phone) return null
  const demo = Object.values(DEMO_ACCOUNTS).find((a) => a.phone === phone)
  return demo ? findStudentInfo(demo.username) : null
}

/**
 * 班级归属校验（注册时用）。
 *
 * 这是**替代**原来「学号 + 姓名比对」的规则：注册不再需要证明"你是学籍库里的那个人"，
 * 只需要填出一个真实存在的班级。故意的放宽——自助注册的学生没有学号，
 * 硬要学号等于把账号源绑在学籍库上，而学籍库不是账号源。
 *
 * 与后端 AuthService.register 逐条对齐：
 *   - 只按 (college, grade, className) 三元组匹配，**不带 status 条件**
 *     （status 是学生个体状态，一个班里有人休学不该让全班注册不了）
 *   - 学籍库里有没有这个班，才是判定依据
 */
export function classExists(college, grade, className) {
  if (!college || !grade || !className) return false
  return ALL_STUDENTS.some(
    (s) => s.college === college && s.grade === grade && s.className === className,
  )
}

/** 同班任取一条学籍的专业——注册时用它填 major，免得辅导员的「学院 / 专业」列空着 */
export function majorOfClass(college, grade, className) {
  const hit = ALL_STUDENTS.find(
    (s) => s.college === college && s.grade === grade && s.className === className,
  )
  return hit?.major || null
}

/**
 * 注册页 / 辅导员筛选用的班级选项（扁平列表）。
 *
 * 与后端 GET /auth/classes 同一个数据源（学籍库），
 * 这样前端下拉里能选的班级与后端校验的班级**一定是同一份**，
 * 不会出现"前端能选、后端说不在学籍库"这种自相矛盾。
 */
export function listClassOptions() {
  const seen = new Set()
  const list = []
  for (const s of ALL_STUDENTS) {
    if (s.status !== 1) continue
    const key = `${s.college}\u0000${s.grade}\u0000${s.className}`
    if (seen.has(key)) continue
    seen.add(key)
    list.push({ college: s.college, grade: s.grade, className: s.className, major: s.major })
  }
  return list.sort(
    (a, b) =>
      a.college.localeCompare(b.college, 'zh') ||
      a.grade.localeCompare(b.grade) ||
      a.className.localeCompare(b.className, 'zh'),
  )
}

/**
 * 预置的**已注册学生账号**（对齐 sys_user 里 role='student'、username = phone 的行）。
 *
 * 为什么 mock 需要这批账号：学生名单的数据源已经从「学籍库」换成「账号」——
 * 学籍库里绝大多数行**没有账号**（这正是班级总览的覆盖率卡片要表达的差距）。
 * 如果 mock 直接把几百条学籍当成账号，就演示不出"已注册 M / 学籍 N"这件事。
 *
 * 挑两个年级而不是全校：够演示筛选、分页与班级下钻，也让
 * 「班级总览里其它学院都是 0 已注册」这个语义保持可见。
 * 手机号用 139 段，与演示学生的 138 段、预置辅导员的 1380000000X 都不重叠。
 */
const REGISTERED_CLASS_SCOPES = [
  { college: '计算机学院', grade: '2023' },
  { college: '计算机学院', grade: '2026' },
  { college: '文学院', grade: '2026' },
]

export function buildRegisteredStudents() {
  const demoNos = new Set(Object.values(DEMO_ACCOUNTS).map((a) => a.username))
  const rows = ALL_STUDENTS.filter(
    (s) =>
      !demoNos.has(s.studentNo) &&
      s.status === 1 &&
      REGISTERED_CLASS_SCOPES.some((c) => c.college === s.college && c.grade === s.grade),
  )

  return rows.map((s, idx) => ({
    // 300000 起：避开演示学生的 100000/100001 与辅导员的 9001/9002
    id: 300000 + idx,
    // ★ username 落手机号 —— 与后端注册逻辑一致（username 是唯一列，也是 JWT 的 subject）
    username: `139${String(10000000 + idx)}`,
    phone: `139${String(10000000 + idx)}`,
    realName: s.realName,
    role: 'student',
    college: s.college,
    major: s.major,
    grade: s.grade,
    className: s.className,
    // 自助注册的学生没有学号 —— 这正是"名单只列账号"的原因
    studentNo: null,
    // 明文由 db.js 统一转成 mock 摘要，这里只留原值
    mockPassword: DEMO_PASSWORD,
  }))
}

/**
 * 按数据权限范围筛选学籍。
 * 模拟后端 ScopeHelper：college 必过滤，grade 非空才过滤。
 * ⚠️ 只用于 /stats 这类"全校规模"的统计；学生名单请用账号列表（见 buildRegisteredStudents）。
 */
export function scopeStudents({ college, grade } = {}) {
  return ALL_STUDENTS.filter((s) => {
    if (college && s.college !== college) return false
    if (grade && s.grade !== grade) return false
    return true
  })
}

/** 关键词匹配账号：姓名 / 手机号 / 学号（学号为 null 时自动跳过，与 SQL 的 like 行为一致） */
export function searchAccounts(list, keyword) {
  const kw = String(keyword || '').trim()
  if (!kw) return list
  return list.filter(
    (a) =>
      (a.realName || '').includes(kw) ||
      (a.phone || '').includes(kw) ||
      (a.studentNo || '').includes(kw),
  )
}
