/**
 * mock 适配器 —— **开发态真实实现**。
 *
 * 为什么用 adapter 而不是在请求拦截器里 return 假响应：
 *   请求拦截器（注入 token）与响应拦截器（统一解包 / 401 跳登录）在 adapter 方案下
 *   **照常执行**，本地 mock 与真实后端的代码路径完全一致。若在请求拦截器里短路
 *   `return Promise.resolve(...)`，两个拦截器都被跳过，结果是本地跑得通、接上后端必炸。
 *
 * ── 文件名为什么从 adapter.js 改成 adapter.dev.js ──
 * 这个模块（连同它引用的整个 mock 数据库）**绝不能进入生产产物**：
 * 里面写着演示账号 13800000011 / 13800000012 / 13800000001 与密码 '123456'，
 * 而真实后端上恰好有同名同密码的账号。打进产物等于把凭据公开。
 *
 * 保障机制不是"运行时判断开关"，而是 **vite.config.js 的 resolve.alias**：
 *   开发构建：'@/mock/adapter' → 本文件
 *   生产构建：'@/mock/adapter' → adapter.prod.js（空壳，无任何依赖）
 * 这是在**模块解析层**替换，生产构建根本不会去读本文件，
 * 因此不存在"打包器没消除干净"的可能。
 *
 * ⚠️ 不要改回用 `import.meta.env.VITE_USE_MOCK` 或 `import.meta.env.DEV`
 *    在运行时判断 —— 实测在 Rolldown 下 DEV 分支没有把 mock 摇掉，
 *    产物里依然有演示账号。运行时开关只能防"跑错分支"，防不住"代码被带走"。
 *
 * ── 关于 id 的类型 ────────────────────────────────────────────────
 * 后端 JacksonConfig 会把 Long 序列化成 String（避免 JS 大整数精度丢失），
 * 而这里原样返回 number。这是**有意为之**：前端把 id 当作不透明标识使用
 * （比较一律走 String(a) === String(b)，拼接一律走模板字符串），不做算术，
 * 因此 number / string 两种形态都能工作。若在 mock 里也强行转字符串，
 * 反而会掩盖"某处真的对 id 做了算术"这类问题。
 */

import { handleRequest } from './index'

/**
 * axios adapter 签名：接收 config，返回 Promise<response>。
 * adapter 只负责网络层；HTTP 状态码始终是 200，业务结果由信封里的 code 表达。
 */
export default async function mockAdapter(config) {
  const envelope = await handleRequest(config)

  return {
    // data 是信封（{code,msg,data}），由 request.js 的响应拦截器解包 ——
    // 与真实后端走的是同一条代码路径，这是选 adapter 方案的核心原因。
    data: envelope,
    status: 200,
    statusText: 'OK',
    // headers 给空对象而不是不写：axios 的响应对象上 headers 总是存在的，
    // 少一个字段会让某些拦截器读到 undefined 而报错。
    headers: {},
    config,
    // ⚠️ 刻意不写 request 字段。
    //    axios 的 adapter 契约里 request 是"底层请求对象"（XHR / http.ClientRequest），
    //    本适配器没有对应的真实对象。造一个假对象反而危险：某些库会去读
    //    request.res 或调用 request.abort()，拿到假对象会在运行时报出与 mock
    //    无关的错误，把排查引到错误方向。缺字段是 undefined，行为可预期。
  }
}
