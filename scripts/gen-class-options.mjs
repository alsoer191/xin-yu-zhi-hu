/**
 * 西华师范大学院系结构 → sys_class_option 种子 SQL 生成器。
 *
 * 为什么用脚本生成而不是手写 INSERT：
 *   23 个学院 × 约 90 个专业 × 4 个年级 = 624 行。手写既写不完、改不动，
 *   而且"每届几个班"这类信息以后一定会调整——放在下面的数组里改一个数字，
 *   重跑一次就得到新的 SQL，比在 624 行 VALUES 里找一个数字可靠得多。
 *
 * 用法：node gen-class-options.mjs
 * 产物：
 *   D:\springBoot\xinyu-zhi-hu-backend\sql\70_class_option.sql
 *
 * ── 数据来源 ──
 * 院系/专业清单与"每届开班数"由用户提供（西华师范大学实际院系结构）。
 * 给出的都是一个区间（如"数学师范每届 5~7 班"），这里统一取**区间中值**，
 * 并在 majors 数组的第三个字段写下取值，方便以后按实际招生计划微调。
 *
 * ── 一个刻意的简化 ──
 * 四个年级（2023~2026）每个学院都用同一套专业与班数。
 * 真实情况里"拟停招"的专业在 2026 级就不该开班，但那需要逐专业标注入学年份，
 * 而注册页的用途是"让人能选到自己所在的班"——多给几个选项的代价只是列表长，
 * 漏给一个选项的代价是那个班的学生注册不了。所以这里选择**宁多勿漏**。
 */

import { mkdirSync, writeFileSync } from 'node:fs'

/** 覆盖的年级。注册页的年级下拉是从选项里派生的，这里没有的年级就不会出现 */
const GRADES = ['2023', '2024', '2025', '2026']

/**
 * 学院 → 专业 → 每届班数
 *
 * 第三个字段是「每届班数」，来源于用户给出的区间取中值：
 *   "汉语言文学师范每届 6~8 班" → 7
 *   "新闻 3 班，网新 2 班，播音 4 班，戏文 1 班" → 3 / 2 / 4 / 1（给定确定值）
 */
