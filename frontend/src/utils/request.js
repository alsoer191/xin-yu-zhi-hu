import axios from 'axios'
import { ElMessage } from 'element-plus'
import mockAdapter from '@/mock/adapter'

const service = axios.create({
  baseURL: '/api', // 走 vite 代理；代理会 rewrite 掉 /api，所以后端 Controller 路径不带 /api
  timeout: 15000,
})

/**
 * mock 开关。默认开启，只有显式写成 'false' 才接真实后端——
 * 这样即使忘了配 .env，前端也能独立跑起来，而不是白屏报错。
 */
if (import.meta.env.VITE_USE_MOCK !== 'false') {
  service.defaults.adapter = mockAdapter
}

// 请求拦截器：自动带上 JWT token
service.interceptors.request.use(
  (config) => {
    const token = localStorage.getItem('token')
    if (token) {
      config.headers.Authorization = `Bearer ${token}`
    }
    return config
  },
  (err) => Promise.reject(err),
)

/**
 * 未授权处理器。
 *
 * 不在这里直接 import router —— router → 守卫 → store → api → request 会形成循环依赖，
 * 表现为某个模块拿到 undefined。改为由 main.js 注册进来。
 */
let onUnauthorized = null
export function setUnauthorizedHandler(fn) {
  onUnauthorized = fn
}

let unauthorizedNotified = false

function handleUnauthorized(msg) {
  localStorage.removeItem('token')
  localStorage.removeItem('userInfo')
  // 并发请求同时 401 时只提示一次，否则会叠一屏 toast
  if (!unauthorizedNotified) {
    unauthorizedNotified = true
    ElMessage.warning(msg || '登录状态已失效，请重新登录')
    setTimeout(() => {
      unauthorizedNotified = false
    }, 1500)
  }
  if (onUnauthorized) onUnauthorized()
}

/**
 * 响应拦截器：解包后端统一信封 `{ code, msg, data }`。
 *
 * 约定：**业务码非 200 一律 reject**，让调用方用 try/catch 处理；
 * 页面里因此不需要写 `if (res.code === 200)`。这是全站唯一的解包点。
 */
service.interceptors.response.use(
  (res) => {
    const body = res.data

    // 后端可能就是返回了裸数据（如下载流），原样透传
    if (!body || typeof body !== 'object' || !('code' in body)) {
      return body
    }

    if (body.code === 200) {
      return body.data
    }

    if (body.code === 401) {
      handleUnauthorized(body.msg)
      return Promise.reject(new Error(body.msg || '未登录'))
    }

    // 业务异常：提示但不吞掉，同时把 msg 抛出去给调用方做局部处理
    if (!res.config?.silent) {
      ElMessage.error(body.msg || '操作失败')
    }
    const error = new Error(body.msg || '操作失败')
    error.code = body.code
    return Promise.reject(error)
  },
  (err) => {
    // 到这里是网络层错误：超时、断网、后端没起
    const msg =
      err.code === 'ECONNABORTED'
        ? '请求超时，请稍后重试'
        : '网络异常，请确认后端服务已启动'
    if (!err.config?.silent) {
      ElMessage.error(msg)
    }
    console.error('接口请求异常：', err)
    return Promise.reject(err)
  },
)

export default service
