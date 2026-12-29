import { ROLE } from '@/utils/constants'

/** 未登录时按角色决定首页，避免多套角色共用一条 redirect 逻辑 */
const HOME = {
  [ROLE.STUDENT]: '/student/home',
  [ROLE.COUNSELOR]: '/counselor/dashboard',
  [ROLE.PSYCH]: '/psych/dashboard',
}

/**
 * 路由守卫（RBAC）。
 *
 * ⚠️ 三点必须做对，否则会踩坑：
 *
 * 1. `useUserStore()` 必须写在**回调函数体内**。写到模块顶层会抛
 *    "getActivePinia() was called but there was no active Pinia" ——
 *    因为 main.js 里 `app.use(createPinia())` 晚于 router 模块被 import。
 *
 * 2. pinia 必须先于 router 安装（当前 main.js 已是此顺序）。
 *
 * 3. 这是 **UX 层分流，不是安全边界**。真正的数据隔离在后端 SQL：
 *    where 条件全部由服务端从 JWT 取范围拼装。答辩时要主动说明这个区分，
 *    否则评委会以为你在用前端做权限控制。
 */
export function setupGuard(router) {
  router.beforeEach(async (to) => {
    // 动态 import 拿 store，进一步避免模块循环依赖
    const { useUserStore } = await import('@/stores/user')
    const userStore = useUserStore()

    // 有 token 但没用户信息（刷新页面）→ 用 token 换一次用户信息
    if (userStore.token && !userStore.userInfo) {
      await userStore.fetchMe()
    }

    const isPublic = to.meta?.public === true

    if (isPublic) {
      // 已登录还去登录/注册页 → 直接送回首页，避免"登录成功又看到登录页"
      if (userStore.isLogin && to.name !== 'not-found') {
        return HOME[userStore.role] || '/student/home'
      }
      return true
    }

    if (!userStore.isLogin) {
      return { name: 'login', query: to.fullPath === '/' ? {} : { redirect: to.fullPath } }
    }

    const allow = to.meta?.role
    if (allow && !(Array.isArray(allow) ? allow : [allow]).includes(userStore.role)) {
      // 角色不匹配：送到该角色自己的首页，而不是 404——
      // 学生误点辅导员的链接时，"回到我的首页"比"页面不存在"更合理
      return HOME[userStore.role] || '/student/home'
    }

    return true
  })
}
