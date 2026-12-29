import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import * as authApi from '@/api/auth'
import { ROLE } from '@/utils/constants'

const TOKEN_KEY = 'token'
const USER_KEY = 'userInfo'

function readUser() {
  try {
    const raw = localStorage.getItem(USER_KEY)
    return raw ? JSON.parse(raw) : null
  } catch {
    return null
  }
}

/**
 * 登录用户。
 *
 * ⚠️ 这里存的 role / college / grade **只用于前端分流与展示**，不是安全边界。
 * 真正的数据隔离在后端：SQL 的 where 条件全部由服务端从 JWT 里取范围拼装，
 * 前端即使把 college 改成别的学院，返回的数据也不会变。答辩时要主动讲清这个区分。
 */
export const useUserStore = defineStore('user', () => {
  const token = ref(localStorage.getItem(TOKEN_KEY) || '')
  const userInfo = ref(readUser())

  const isLogin = computed(() => Boolean(token.value))
  const role = computed(() => userInfo.value?.role || '')
  const isStudent = computed(() => role.value === ROLE.STUDENT)
  const isCounselor = computed(() => role.value === ROLE.COUNSELOR)
  const isPsych = computed(() => role.value === ROLE.PSYCH)

  /** 辅导员的数据管辖范围（学生端为 undefined，后端 ScopeHelper 会忽略） */
  const scope = computed(() => ({
    college: userInfo.value?.college || null,
    grade: userInfo.value?.grade || null,
  }))

  const displayName = computed(() => userInfo.value?.realName || userInfo.value?.username || '未登录')

  function setSession({ token: newToken, userInfo: info }) {
    token.value = newToken
    userInfo.value = info
    localStorage.setItem(TOKEN_KEY, newToken)
    localStorage.setItem(USER_KEY, JSON.stringify(info))
  }

  function clear() {
    token.value = ''
    userInfo.value = null
    localStorage.removeItem(TOKEN_KEY)
    localStorage.removeItem(USER_KEY)
  }

  async function login(payload) {
    const data = await authApi.login(payload)
    setSession(data)
    return data
  }

  async function register(payload) {
    const data = await authApi.register(payload)
    setSession(data)
    return data
  }

  /**
   * 辅导员注册（与 {@link register} 同构：注册即登录）。
   *
   * 邀请码必填（后端比对固定口令），但它只是演示口令、不是准入控制 ——
   * 代价写在 {@link authApi.counselorRegister} 的注释里。
   */
  async function registerCounselor(payload) {
    const data = await authApi.counselorRegister(payload)
    setSession(data)
    return data
  }

  /** 刷新页面后用 token 换回用户信息，顺带校验 token 是否还有效 */
  async function fetchMe() {
    if (!token.value) return null
    try {
      const info = await authApi.getMe()
      userInfo.value = info
      localStorage.setItem(USER_KEY, JSON.stringify(info))
      return info
    } catch {
      // token 失效：清掉，让守卫把人送去登录页
      clear()
      return null
    }
  }

  async function logout() {
    try {
      await authApi.logout()
    } catch {
      // 后端不可达也要能退出，不能被网络问题卡在登录态
    }
    clear()
  }

  return {
    token,
    userInfo,
    isLogin,
    role,
    isStudent,
    isCounselor,
    isPsych,
    scope,
    displayName,
    setSession,
    clear,
    login,
    register,
    registerCounselor,
    fetchMe,
    logout,
  }
})
