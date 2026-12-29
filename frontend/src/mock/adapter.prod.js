/**
 * mock 适配器 —— **生产构建的空壳**。
 *
 * ── 这个文件存在的唯一目的 ──
 * 生产构建里 `@/mock/adapter` 被 vite.config.js 的 resolve.alias 指到这里，
 * 于是整个 `src/mock/` 目录（mock 数据库、演示账号、明文密码 '123456'、
 * 以及"辅导员能看全院工单"的假逻辑）**根本不会被解析，更不会进入产物**。
 *
 * ── 为什么不能省掉这个文件、直接 alias 到空字符串 ──
 * request.js 里是：
 *     import mockAdapter from '@/mock/adapter'
 *     if (import.meta.env.VITE_USE_MOCK !== 'false') {
 *       service.defaults.adapter = mockAdapter
 *     }
 * import 语句在打包期就必须解析成功，alias 指向不存在的模块会直接构建失败。
 * 所以必须有一个**真实的模块**作为落点。
 *
 * ── 为什么导出一个会抛错的函数，而不是 `export default null` ──
 * 若导出 null，一旦有人误把 VITE_USE_MOCK 配成非 'false'，axios 的
 * `defaults.adapter` 会被赋成 null —— 表现是**所有请求静默失败**，
 * 控制台没有明确线索，比直接抛错难查得多。
 * 导出这个函数则保证：真被挂上时，请求会明确报错并指出原因。
 */

/** 生产构建下不应被使用；被使用时明确报错，而不是静默失败。 */
export default function mockAdapterDisabled(config) {
  const method = (config?.method || 'get').toUpperCase()
  const url = config?.url || '(未知)'
  return Promise.reject(
    new Error(
      `mock 适配器在生产构建中不可用（${method} ${url}）。` +
        '本构建走真实后端；如需本地 mock，请运行 npm run dev。',
    ),
  )
}