const COLLEGES = [
  {
    college: '马克思主义学院',
    majors: [
      ['思想政治教育（师范）', 5], // "每届一般 4~6 个本科班" → 5
    ],
  },
  {
    college: '文学院',
    majors: [
      ['汉语言文学（师范）', 7], // 6~8
      ['汉语国际教育（师范）', 2],
      ['秘书学', 2],
    ],
  },
  {
    college: '历史文化学院（考古文博学院）',
    majors: [
      ['历史学（师范）', 4], // 3~4
      ['考古学', 2], // 1~2
      ['文化遗产', 2], // 1~2
    ],
  },
  {
    college: '新闻传播学院',
    majors: [
      ['新闻学', 3],
      ['网络与新媒体', 2],
      ['播音与主持艺术', 4],
      ['戏剧影视文学', 1],
    ],
  },
  {
    college: '外国语学院',
    majors: [
      ['英语（师范）', 8],
      ['翻译', 2],
      ['日语', 2], // 1~2
      ['俄语', 2], // 1~2
      // 商务英语（拟停招）：2021 级曾开 3 班。拟停招不等于已停招，
      // 在读学生仍需能选到自己的班，所以保留
      ['商务英语', 3],
    ],
  },
  {
    college: '政治与行政学院',
    majors: [
      ['政治学与行政学', 2], // 1~2
      ['行政管理', 2], // 1~2
    ],
  },
  {
    college: '法学院',
    majors: [
      ['法学', 4], // 3~4
    ],
  },
  {
    college: '管理学院',
    majors: [
      ['人力资源管理', 3],
      ['劳动与社会保障', 2], // 1~2
      ['土地资源管理', 2], // 1~2
      ['健康服务与管理', 2], // 1~2
      ['公共事业管理', 2], // 拟停招，同学籍库保留策略
    ],
  },
  {
    college: '商学院',
    majors: [
      ['经济学', 2],
      ['市场营销', 2],
      ['会计学', 4], // 3~4
      ['财务管理', 4], // 3~4
      ['国际经济与贸易', 2],
    ],
  },
  {
    college: '学前与初等教育学院',
    majors: [
      ['小学教育（师范）', 5], // 4~6
      ['学前教育（师范）', 4], // 3~4
    ],
  },
  {
    college: '教育学院',
    majors: [
      ['教育学（师范）', 2],
      ['心理学（师范）', 3],
      ['特殊教育（师范）', 2],
    ],
  },
  {
    college: '数学科学学院',
    majors: [
      ['数学与应用数学（师范）', 6], // 5~7
      ['信息与计算科学', 2], // 1~2
      ['统计学', 2], // 1~2
      ['人工智能', 2], // 1~2
    ],
  },
  {
    college: '物理与天文学院',
    majors: [
      ['物理学（师范）', 4], // 3~4
      ['天文学', 2], // 1~2
      ['材料物理', 2], // 1~2
      ['氢能科学与工程', 1], // 新备案，暂无参考，按 1 班给
    ],
  },
  {
    college: '化学化工学院',
    majors: [
      ['化学（师范）', 4],
      ['应用化学', 2],
      ['环境工程', 1], // "部分年份"开办，按 1 班给
      ['材料化学', 2],
    ],
  },
  {
    college: '生命科学学院',
    majors: [
      ['生物科学（师范）', 4], // 3~4
      ['生物技术', 2], // 1~2
      ['园林', 2], // 拟停招，保留
      ['野生动物与自然保护区管理', 2], // 1~2
    ],
  },
  {
    college: '地理科学学院',
    majors: [
      ['地理科学（师范）', 3],
      ['人文地理与城乡规划', 2],
      ['测绘工程', 1], // 拟停招
      ['水土保持与荒漠化防治', 1], // 新增
    ],
  },
  {
    college: '计算机学院',
    majors: [
      ['计算机科学与技术', 4], // 3~4
      ['软件工程', 4], // 3~4
      ['网络空间安全', 2], // 1~2
      ['智能科学与技术', 1], // 新增
    ],
  },
  {
    college: '电子信息工程学院',
    majors: [
      ['电子信息工程', 3],
      ['电子信息科学与技术', 2], // 1~2
      ['飞行器控制与信息工程', 2], // 1~2
      ['应用电子技术教育', 2], // 拟停招，保留
    ],
  },
  {
    college: '环境科学与工程学院',
    majors: [
      ['环境科学', 2], // 1~2
      ['环境生态工程', 2], // 1~2
    ],
  },
  {
    college: '体育学院',
    majors: [
      ['体育教育（师范）', 5], // 4~5
      ['运动训练', 3], // 单独招生 2~3
      ['武术与民族传统体育', 1],
      ['社会体育指导与管理', 1], // 拟停招
    ],
  },
  {
    college: '美术学院',
    majors: [
      ['美术学（师范）', 3], // 2~3
      ['视觉传达设计', 2], // 1~2
      ['环境设计', 2], // 1~2
      ['绘画', 2], // 1~2
      ['中国画', 1],
      ['服装与服饰设计', 1],
    ],
  },
  {
    college: '书法学院',
    majors: [['书法学', 1]],
  },
  {
    college: '音乐舞蹈学院',
    majors: [
      ['音乐学（师范）', 3], // 2~3
      ['音乐表演', 2], // 1~2
      ['舞蹈学', 1],
      ['舞蹈表演', 1],
    ],
  },
]

/** SQL 字符串字面量转义：单引号翻倍。专业名里有（）这类全角字符，不需要处理 */
const q = (s) => `N'${String(s).replace(/'/g, "''")}'`

/** 年级后两位：2026 → 26 */
const gradeSuffix = (grade) => grade.slice(-2)

/** 生成班级名：软件工程 + 26 + 03 + 班 → 软件工程2603班（班号补到两位） */
function className(majorName, grade, index) {
  // 专业名里的（师范）要留在班级名里，学籍库里现有数据也是这个形式
  // （如"临床医学2601班"），保持一致
  return `${majorName}${gradeSuffix(grade)}${String(index).padStart(2, '0')}班`
}

const rows = []
for (const { college, majors } of COLLEGES) {
  for (const grade of GRADES) {
    for (const [majorName, classCount] of majors) {
      for (let i = 1; i <= classCount; i++) {
        rows.push({
          college,
          major: majorName,
          grade,
          className: className(majorName, grade, i),
        })
      }
    }
  }
}

const perGrade = rows.length / GRADES.length
console.log(`学院 ${COLLEGES.length} 个`)
console.log(`专业 ${COLLEGES.reduce((n, c) => n + c.majors.length, 0)} 个`)
console.log(`每届班级 ${perGrade} 个`)
console.log(`年级 ${GRADES.length} 个`)
console.log(`总选项 ${rows.length} 条`)

/* ── 生成 SQL ── */

const values = rows
  .map(
    (r) =>
      `    (${q(r.college)}, ${q(r.major)}, ${q(r.grade)}, ${q(r.className)}, 0, 0)`,
  )
  .join(',\n')

