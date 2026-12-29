/**
 * 辅导员端路由。
 *
 * 数据大屏（DataScreen）刻意不套布局：它要独占整屏、深色背景，
 * 套上侧边栏就变成"报表页"而不是"驾驶舱"了。
 */

const CounselorLayout = () => import('@/layouts/CounselorLayout.vue')

export default [
  {
    path: '/counselor',
    component: CounselorLayout,
    redirect: '/counselor/dashboard',
    meta: { role: 'counselor' },
    children: [
      {
        path: 'dashboard',
        name: 'counselor-dashboard',
        component: () => import('@/views/counselor/CounselorDashboard.vue'),
        meta: { title: '工作台', icon: 'Odometer', role: 'counselor' },
      },
      {
        path: 'alerts',
        name: 'counselor-alerts',
        component: () => import('@/views/counselor/AlertBoard.vue'),
        meta: { title: '预警看板', icon: 'Warning', role: 'counselor' },
      },
      {
        // 放在「学生档案」之前：班级是辅导员的自然入口（他手里拿的是"我管的班"
        // 这个概念），学生档案是从班级点进去的下一层
        path: 'classes',
        name: 'counselor-classes',
        component: () => import('@/views/counselor/ClassOverview.vue'),
        meta: { title: '班级总览', icon: 'School', role: 'counselor' },
      },
      {
        // AI 管理（任务9）：与心理老师端共用同一个组件，
        // 挑人范围由后端 `/ai/counsel/students` 按角色分流
        path: 'ai',
        name: 'counselor-ai',
        component: () => import('@/views/shared/AiManagement.vue'),
        meta: { title: 'AI 管理', icon: 'MagicStick', role: 'counselor' },
      },
      {
        path: 'students',
        name: 'counselor-students',
        component: () => import('@/views/counselor/StudentList.vue'),
        meta: { title: '学生档案', icon: 'UserFilled', role: 'counselor' },
      },
      {
        // 辅导员端基础配置（任务12）：桌面助手 + 账号安全。
        // 与学生端共用 SettingsView，靠 variant 隐掉树洞语境的「AI 语音」「对话记忆」——
        // 辅导员不用 AI 树洞，给他看"朗读音色""下次打开还能接着上次聊"只会困惑。
        path: 'settings',
        name: 'counselor-settings',
        component: () => import('@/views/student/SettingsView.vue'),
        meta: { title: '基础配置', icon: 'Setting', role: 'counselor' },
      },
      {
        // 数据大屏做成深色整屏铺满内容区，但**仍然留在布局内**：
        // 它需要能从侧边栏点到，也需要能一键退出。为了"全屏感"而把它移到布局外，
        // 代价是投屏演示时无法切换页面，不划算。
        path: 'screen',
        name: 'counselor-screen',
        component: () => import('@/views/counselor/DataScreen.vue'),
        meta: { title: '数据大屏', icon: 'DataAnalysis', role: 'counselor' },
      },
    ],
  },

  // 干预工作台：从预警看板点进来。不套布局是因为它横向要放两栏
  // （评估详情 + 干预记录），侧边栏会挤掉本来就不够的表格宽度。
  {
    path: '/counselor/alerts/:id',
    name: 'intervention-workbench',
    component: () => import('@/views/counselor/InterventionWorkbench.vue'),
    meta: { title: '干预工作台', role: 'counselor' },
  },
]
