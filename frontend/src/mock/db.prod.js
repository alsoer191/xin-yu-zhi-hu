/**
 * `@/mock/db` 的**生产构建替身**。
 *
 * ── 为什么需要它 ──
 * ProfileView 的"演示工具"面板里有一个「重置演示数据」按钮，它调用 `resetDb()`。
 * 那是静态 import（`import { resetDb } from '@/mock/db'`），于是整个 mock 数据库
 * （含演示账号、明文密码、800 人名单生成器）被拖进生产产物 ——
 * 实测生产包里因此能看到 `xinyu_mock_db_v2`、演示手机号与 `123456`。
 *
 * UI 层虽然用 `v-if="showDemoTools"` 藏起来了（生产下 SHOW_DEMO 为 false），
 * 但 `v-if` 是**运行时**判断，打包器仍会把 import 的模块打进去。
 *
 * 保障机制与 mock 适配器一致 —— vite.config.js 的 resolve.alias：
 *   开发构建：'@/mock/db' → 真实 db.js
 *   生产构建：'@/mock/db' → 本文件（无任何依赖）
 * 在**模块解析层**替换，生产构建根本不会读 db.js。
 *
 * ── 为什么导出一个抛错函数而不是空函数 ──
 * 空函数会让"按钮点了没反应"变成一个静默的谜团。
 * 抛错则明确说明原因。这个函数在正常生产环境**不会被调用**
 * （面板被 SHOW_DEMO 藏起来了），所以抛错不会影响用户。
 */

/** 生产构建下不可用；若真被调用，明确报错而不是静默无反应。 */
export function resetDb() {
  throw new Error(
    '演示数据重置只在开发构建中可用（mock 数据库未打包进生产产物）。如需本地演示，请运行 npm run dev。',
  )
}

/** 与 db.js 的导出保持一致，避免引用方 import 到 undefined。 */
export function getDb() {
  throw new Error('mock 数据库在生产构建中不可用（请运行 npm run dev）')
}
