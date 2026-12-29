/**
 * 全站枚举与中文映射。
 * 与后端 common/constant 包下的枚举逐字段对应，改动需两侧同步。
 */

/**
 * 题包（Paper）。
 *
 * 新体系里"量表"不再是一整张 PHQ-9，而是**按维度切分的 10 题包**：
 * 一级 6 包（L1-A..F）= 60 题、二级 7 包（L2-A..G）= 70 题、三级 8 包（L3-A..H）= 80 题，
 * 每级另有 2 个防伪题包（3 道常识判断 + 3 道同源心理题），不计分。
 *
 * 编码规则：`L<级别>-<字母> <维度名>`，后端按这个规则反推级别（ScaleDefs.levelOfPaper）。
 * 老的 PHQ2/GAD2/PHQ9/GAD7/SDS/SAS/CSSRS 编码已经全部下线，库里也不再存在，
 * 因此这里不再保留它们 —— 保留只会让新代码误以为还能取到数据。
 */
export const PAPER = {
  L1_A: 'L1-A 抑郁与情绪',
  L1_B: 'L1-B 焦虑与压力',
  L1_C: 'L1-C 自卑与孤独',
  L1_D: 'L1-D 自我效能与乐观',
  L1_E: 'L1-E 正念与情绪稳定',
  L1_F: 'L1-F 适应与危机',
  L2_A: 'L2-A 抑郁与情绪',
  L2_B: 'L2-B 焦虑与压力',
  L2_C: 'L2-C 自卑与孤独',
  L2_D: 'L2-D 自我效能与正念',
  L2_E: 'L2-E 乐观与冲动',
  L2_F: 'L2-F 适应与就业',
  L2_G: 'L2-G 危机与安全',
  L3_A: 'L3-A 抑郁深度',
  L3_B: 'L3-B 焦虑与压力',
  L3_C: 'L3-C 自卑与孤独',
  L3_D: 'L3-D 自我效能与正念',
  L3_E: 'L3-E 乐观与冲动',
  L3_F: 'L3-F 适应与就业',
  L3_G: 'L3-G 危机评估',
  L3_H: 'L3-H 情绪稳定与复测对照',
}

/**
 * 13 个心理维度。
 *
 * 枚举名是稳定编码（雷达图轴序、dimension_scores 的 key、AI 提示词都用它），
 * 顺序与后端 {@code scoring.Dimension} 完全一致 —— 不要按分数重排，
 * 轴序每次变化会让两次测评的雷达图无法直接对比。
 */
export const DIMENSION = {
  DEPRESSION: '抑郁',
  ANXIETY: '焦虑',
  STRESS: '压力',
  INFERIORITY: '自卑',
  EMOTION_STABILITY: '情绪稳定性',
  SELF_EFFICACY: '自我效能感',
  LONELINESS: '孤独感',
  MINDFULNESS: '正念/觉察',
  OPTIMISM: '乐观性',
  IMPULSIVITY: '冲动性',
  CRISIS: '危机评定',
  ADAPTATION: '适应',
  EMPLOYMENT: '就业',
}

/** 维度 → 展示名（目前枚举值就是中文名，留一层是为了以后改文案不动数据） */
export const DIMENSION_TEXT = {
  [DIMENSION.DEPRESSION]: '抑郁',
  [DIMENSION.ANXIETY]: '焦虑',
  [DIMENSION.STRESS]: '压力',
  [DIMENSION.INFERIORITY]: '自卑',
  [DIMENSION.EMOTION_STABILITY]: '情绪稳定性',
  [DIMENSION.SELF_EFFICACY]: '自我效能感',
  [DIMENSION.LONELINESS]: '孤独感',
  [DIMENSION.MINDFULNESS]: '正念/觉察',
  [DIMENSION.OPTIMISM]: '乐观性',
  [DIMENSION.IMPULSIVITY]: '冲动性',
  [DIMENSION.CRISIS]: '危机评定',
  [DIMENSION.ADAPTATION]: '适应',
  [DIMENSION.EMPLOYMENT]: '就业',
}

/**
 * 正向维度：分越高越好（困扰度 = 100 - 得分）。
 *
 * 只有这 4 个是正向的，其余 9 个都是"越高越需要关注"。
 * 雷达图、报告文案、AI 提示词都必须拿这一份判断，不能各写各的。
 */
export const POSITIVE_DIMENSIONS = [
  DIMENSION.SELF_EFFICACY,
  DIMENSION.MINDFULNESS,
  DIMENSION.OPTIMISM,
  DIMENSION.ADAPTATION,
]

/** 维度轴序 */
export const DIMENSION_ORDER = [
  DIMENSION.DEPRESSION,
  DIMENSION.ANXIETY,
  DIMENSION.STRESS,
  DIMENSION.INFERIORITY,
  DIMENSION.EMOTION_STABILITY,
  DIMENSION.SELF_EFFICACY,
  DIMENSION.LONELINESS,
  DIMENSION.MINDFULNESS,
  DIMENSION.OPTIMISM,
  DIMENSION.IMPULSIVITY,
  DIMENSION.CRISIS,
  DIMENSION.ADAPTATION,
  DIMENSION.EMPLOYMENT,
]

/** 筛查级别 */
export const SCREEN_LEVEL = {
  1: '一级普筛',
  2: '二级重点筛查',
  3: '三级危机评估',
}

/**
 * 风险等级。
 * 注意：NONE 表示"未达任何筛查阈值"，与 LOW（低风险）不同。
 */
export const RISK = {
  NONE: 'NONE',
  LOW: 'LOW',
  MEDIUM: 'MEDIUM',
  HIGH: 'HIGH',
  CRISIS: 'CRISIS',
}

