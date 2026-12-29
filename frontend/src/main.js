import { createApp } from 'vue'
import { createPinia } from 'pinia'
import ElementPlus from 'element-plus'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import * as ElementPlusIconsVue from '@element-plus/icons-vue'

import App from './App.vue'
import router from './router'
import { setUnauthorizedHandler } from './utils/request'

import 'element-plus/dist/index.css'
import './assets/main.css'

const app = createApp(App)

// ⚠️ 顺序要求：pinia 必须先于 router 安装。
// 路由守卫里会调 useUserStore()，若 pinia 尚未安装会抛
// "getActivePinia() was called but there was no active Pinia"。
app.use(createPinia())
app.use(router)

// 中文语言包在安装时传入，而不是在 App.vue 里包一层 el-config-provider：
// 少一层组件包裹，日期选择器/分页/表格的文案也统一走同一处。
app.use(ElementPlus, { locale: zhCn })

/**
 * 图标按需注册。
 *
 * 不做 `app.use(ElementPlusIconsVue)` 全量注册：那会把 2000+ 个图标组件
 * 全部塞进构建产物，也让 <component :is="'ElIconXxx'"> 这类写法失去拼写检查。
 * 下面的清单是全部页面实际用到的图标，新增图标请显式登记在这里。
 */
const ICONS = [
  // 导航
  'HomeFilled', 'DocumentChecked', 'Clock', 'User', 'ChatDotRound',
  'Odometer', 'Warning', 'UserFilled', 'DataAnalysis',
  // 布局与操作
  'Fold', 'Expand', 'Menu', 'Bell', 'SwitchButton', 'FullScreen', 'Refresh', 'Search',
  'Plus', 'Edit', 'View', 'Download', 'Back', 'ArrowLeft', 'ArrowRight',
  'Check', 'Close', 'Select',
  // 状态与提示
  'InfoFilled', 'WarningFilled', 'CircleCheck', 'CircleClose', 'QuestionFilled', 'Loading',
  // 业务
  'TrendCharts', 'Histogram', 'PieChart', 'DataLine', 'MagicStick',
  'Reading', 'FirstAidKit', 'School', 'Calendar', 'Lock', 'Avatar', 'Star',
  'Phone', 'Message', 'Tickets', 'Notebook', 'Aim',
  // 语音与环境音（AI 树洞输入栏、设置页的音色/语速）
  // 这三个原先只在 AiPlaceholder.vue 里写成 <Headset /> / <component :is="'Microphone'" />，
  // 但从没登记进这份白名单，运行时渲染成空标签 —— 图标位置是空的，按钮看起来像被吞掉了。
  'Microphone', 'Mute', 'Headset',
]

for (const name of ICONS) {
  const icon = ElementPlusIconsVue[name]
  if (icon) {
    app.component(name, icon)
  } else {
    // 拼错的名字不会静默变成空白图标——本地启动就能在控制台看到
    console.warn(`[main] 图标 ${name} 不存在，请检查 @element-plus/icons-vue 的导出名`)
  }
}

/**
 * 401 统一出口。
 * request.js 不直接 import router（会形成 router → guard → store → api → request 的循环依赖），
 * 改由这里注册回调。
 */
setUnauthorizedHandler(() => {
  const current = router.currentRoute.value
  if (current.name === 'login') return
  router.replace({ name: 'login', query: { redirect: current.fullPath } })
})

app.mount('#app')
