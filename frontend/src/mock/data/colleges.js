/**
 * 组织架构（扁平化设计）。
 *
 * 刻意不建学院/班级树形表——查询路径只有"按学院 + 年级过滤"这一种，
 * 树形表的 JOIN 成本换不来任何收益。三个扁平字段直接落在用户表上即可命中联合索引。
 *
 * ═══════════════════════════════════════════════════════════════════════
 * ⚠️⚠️ 这份清单是**数据库参考表的人工镜像**，不是第二份真源。
 * ═══════════════════════════════════════════════════════════════════════
 *
 * 「学校开了哪些班」在真实链路里的唯一来源是后端的 sys_class_option 表：
 *   - 注册页的三级联动   读 GET /auth/classes（来自 sys_class_option）
 *   - 注册时的归属校验   AuthService.requireClassExists（也查 sys_class_option）
 * 那个表由 backend/scripts/gen-class-options.mjs 生成（23 学院 / 79 专业 / 800 条选项）。
 *
 * 本文件只在 **VITE_USE_MOCK=true**（纯前端跑 mock、不连后端）时参与演示。
 * 两者各自演化到不一致时，症状是"mock 下能注册的班、接上后端就注册不了"。
 * 改这里时请同步改那个脚本里的 COLLEGES 数组，并重新生成 70_class_option.sql。
 *
 * 为什么需要 mock 侧的这一份：mock 要凭空造出成百上千个学生行，
 * 它需要知道"每个学院有哪些专业、每个专业每届几个班"才能造得自洽。
 * 这份数据本来就是那个脚本的输入，只是 mock 跑在浏览器里、读不到那个脚本。
 */

import { GRADES } from '@/utils/constants'

/** 学院 → 专业。与 gen-class-options.mjs 的 COLLEGES 对齐（只取专业名，班数在那边维护） */
export const COLLEGE_MAJORS = {
  马克思主义学院: ['思想政治教育（师范）'],
  文学院: ['汉语言文学（师范）', '汉语国际教育（师范）', '秘书学'],
  历史文化学院: ['历史学（师范）', '考古学', '文化遗产'],
  新闻传播学院: ['新闻学', '网络与新媒体', '播音与主持艺术', '戏剧影视文学'],
  外国语学院: ['英语（师范）', '翻译', '日语', '俄语', '商务英语'],
  政治与行政学院: ['政治学与行政学', '行政管理'],
  法学院: ['法学'],
  管理学院: ['人力资源管理', '劳动与社会保障', '土地资源管理', '健康服务与管理', '公共事业管理'],
  商学院: ['经济学', '市场营销', '会计学', '财务管理', '国际经济与贸易'],
  学前与初等教育学院: ['小学教育（师范）', '学前教育（师范）'],
  教育学院: ['教育学（师范）', '心理学（师范）', '特殊教育（师范）'],
  数学科学学院: ['数学与应用数学（师范）', '信息与计算科学', '统计学', '人工智能'],
  物理与天文学院: ['物理学（师范）', '天文学', '材料物理', '氢能科学与工程'],
  化学化工学院: ['化学（师范）', '应用化学', '环境工程', '材料化学'],
  生命科学学院: ['生物科学（师范）', '生物技术', '园林', '野生动物与自然保护区管理'],
  地理科学学院: ['地理科学（师范）', '人文地理与城乡规划', '测绘工程', '水土保持与荒漠化防治'],
  计算机学院: ['计算机科学与技术', '软件工程', '网络空间安全', '智能科学与技术'],
  电子信息工程学院: ['电子信息工程', '电子信息科学与技术', '飞行器控制与信息工程', '应用电子技术教育'],
  环境科学与工程学院: ['环境科学', '环境生态工程'],
  体育学院: ['体育教育（师范）', '运动训练', '武术与民族传统体育', '社会体育指导与管理'],
  美术学院: ['美术学（师范）', '视觉传达设计', '环境设计', '绘画', '中国画', '服装与服饰设计'],
  书法学院: ['书法学'],
  音乐舞蹈学院: ['音乐学（师范）', '音乐表演', '舞蹈学', '舞蹈表演'],
}

export const COLLEGE_LIST = Object.keys(COLLEGE_MAJORS)

/**
 * 每个专业每个年级的班级数。
 *
 * 取 2 是**刻意的简化**：真实每届班数从 1（书法学）到 8（英语师范）不等，
 * 但 mock 造的是"够演示筛选、分页与下钻"的规模，不是招生计划的复刻。
 * 用统一值还能让 mock 数据量可控（23 学院 × 79 专业 × 4 年级 × 2 班 × 2 人 ≈ 29000 行，
 * 若按真实班数展开会到 10 万行量级，纯前端跑 mock 会明显变慢）。
 */
const CLASSES_PER_MAJOR = 2

/**
 * 确定性班级名生成。
 * 同一 (college, grade, major) 永远得到同一组班级名，mock 数据与页面筛选不会对不上。
 * 形如：软件工程2601班
 */
export function getClassNames(college, grade, major) {
  const majors = COLLEGE_MAJORS[college] || []
  const targetMajor = major || majors[0]
  const yearSuffix = grade.slice(2)
  const names = []
  for (let i = 1; i <= CLASSES_PER_MAJOR; i += 1) {
    names.push(`${targetMajor}${yearSuffix}${String(i).padStart(2, '0')}班`)
  }
  return names
}

/** 某学院某年级下的全部班级（跨专业） */
export function getClassNamesOfCollegeGrade(college, grade) {
  const majors = COLLEGE_MAJORS[college] || []
  return majors.flatMap((major) => getClassNames(college, grade, major))
}

/** 某学院下的全部班级（跨年级） */
export function getClassNamesOfCollege(college) {
  return GRADES.flatMap((grade) => getClassNamesOfCollegeGrade(college, grade))
}

/**
 * 确定性伪随机数发生器（mulberry32）。
 * 用固定种子生成演示数据，保证每次刷新数据完全一致——
 * 否则"上次看到的高危学生"换个时间就找不到了，演示会翻车。
 */
export function seededRandom(seed) {
  let a = seed >>> 0
  return function next() {
    a += 0x6d2b79f5
    let t = a
    t = Math.imul(t ^ (t >>> 15), t | 1)
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61)
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296
  }
}

/** 把字符串揉成一个整数种子 */
export function hashSeed(str) {
  let h = 2166136261
  for (let i = 0; i < str.length; i += 1) {
    h ^= str.charCodeAt(i)
    h = Math.imul(h, 16777619)
  }
  return h >>> 0
}
