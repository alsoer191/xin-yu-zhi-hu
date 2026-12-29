/**
 * 环境开关的唯一解析处。
 *
 * ⚠️ Vite 把 .env 里的值一律注入成**字符串**：`VITE_USE_MOCK=false` 注入的是
 * 字符串 `'false'`，不是布尔值。所以判断必须写成 `!== 'false'`，不能写 `=== true`。
 * 写成 `False` / `FALSE` / `0` / `no` 都会被当成"开启"，且**不报错** ——
 * 静默走 mock，排查时容易怀疑到后端身上。
 *
 * 值得单独立一个文件的原因：原先四个页面各自抄了一遍 `VITE_USE_MOCK !== 'false'`，
 * 一处写错就只影响那一个页面，而且很难看出是环境变量的锅。
 * 收口到一处后，这个规则只有一个定义。
 */

/** 是否走本地 mock。**只有字面量 `'false'` 才连真实后端。** */
export const USE_MOCK = import.meta.env.VITE_USE_MOCK !== 'false'

/**
 * 是否显示"演示辅助"区块（登录页/注册页的账号一键填充、个人中心与工作台的演示工具）。
 *
 * 刻意与 {@link USE_MOCK} **解耦**：答辩是连真实后端演示的（USE_MOCK=false），
 * 而那时恰恰最需要一键填充账号 —— 绑在 mock 开关上的话，一接后端这些便利功能
 * 就全消失了。正式部署时把 VITE_SHOW_DEMO 设为 false 即可单独关掉。
 *
 * 缺省（未设置）时为 true：开发环境什么都不用配就能用上。
 */
export const SHOW_DEMO = import.meta.env.VITE_SHOW_DEMO !== 'false'
