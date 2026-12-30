import { defineConfig, loadEnv } from 'vite'
import vue from '@vitejs/plugin-vue'
import { fileURLToPath, URL } from 'node:url'

/**
 * 开发态与预览态共用的后端代理配置。
 *
 * ⚠️ 抽出来是因为 `vite preview` **不读 `server.proxy`** —— 它只认 `preview.proxy`。
 *    构建产物里 request.js 的 baseURL 是相对的 `/api`（同源假设），所以预览/部署时
 *    必须由托管这个 dist 的服务器把 `/api` 转发给后端，否则每个接口都 404，
 *    而现象是"页面能打开、登录转圈报网络异常"，很容易误判成后端没起。
 *
 * 同一份配置给 dev / preview 两处用，避免两边 rewrite 规则不一致
 * （表现为"dev 好的、preview 404"，或路径多一层 /api）。
 */
const apiProxy = {
  '/api': {
    target: 'http://localhost:8080',
    changeOrigin: true,
    rewrite: (p) => p.replace(/^\/api/, ''),
  },
}

/**
 * mock 适配器的**构建时替换**。
 *
 * ── 为什么必须在构建时替换，而不是运行时判断开关 ──
 * 原先的写法是在 request.js 里静态 import 再按 `VITE_USE_MOCK` 决定是否挂载。
 * 静态 import 意味着**不管开关是什么值，打包器都会把整个 src/mock/ 打进产物** ——
 * 而 mock 数据库里写着演示账号（13800000011 / 13800000012 / 13800000001）
 * 与明文密码 '123456'。真实后端上恰好有同名同密码的账号，
 * 所以公开部署后任何人翻 JS 就能拿到可登录的凭据，还能看到辅导员视角的全部假工单。
 *
 * 先试过用 `import.meta.env.DEV` 在门面模块里做编译期分支，**实测无效**：
 * 本项目用的是 Rolldown，那个三元表达式没有被消除，产物里演示账号仍在。
 *
 * resolve.alias 是**模块解析层**的替换：生产构建根本不会去读 adapter.dev.js，
 * 因此不存在"摇树没摇干净"的可能。这比任何运行时开关都可靠。
 *
 * ⚠️⚠️ 判断依据必须用 `mode`，**不能用 `process.env.VITE_USE_MOCK`**。
 *     踩过的坑：vite.config.js 是在 Vite 加载 .env 文件**之前**求值的，
 *     所以此刻 process.env 里根本没有 VITE_USE_MOCK ——
 *     `undefined !== 'false'` 恒为 true，条件永远走"要 mock"分支，
 *     结果生产产物照样带着演示账号，而且因为逻辑"看起来对"，非常难查。
 *     `mode` 是 Vite 直接传入的参数，dev 为 'development'、build 为 'production'，
 *     不依赖环境文件的加载时机。
 *
 * 保留 VITE_USE_MOCK 这条**显式**覆盖：如果确实要构建一个走 mock 的产物
 * （例如离线演示），`VITE_USE_MOCK=true npm run build` 可以通过命令行显式打开。
 */
function resolveUseMock(mode, envMock) {
  // 优先级：命令行显式指定 > .env 文件里的 VITE_USE_MOCK > 按构建模式
  if (process.env.VITE_USE_MOCK === 'true') return true
  if (process.env.VITE_USE_MOCK === 'false') return false
  if (envMock === 'true') return true
  if (envMock === 'false') return false
  // 否则按构建模式：只有开发模式才带 mock
  return mode === 'development'
}

const mockAliasOf = (useMock) =>
  fileURLToPath(
    new URL(useMock ? './src/mock/adapter.dev.js' : './src/mock/adapter.prod.js', import.meta.url),
  )

const dbAliasOf = (useMock) =>
  fileURLToPath(new URL(useMock ? './src/mock/db.js' : './src/mock/db.prod.js', import.meta.url))