export const RISK_TEXT = {
  NONE: '未见异常',
  LOW: '低风险',
  MEDIUM: '中风险',
  HIGH: '高风险',
  CRISIS: '危机',
}

/** Element Plus tag 的 type */
export const RISK_TAG_TYPE = {
  NONE: 'info',
  LOW: 'success',
  MEDIUM: 'warning',
  HIGH: 'danger',
  CRISIS: 'danger',
}

/** 用于排序与比较：数值越大越严重 */
export const RISK_RANK = {
  NONE: 0,
  LOW: 1,
  MEDIUM: 2,
  HIGH: 3,
  CRISIS: 4,
}

/**
 * 预警工单状态机。
 * 流转规则与后端 RiskAlertService 完全一致，前端只做按钮禁用提示，
 * 真正的合法性校验在后端（非法流转会抛业务异常）。
 */
export const ALERT_STATUS = {
  PENDING: 'pending',
  FOLLOWING: 'following',
  REFERRED: 'referred',
  CLOSED: 'closed',
}

export const ALERT_STATUS_TEXT = {
  pending: '待处理',
  following: '干预中',
  referred: '已转介',
  closed: '已结案',
}

export const ALERT_STATUS_TAG_TYPE = {
  pending: 'danger',
  following: 'warning',
  referred: 'primary',
  closed: 'info',
}

/** 允许的下一状态；空数组表示终态 */
export const ALERT_STATUS_TRANSITIONS = {
  pending: ['following'],
  following: ['referred', 'closed'],
  referred: ['closed'],
  closed: [],
}

/** 干预记录类型 */
export const LOG_TYPE = {
  TALK: 'TALK',
  FAMILY: 'FAMILY',
  REFERRAL: 'REFERRAL',
  FOLLOWUP: 'FOLLOWUP',
}

export const LOG_TYPE_TEXT = {
  TALK: '谈心谈话',
  FAMILY: '家校沟通',
  REFERRAL: '转介',
  FOLLOWUP: '回访',
}

/**
 * 分级信息披露层级（Tiered Disclosure）。
 * 高风险才可见关键条目提示，且该字段在低中风险时后端根本不返回。
 */
export const DISCLOSE_TIER = {
  LOW: 1,
  MEDIUM: 2,
  HIGH: 3,
}

export const DISCLOSE_TIER_DESC = {
  1: '仅可见总分与风险等级',
  2: '可见总分、维度得分与历史趋势',
  3: '可见关键条目提示与转介建议（本次查看已记入审计日志）',
}

/** 风险等级 → 披露层级 */
export const RISK_TO_TIER = {
  NONE: 1,
  LOW: 1,
  MEDIUM: 2,
  HIGH: 3,
  CRISIS: 3,
}

/** 角色 */
export const ROLE = {
  STUDENT: 'student',
  COUNSELOR: 'counselor',
  /*
   * 心理老师（任务10/11）。
   *
   * 和辅导员刻意分成两个角色，而不是加一个"是否心理老师"的标记：
   * 两者的数据范围是**正交**的——辅导员按学院/年级切分，心理老师看全校；
   * 两者的动作也不同——辅导员围绕"自己班的学生"做干预，
   * 心理老师围绕"被推过来的工单 + 学生自己约的时段"做接诊。
   * 合成一个角色，SecurityConfig 里每条规则都得再判一次子类型。
   */
  PSYCH: 'psych',
}

export const ROLE_TEXT = {
  student: '学生',
  counselor: '辅导员',
  psych: '心理老师',
}

/**
 * 演示用学院列表（mock 侧）。
 *
 * ⚠️ 这是从 mock/data/colleges.js 的 COLLEGE_MAJORS 里摘出来的**五个代表学院**，
 * 不是全校清单，也不是业务数据源。真实链路里"有哪些学院"由后端
 * sys_class_option 表决定（注册页三级联动与注册校验都读它）。
 *
 * 学院清单已从原来的医学院系整体换成西华师范大学的院系结构。
 * 需要完整 23 个学院时，用 mock/data/colleges.js 的 COLLEGE_LIST。
 *
 * 目前代码里没有引用这个常量（保留是为了 mock 演示脚本可读）；
 * 新增页面若需要"学院下拉"，请用 /auth/classes 的返回值，不要用这里。
 */
export const COLLEGES = [
  '计算机学院',
  '文学院',
  '数学科学学院',
  '外国语学院',
  '法学院',
]

/**
 * 年级。以 2026 学年为基准：大一 = 2026 级，大四 = 2023 级。
 * 演示数据针对"计算机学院 2023 级（大四）"重点构造。
 */
export const GRADES = ['2023', '2024', '2025', '2026']

/** 大四 */
export const GRADE_SENIOR = '2023'
/** 大三 */
export const GRADE_JUNIOR = '2024'
/** 大一 */
export const GRADE_FRESHMAN = '2026'

/**
 * 复测冷却天数：4 个月（121 天）。
 *
 * 任务书的口径是"一年 3 次、4 个月一次"，理由写在需求文档里：间隔短于 2~3 个月会
 * 产生练习效应（记题、记答案），4 个月贴合一个学期，也给了干预起效的时间。
 *
 * 权威值在服务端 `app.assessment.retest-interval-days`（同一个数字，要改一起改）。
 * 前端这里的用途只有两处：mock 模式下模拟同一道闸门、文案里显示"121 天"。
 * ⚠️ 前端**不是**闸门——改这个常量不会让服务端放行。
 */
export const RETEST_INTERVAL_DAYS = 121

/** 年级中文名 */
export function gradeLabel(grade) {
  switch (grade) {
    case '2023':
      return '大四'
    case '2024':
      return '大三'
    case '2025':
      return '大二'
    case '2026':
      return '大一'
    default:
      return grade
  }
}