const sql = `/* ============================================================================
   心语智护 —— 注册页班级选项参考表　70_class_option.sql

   ⚠️ 本文件由 scripts/gen-class-options.mjs **自动生成**，不要手工编辑。
      要调整院系/专业/班数，改那个脚本里的 COLLEGES 数组后重新生成：
          node scripts/gen-class-options.mjs

   ── 为什么单独建一张表，而不是往 sys_student_info 里塞占位学生 ──
   sys_student_info 同时是「辅导员的学生档案」数据源与工作台计数口径之一。
   为了给注册页凑出下拉选项而往里写 ${rows.length} 条编造的学生，
   会让工作台显示"管辖学生数 700+"、学生档案里出现一屏假名字。
   而"学校开了哪些班"与"实际有哪些学生"本来就是两件事，分开存就没有这个副作用。

   ── 字段说明 ──
   college / major / grade / class_name 是注册页三级联动所需的四元组
   （学院 → 年级 → 班级，专业作为附带展示字段）。
   重跑本脚本是幂等的：唯一键冲突的行会被跳过，不会产生重复。

   生成规模：${COLLEGES.length} 个学院 · ${COLLEGES.reduce((n, c) => n + c.majors.length, 0)} 个专业 ·
             ${GRADES.join('/')} 共 ${GRADES.length} 个年级 · 每届 ${perGrade} 个班 · 合计 ${rows.length} 条

   执行：sqlcmd -S "localhost,1433" -U sa -P *** -C -d db_xinyu_zhi_hu -f 65001 -b -i 70_class_option.sql
   ============================================================================ */

SET NOCOUNT ON;
GO

USE [db_xinyu_zhi_hu];
GO

/* ── 建表 ──
   deleted 列是为了与全库一致（MyBatis-Plus 全局配了 logic-delete-field: deleted，
   实体带上这个字段后，查询会自动追加 deleted = 0，不需要额外注解）。 */
IF OBJECT_ID(N'sys_class_option', N'U') IS NULL
BEGIN
    CREATE TABLE sys_class_option (
        id          BIGINT        IDENTITY(1,1) NOT NULL,
        college     NVARCHAR(100) NOT NULL,
        major       NVARCHAR(100) NULL,
        grade       NVARCHAR(40)  NOT NULL,
        class_name  NVARCHAR(100) NOT NULL,
        sort_no     INT           NOT NULL CONSTRAINT DF_class_option_sort  DEFAULT (0),
        deleted     BIT           NOT NULL CONSTRAINT DF_class_option_deleted DEFAULT (0),
        CONSTRAINT PK_sys_class_option PRIMARY KEY (id),
        /* 唯一键让重跑脚本幂等：重复插入会被下面的 NOT EXISTS 挡掉，
           万一漏挡也会在这里报错而不是静默写进两份 */
        CONSTRAINT UQ_class_option UNIQUE (college, grade, class_name)
    );
    PRINT N'已创建表 sys_class_option';
END
ELSE
    PRINT N'表 sys_class_option 已存在，跳过建表';
GO

/* ── 索引 ──
   /auth/classes 是按 college + grade 分组取班级，
   /counselor/classes 也会按学院过滤，所以这两个方向各给一个索引。 */
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = 'idx_class_option_scope')
    CREATE NONCLUSTERED INDEX idx_class_option_scope
        ON sys_class_option (college, grade, class_name);
GO

/* ── 种子数据 ──
   用 NOT EXISTS 而不是直接 INSERT：重跑时跳过已存在的行，不报错、不重复。 */
INSERT INTO sys_class_option (college, major, grade, class_name, sort_no, deleted)
SELECT v.college, v.major, v.grade, v.class_name, v.sort_no, v.deleted
  FROM (VALUES
${values}
       ) AS v (college, major, grade, class_name, sort_no, deleted)
 WHERE NOT EXISTS (
        SELECT 1 FROM sys_class_option t
         WHERE t.college = v.college AND t.grade = v.grade AND t.class_name = v.class_name
       );
GO

/* ── 自检 ── */
SELECT COUNT(*) AS 选项总数,
       COUNT(DISTINCT college) AS 学院数,
       COUNT(DISTINCT major) AS 专业数,
       COUNT(DISTINCT grade) AS 年级数
  FROM sys_class_option
 WHERE deleted = 0;
GO

SELECT grade AS 年级, COUNT(*) AS 班级数
  FROM sys_class_option
 WHERE deleted = 0
 GROUP BY grade
 ORDER BY grade;
GO

SELECT TOP 5 college AS 学院, major AS 专业, grade AS 年级, class_name AS 班级
  FROM sys_class_option
 WHERE deleted = 0
 ORDER BY college, grade, class_name;
GO
`

const outDir = 'D:\\springBoot\\xinyu-zhi-hu-backend\\sql'
mkdirSync(outDir, { recursive: true })
const outFile = `${outDir}\\70_class_option.sql`
writeFileSync(outFile, sql, 'utf8')
console.log(`\n已写出: ${outFile}`)
