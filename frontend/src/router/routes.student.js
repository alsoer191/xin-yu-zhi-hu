/**
 * 学生端路由。
 *
 * 布局（StudentLayout）作为父路由，子路由渲染进它的 <router-view/>，
 * 这样从首页切到测评中心时侧边栏不会重建、滚动位置不丢。
 * 测评作答页是例外——它要独占视野，故挂在布局之外。
 *
 * ⚠️ **这里的 children 顺序就是侧边栏顺序**（StudentLayout 从本文件派生菜单），
 * 而且**只有带 meta.icon 的才会出现在菜单里**。所以：
 *   - 「测评报告」故意不给 icon —— 它只能从「测评记录」里点开，
 *     单独留一个菜单项会让学生以为可以空着进入；
 *   - 新增页面时想清楚它在侧边栏的位置，再决定插在哪一条前后。
 */

const StudentLayout = () => import('@/layouts/StudentLayout.vue')

export default [
  {
    path: '/student',
    component: StudentLayout,
    redirect: '/student/home',
    meta: { role: 'student' },
    children: [
      {
        path: 'home',
        name: 'student-home',
        component: () => import('@/views/student/StudentHome.vue'),
        meta: { title: '首页', icon: 'HomeFilled', role: 'student' },
      },
      {
        path: 'assessment',
        name: 'student-assessment',
        component: () => import('@/views/student/AssessmentCenter.vue'),
        meta: { title: '心理测评', icon: 'DocumentChecked', role: 'student' },
      },
      {
        path: 'history',
        name: 'student-history',
        component: () => import('@/views/student/AssessmentHistory.vue'),
        meta: { title: '测评记录', icon: 'Clock', role: 'student' },
      },
      {
        // 预约心理老师（任务9）。紧跟在测评记录之后：
        // 学生翻完自己最近几次的分数、觉得"好像不太对"，下一步最想做的就是找人聊聊。
        path: 'booking',
        name: 'student-booking',
        component: () => import('@/views/student/BookingView.vue'),
        meta: { title: '预约老师', icon: 'Calendar', role: 'student' },
      },
      {
        // 日常打卡（任务8）。叫"打卡"而不是"情绪打卡"：
        // 它不只是记情绪（还有睡眠、人际、状态标签），而且"日常"两个字更像习惯而不是任务。
        path: 'mood',
        name: 'student-mood',
        component: () => import('@/views/student/MoodCheckin.vue'),
        meta: { title: '日常打卡', icon: 'Sunny', role: 'student' },
      },
      {
        // 年度年报：一年翻一次的东西，放在日常记录之后。
        // 它只读不写（AI 那段也要用户点一下才生成），所以没有 hideHeader 之类的特殊处理。
        path: 'annual',
        name: 'student-annual',
        component: () => import('@/views/student/AnnualReport.vue'),
        meta: { title: '年度年报', icon: 'TrendCharts', role: 'student' },
      },
      {
        // 结果页挂在布局内：报告是"可回看"的内容，用户需要能直接切到别的页面，
        // 而不是只能按返回键。与答题页的处理刻意不同。
        // 不给 icon：只在「测评记录」里点开，不单独占一个菜单项。
        path: 'assessment/result/:sessionId',
        name: 'assessment-result',
        component: () => import('@/views/student/AssessmentResult.vue'),
        meta: { title: '测评报告', role: 'student' },
      },
      {
        path: 'ai',
        name: 'student-ai',
        component: () => import('@/views/student/AiPlaceholder.vue'),
        meta: { title: 'AI 树洞', icon: 'ChatDotRound', role: 'student' },
      },
      {
        path: 'profile',
        name: 'student-profile',
        component: () => import('@/views/student/ProfileView.vue'),
        meta: { title: '个人中心', icon: 'User', role: 'student' },
      },
      {
        // 基础配置（任务12）。放在侧边栏而不是塞进个人中心：
        // 这六项里"桌宠大小""语音输入"是高频微调的东西，藏在二级页面里没人找得到；
        // 而"密码重置"又确实是低频操作 —— 一个页面同时容纳高频与低频，
        // 靠分组隔开（桌面助手 / AI 语音 / 对话记忆 / 账号安全），而不是靠层级隔开。
        path: 'settings',
        name: 'student-settings',
        component: () => import('@/views/student/SettingsView.vue'),
        meta: { title: '基础配置', icon: 'Setting', role: 'student' },
      },
      {
        // 常见问题：测评报告尾部的提示词跳到这里（带 ?q=<id> 定位到具体一条）。
        // 也放进侧栏 —— 报告之外想到"分数怎么看""会不会进档案"时，应该有个固定入口，
        // 而不是只能回到某一份报告里找。
        path: 'faq',
        name: 'student-faq',
        component: () => import('@/views/student/FaqView.vue'),
        meta: { title: '常见问题', icon: 'QuestionFilled', role: 'student' },
      },
    ],
  },

  // 答题页：独立占屏，不套布局。
  // 三级筛查是"一口气答完"的场景，侧边栏和顶栏只会分散注意力，
  // 也避免用户在答到一半时点走。这是唯一放在布局外的学生端页面。
  {
    path: '/student/assessment/run',
    name: 'assessment-run',
    component: () => import('@/views/student/AssessmentRun.vue'),
    meta: { title: '正在测评', role: 'student', hideHeader: true },
  },
]