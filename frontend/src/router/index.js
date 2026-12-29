import { createRouter, createWebHistory } from 'vue-router'
import { setupGuard } from './guard'
import studentRoutes from './routes.student'
import counselorRoutes from './routes.counselor'
import psychRoutes from './routes.psych'

/**
 * 路由表。
 *
 * meta 三态（守卫据此分流）：
 *   { public: true }               —— 无需登录（登录页、注册页）
 *   { role: 'student' }            —— 仅学生
 *   { role: ['student','counselor']} —— 多个角色皆可
 * 另有 { hideHeader: true } 用于答题页这类需要独占视野的页面。
 */

const routes = [
  {
    path: '/',
    name: 'root',
    redirect: '/student/home',
    meta: { public: true },
  },
  {
    path: '/login',
    name: 'login',
    component: () => import('@/views/auth/LoginView.vue'),
    meta: { title: '登录', public: true },
  },
  {
    path: '/register',
    name: 'register',
    component: () => import('@/views/auth/RegisterView.vue'),
    meta: { title: '注册', public: true },
  },
  {
    // 心理老师注册（任务10）：手机号 + 邀请码。
    // 与上面的学生注册分成两个页面而不是同一个页面里加一个"角色"下拉：
    // 字段集合不一样（这一端没有学院/年级，多一个邀请码），
    // 而且"学生注册"是这个系统最常走的入口，不该被另一个角色的字段干扰。
    path: '/psych-register',
    name: 'psych-register',
    component: () => import('@/views/auth/PsychRegister.vue'),
    meta: { title: '心理老师注册', public: true },
  },

  ...studentRoutes,
  ...counselorRoutes,
  ...psychRoutes,

  {
    path: '/:pathMatch(.*)*',
    name: 'not-found',
    component: () => import('@/views/error/NotFound.vue'),
    meta: { title: '页面不存在', public: true },
  },
]

const router = createRouter({
  history: createWebHistory(import.meta.env.BASE_URL),
  routes,
  scrollBehavior(to, from, savedPosition) {
    // 浏览器前进/后退恢复原滚动位置，其余情况回到顶部
    return savedPosition || { top: 0 }
  },
})

setupGuard(router)

router.afterEach((to) => {
  const base = '心语智护'
  document.title = to.meta?.title ? `${to.meta.title} · ${base}` : base
})

export default router
