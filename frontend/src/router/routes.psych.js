/**
 * 心理老师端路由（任务10 / 任务11）。
 *
 * 这一端只有一个人在岗时也需要能看清"今天几单、谁在等"，
 * 所以首页就是工作台，而不是先给一张看他今天没事干的欢迎页。
 */
const PsychLayout = () => import('@/layouts/PsychLayout.vue')

export default [
  {
    path: '/psych',
    component: PsychLayout,
    redirect: '/psych/dashboard',
    meta: { role: 'psych' },
    children: [
      {
        // 工作台 = 今天要处理的（被推来的工单 + 待确认的预约）。
        // 顺序刻意如此：一天里最需要被推到你眼前的东西排第一
        path: 'dashboard',
        name: 'psych-dashboard',
        component: () => import('@/views/psych/PsychDashboard.vue'),
        meta: { title: '工作台', icon: 'Odometer', role: 'psych' },
      },
      {
        // 排班：老师先开出可约时段，学生才有得约。
        // 它排在预约前面，是因为没有时段时预约页对学生是空的
        path: 'schedule',
        name: 'psych-schedule',
        component: () => import('@/views/psych/PsychSchedule.vue'),
        meta: { title: '我的排班', icon: 'Calendar', role: 'psych' },
      },
      {
        path: 'bookings',
        name: 'psych-bookings',
        component: () => import('@/views/psych/PsychBookings.vue'),
        meta: { title: '预约管理', icon: 'Tickets', role: 'psych' },
      },
      {
        path: 'ai',
        name: 'psych-ai',
        component: () => import('@/views/shared/AiManagement.vue'),
        meta: { title: 'AI 管理', icon: 'MagicStick', role: 'psych' },
      },
      {
        path: 'students',
        name: 'psych-students',
        component: () => import('@/views/psych/PsychStudents.vue'),
        meta: { title: '学生状态', icon: 'UserFilled', role: 'psych' },
      },
      {
        // 全校大屏（任务10）。和辅导员端的数据大屏一样留在布局内，
        // 投屏时还能切页面
        path: 'screen',
        name: 'psych-screen',
        component: () => import('@/views/psych/PsychScreen.vue'),
        meta: { title: '全校大屏', icon: 'DataAnalysis', role: 'psych' },
      },
      {
        // 心理老师端基础配置（任务12）：桌面助手（桌宠开关/缩放）+ 账号安全。
        // 与学生端共用 SettingsView，variant 让「AI 语音」「对话记忆」两块不出现——
        // 那两块讲的是学生树洞的语音与上下文，老师端没有对应功能。
        path: 'settings',
        name: 'psych-settings',
        component: () => import('@/views/student/SettingsView.vue'),
        meta: { title: '基础配置', icon: 'Setting', role: 'psych', variant: 'staff' },
      },
    ],
  },
]