/**
 * 演示账号常量模块的解析目标。
 *
 * ⚠️⚠️ 这里**永远指向轻量的 demoAccounts.js，与 useMock 无关**。
 *     踩过的坑：最初生产构建把它指向了 students.prod.js（空壳，
 *     所有字段为空字符串）。当时的目标是"防止演示凭据进产物"，
 *     但那个决定把**登录页的演示卡片一起弄坏了** ——
 *     卡片会显示空账号，点"一键填充"填进去空字符串，登录必然失败。
 *
 *     想清楚两件事是分开的：
 *       · 演示凭据要不要进产物  → 由 VITE_SHOW_DEMO 控制（编译期常量，可摇掉）
 *       · 模块图要不要带上 800 人名单生成器 → 由这条 alias 控制
 *     demoAccounts.js 里只有几十行纯常量、没有任何依赖与副作用，
 *     带上它的代价可以忽略；而 students.js（含生成器）才必须拦住。
 *
 *     所以：视图引的演示常量 → demoAccounts.js（轻量）；
 *          mock 内部引的完整数据 → students.js（仅开发构建需要）。
 */
const demoAliasOf = () =>
  fileURLToPath(new URL('./src/mock/data/demoAccounts.js', import.meta.url))

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '')
  const useMock = resolveUseMock(mode, env.VITE_USE_MOCK)

  return {
    plugins: [vue()],
    resolve: {
      alias: [
        /**
         * ⚠️ 顺序要紧：数组形式的 alias 是**按序匹配**的。
         *    这几条必须放在 '@' 之前，否则 '@' 会先把它们展开成绝对路径，
         *    后面的规则再也匹配不上。
         *
         * ⚠️ 为什么需要**三条**而不是一条：
         *    最初只挡了 '@/mock/adapter'，以为够了 —— 实测生产包里仍有演示手机号。
         *    因为还有两个绕过 adapter 的静态引用：
         *      · LoginView / RegisterView → '@/mock/data/students'（演示账号常量）
         *      · ProfileView             → '@/mock/db'（重置演示数据按钮）
         *    教训：挡一个入口不等于挡住整个模块图，得把**每一个被外部引用的
         *    mock 路径**都列出来。以后新增对 mock 的直接引用，记得也加一条。
         */
        {
          find: '@/mock/adapter',
          replacement: mockAliasOf(useMock),
        },
        {
          find: '@/mock/db',
          replacement: dbAliasOf(useMock),
        },
        {
          // ⚠️ 只拦**外部视图**对 '@/mock/data/students' 的引用，
          //    把它们指向轻量的演示常量文件（见 demoAliasOf 的注释）。
          //    mock 内部（db.js / handlers.js）用的是相对路径 './data/students'，
          //    不受别名影响，仍指向完整实现 —— 那本来就只属于 mock 侧。
          find: '@/mock/data/students',
          replacement: demoAliasOf(),
        },
        {
          find: '@',
          replacement: fileURLToPath(new URL('./src', import.meta.url)),
        },
      ],
    },
    server: {
    /**
     * 监听所有网卡，让同一个局域网内的其他机器也能打开开发服务器
     * （默认只监听 127.0.0.1，别人访问 `http://<本机IP>:5173` 会连不上）。
     *
     * ⚠️ 两点要注意：
     *
     * 1. **后端不需要跟着暴露**。别人浏览器只跟 5173 说话，`/api` 由**本机**这台
     *    dev server 代理到 `localhost:8080`（见下面的 proxy），所以 Spring Boot 与
     *    SQL Server 继续只监听本机即可 —— 别为了分享把 1433 或 8080 开到局域网上。
     * 2. 打开这一项等于**同一网段内任何人都能访问这个开发服务器**（没有鉴权、
     *    sourcemap 全开）。校园网/宿舍网里演示时用完就关掉，别长期挂着。
     *
     * 想只在开发时临时开：不改这里，改用 `npm run dev -- --host`。
     */
    host: true,
    /**
     * dev server 也要放行隧道域名，否则经隧道访问 `npm run dev` 时同样撞
     * 403 "Blocked request. This host is not allowed"。
     *
     * ⚠️ `allowedHosts` 一旦写成数组，就会**覆盖** Vite 的默认值（默认放行
     *    `localhost` 与 IP 形式的 Host）。所以这里把默认值一并写全，
     *    否则局域网里手机按 `http://192.168.x.x:5173` 访问会被拒 ——
     *    等于为了开隧道反而弄坏了本来的局域网共享。
     *    前导点 `.lhr.life` 表示放行该域及所有子域（免注册通道每次子域都变）。
     */
    allowedHosts: ['localhost', '127.0.0.1', '.lhr.life', '.localhost.run', '.trycloudflare.com'],
    /**
     * 让文件监听器忽略"原子写"留下的临时路径。
     *
     * 背景：不少编辑器（含带原子写语义的 AI 编码工具）保存文件时不是原地覆盖，
     * 而是先写一个 `.文件名.<随机>.tmpdir/文件名.tmp`，再重命名过去。
     * 这个临时目录的生命周期只有几毫秒，但 Vite 的监听器会去 watch 它，
     * 而此刻文件正被写入方持有 —— Windows 上 `fs.watch` 直接抛
     * `EBUSY: resource busy or locked`，并且这个错误是 **FSWatcher 的 error 事件**，
     * 没有人捕获，整个 dev server 进程当场退出（表现是"改个文件服务器就没了"）。
     *
     * 忽略之后：临时文件不再进入监听，热更新照常，只有真正的源文件变更会触发。
     * 用 chokidar 的 glob（相对项目根，忽略以点开头的临时目录）。
     */
    watch: {
      ignored: ['**/*.tmpdir/**', '**/.*.tmpdir/**', '**/*.tmp'],
    },
    /**
     * 开发态代理：把 `/api` 前缀抹掉再转发给后端。
     *
     * ⚠️ 因此后端 Controller 的映射路径**不带 `/api`**——
     * 前端发 `/api/auth/login`，后端要映射 `/auth/login`。
     * 写成 `@RequestMapping("/api/auth")` 会 404，而且 F12 里看到的请求是对的，
     * 很容易查半天。自查方法：浏览器看到 `/api/auth/login`，后端日志看到 `/auth/login`。
     *
     * mock 模式下这个代理不会生效（axios 自定义 adapter 在网络层之前就返回了），
     * 所以 `VITE_USE_MOCK=true` 时无需启动后端。
     */
    proxy: apiProxy,
  },
  /**
   * 预览态（`npm run preview`）：跑的是 `npm run build` 的产物，端口默认 4173。
   * 这是"答辩/演示"实际使用的服务器 —— 因为 demo 辅助按钮由 .env.production 控制，
   * 只有**构建产物**才会按生产开关渲染。所以预览态必须能代理 /api，理由见上面 apiProxy。
   *
   * host: true 让同一局域网内的手机/平板也能扫码打开（手机端布局已在 860px 断点适配过）。
   */
  preview: {
    host: true,
    port: 4173,
    proxy: apiProxy,
    /**
     * 允许被内网穿透的域名访问。
     *
     * ⚠️ Vite 的 preview 服务器默认做 **Host 头白名单校验**（防 DNS rebinding），
     *    陌生 Host 一律回 403 "Blocked request. This host is not allowed"。
     *    经隧道访问时 Host 是 `xxxx.lhr.life`，不在白名单里 → 首页和接口全 403。
     *    现象很有迷惑性：隧道本身是通的、后端也好好的，但浏览器只看到 403。
     *
     * 这里用**前导点**的写法放行整个域及其所有子域 —— 因为免注册通道每次重连
     * 分配的子域都不同（`7a5ad217b94dad.lhr.life`），写死某个子域下次就失效。
     *
     * 只在演示期这样开。若不想放开整域，可改成每次把实际域名填进数组。
     */
    allowedHosts: ['.lhr.life', '.localhost.run', '.trycloudflare.com', '.ngrok-free.app'],
  },
  }
})
