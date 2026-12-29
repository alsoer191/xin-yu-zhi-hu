/**
 * Mock 路由分发。
 *
 * 路由表直接复用 handlers.js 里的 `'METHOD /path'` 键，用 `{name}` 占位路径参数。
 * 刻意做得很小：没有正则回溯、没有中间件链——mock 只是让前端脱离后端跑起来，
 * 不是要造一个 Express。真正的路由、鉴权、参数校验在后端。
 */

import { handlers, MockBizError } from './handlers'
import { randomLatency } from './latency'

/** 把 'GET /alert/{id}/detail' 编译成可匹配的分段 */
function compile(key) {
  const [method, path] = key.split(' ')
  return {
    method,
    path,
    segments: path.split('/').filter(Boolean),
  }
}

const ROUTES = Object.entries(handlers).map(([key, handler]) => ({ ...compile(key), handler }))

/** 逐段比对，同时抽出路径参数 */
function matchRoute(method, pathname) {
  const target = pathname.split('/').filter(Boolean)

  for (const route of ROUTES) {
    if (route.method !== method) continue
    if (route.segments.length !== target.length) continue

    const params = {}
    let ok = true
    for (let i = 0; i < route.segments.length; i += 1) {
      const seg = route.segments[i]
      if (seg.startsWith('{') && seg.endsWith('}')) {
        params[seg.slice(1, -1)] = decodeURIComponent(target[i])
      } else if (seg !== target[i]) {
        ok = false
        break
      }
    }
    if (ok) return { route, params }
  }
  return null
}

/** 从 axios config 中还原出裸路径（baseURL 为 /api，这里要剥掉） */
function resolvePath(config) {
  let url = config.url || ''
  const base = config.baseURL || ''
  if (base && url.startsWith(base)) url = url.slice(base.length)
  // 去掉 query string，参数统一从 config.params 拿
  return url.split('?')[0]
}

/** 解析请求体：axios 在 post 时可能已把对象 JSON 化 */
function resolveBody(config) {
  const data = config.data
  if (data == null) return null
  if (typeof data === 'string') {
    try {
      return JSON.parse(data)
    } catch {
      return null
    }
  }
  return data
}

/**
 * 分发一次请求，返回统一信封 `{code, msg, data}`。
 * 注意：这里**不抛异常**，业务异常也被转成信封（与后端 GlobalExceptionHandler 一致），
 * 由 request.js 的响应拦截器统一决定是否 reject。
 */
export async function dispatch(config) {
  const method = (config.method || 'get').toUpperCase()
  const pathname = resolvePath(config)
  // 路径参数与查询参数合并：handler 里统一用 params.xxx 取
  const query = { ...config.params }

  const matched = matchRoute(method, pathname)
  if (!matched) {
    return {
      code: 404,
      msg: `Mock 未实现的接口：${method} ${pathname}`,
      data: null,
    }
  }

  const { route, params } = matched
  const ctx = {
    config,
    body: resolveBody(config),
    params: { ...params, ...query },
    query,
    pathParams: params,
  }

  try {
    const result = await route.handler(ctx)
    return result
  } catch (err) {
    if (err instanceof MockBizError) {
      return { code: err.code, msg: err.message, data: null }
    }
    // 未预期的错误照实抛出，方便在控制台看到堆栈——不要静默吞掉
    console.error(`[mock] ${method} ${pathname} 处理失败：`, err)
    return { code: 500, msg: err?.message || 'Mock 处理器内部错误', data: null }
  }
}

/** 供适配器调用：加延迟 + 分发 */
export async function handleRequest(config) {
  await randomLatency()
  return dispatch(config)
}

export default { dispatch, handleRequest }
