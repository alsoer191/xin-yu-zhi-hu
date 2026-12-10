/*
 * 移动端适配审计 —— 一次性把全站页面按手机/平板尺寸跑一遍。
 *
 * ── 为什么要有这个脚本 ──
 * 移动端适配最容易犯的错是"凭猜改"：改完 CSS 看桌面端没问题就以为好了。
 * 这个脚本做一件桌面端看不出来的事：**按手机视口逐页加载，并量出横向溢出**，
 * 同时找出是哪个元素撑破了容器。缺陷（被压扁的表格、超出屏幕的抽屉、
 * 出了图的坐标轴标签）一眼就能看到，比读 CSS 可靠得多。
 *
 * ⚠️ 有一类缺陷它**测不出来**，必须看图：画出容器之外的元素。
 * 例如 ECharts 的雷达轴名是画在 canvas 上、不参与布局的，
 * 页面的 scrollWidth 永远是 0 溢出，但边上那个标签已经被切掉了。
 * 这类问题请配合截图逐个眼睛过。
 *
 * ── 用法 ──
 *   1. 启动后端（localhost:8080）与前端 dev server（localhost:5173）
 *   2. 启动一个带调试端口的无头浏览器：
 *        msedge --headless=new --remote-debugging-port=9223 --user-data-dir=<临时目录> about:blank
 *   3. 运行：
 *        node scripts/audit-mobile.cjs --base http://localhost:5173 \
 *             --student 13800000012:123456 --out ./mobile-audit
 *     只测未登录页面（登录/注册）时不传 --student：
 *        node scripts/audit-mobile.cjs --out ./mobile-audit --paths /login,/register
 *
 * 退出码：有页面横向溢出时返回 1，方便接进 CI。
 */

const http = require('node:http')
const fs = require('node:fs')
const path = require('node:path')

/* ── 参数解析 ─────────────────────────────────────────────────────────── */

function parseArgs(argv) {
  const out = { base: 'http://localhost:5173', out: './mobile-audit', port: 9223 }
  for (let i = 0; i < argv.length; i++) {
    const k = argv[i]
    if (k === '--base') out.base = argv[++i]
    else if (k === '--out') out.out = argv[++i]
    else if (k === '--port') out.port = Number(argv[++i])
    else if (k === '--student') out.student = argv[++i]
    else if (k === '--counselor') out.counselor = argv[++i]
    else if (k === '--paths') out.paths = argv[++i].split(',').filter(Boolean)
  }
  return out
}

const args = parseArgs(process.argv.slice(2))

/** 默认覆盖全部路由；给了 --paths 就只跑指定的 */
const DEFAULT_STUDENT_PATHS = [
  '/student/home',
  '/student/assessment',
  '/student/assessment/run',
  '/student/history',
  '/student/profile',
  '/student/faq',
  '/student/ai',
]
const DEFAULT_COUNSELOR_PATHS = [
  '/counselor/dashboard',
  '/counselor/alerts',
  '/counselor/students',
  '/counselor/classes',
  '/counselor/intervention',
  '/counselor/screen',
]
const GUEST_PATHS = ['/login', '/register']

/* ── 视口 ─────────────────────────────────────────────────────────────── */

const VIEWPORTS = [
  { name: 'iphone', width: 390, height: 844, mobile: true },
  { name: 'tablet', width: 768, height: 1024, mobile: true },
]

/* ── CDP 极简客户端 ───────────────────────────────────────────────────── */

function getJson(port, p) {
  return new Promise((resolve, reject) => {
    http
      .get({ host: '127.0.0.1', port, path: p }, (res) => {
        let b = ''
        res.on('data', (c) => (b += c))
        res.on('end', () => {
          try {
            resolve(JSON.parse(b))
          } catch (e) {
            reject(new Error('CDP ' + p + ' 返回的不是 JSON：' + b.slice(0, 200)))
          }
        })
      })
      .on('error', reject)
  })
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms))

/* 在页面里执行的探测脚本。
   用数组 join 拼字符串：多行模板里再嵌反引号会直接是语法错误。 */
const PROBE = [
  'JSON.stringify((() => {',
  '  const de = document.documentElement;',
  '  const wide = [];',
  "  document.querySelectorAll('body *').forEach((el) => {",
  '    const r = el.getBoundingClientRect();',
  '    if (r.width > de.clientWidth + 2 && r.height > 0) {',
  "      const raw = el.className && el.className.baseVal !== undefined ? el.className.baseVal : String(el.className || '');",
  '      wide.push(el.tagName.toLowerCase() + "." + raw.slice(0, 40) + "(" + Math.round(r.width) + ")");',
  '    }',
  '  });',
  '  return { path: location.pathname, overflowX: de.scrollWidth - de.clientWidth, wide: wide.slice(0, 5) };',
  '})())',
].join('\n')

/* ── 主流程 ───────────────────────────────────────────────────────────── */

async function main() {
  fs.mkdirSync(args.out, { recursive: true })

  const list = await getJson(args.port, '/json/list')
  const target = list.find((x) => x.type === 'page' && x.webSocketDebuggerUrl)
  if (!target) throw new Error('连不上 CDP：请用 --remote-debugging-port 启动浏览器')

  const ws = new WebSocket(target.webSocketDebuggerUrl)
  let msgId = 0
  const pending = new Map()
  const pageErrors = []
  ws.addEventListener('message', (e) => {
    const m = JSON.parse(e.data)
    if (m.id && pending.has(m.id)) {
      pending.get(m.id)(m)
      pending.delete(m.id)
    } else if (m.method === 'Runtime.exceptionThrown') {
      const d = m.params && m.params.exceptionDetails
      pageErrors.push(d ? d.text : 'unknown')
    }
  })
  await new Promise((resolve, reject) => {
    ws.addEventListener('open', resolve)
    ws.addEventListener('error', reject)
  })

  const send = (method, params = {}) =>
    new Promise((resolve) => {
      const id = ++msgId
      pending.set(id, resolve)
      ws.send(JSON.stringify({ id, method, params }))
    })

  const evaluate = async (expression) => {
    const r = await send('Runtime.evaluate', { expression, returnByValue: true, awaitPromise: true })
    return r.result && r.result.result ? r.result.result.value : undefined
  }

  await send('Page.enable')
  await send('Runtime.enable')

  /** 登录接口拿 token + userInfo，供写进 localStorage 用 */
  async function signIn(account, role) {
    const [username, password] = account.split(':')
    const body = JSON.stringify({ username, password, role })
    return new Promise((resolve, reject) => {
      const req = http.request(
        {
          host: 'localhost',
          port: 8080,
          path: '/auth/login',
          method: 'POST',
          headers: { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(body) },
        },
        (res) => {
          let b = ''
          res.on('data', (c) => (b += c))
          res.on('end', () => {
            try {
              const j = JSON.parse(b)
              if (j.code !== 200) return reject(new Error('登录失败：' + (j.msg || j.code)))
              resolve({ token: j.data.token, userInfo: j.data.userInfo })
            } catch (e) {
              reject(e)
            }
          })
        },
      )
      req.on('error', reject)
      req.write(body)
      req.end()
    })
  }

  /* 写登录态**不需要**临时 HTML 文件：
     先打开 base 下的任意同源地址，再用 Runtime.evaluate 写 localStorage，
     之后跳目标路由即可（localStorage 按 origin 存，与具体页面无关）。 */
  async function seedSession(session) {
    if (!session) return
    await send('Page.navigate', { url: args.base + '/favicon.ico' })
    await sleep(900)
    await evaluate(
      'localStorage.clear(); sessionStorage.clear();' +
        'localStorage.setItem("token", ' +
        JSON.stringify(session.token) +
        ');' +
        'localStorage.setItem("userInfo", ' +
        JSON.stringify(JSON.stringify(session.userInfo)) +
        '); "ok"',
    )
  }

  const report = []

  async function runSet(label, session, paths) {
    const list = args.paths && args.paths.length ? args.paths : paths
    if (!list.length) return
    console.log('\n════ ' + label + ' ════')
    for (const vp of VIEWPORTS) {
      await send('Emulation.setDeviceMetricsOverride', {
        width: vp.width,
        height: vp.height,
        deviceScaleFactor: 1,
        mobile: vp.mobile,
      })
      for (const p of list) {
        await seedSession(session)
        await send('Page.navigate', { url: args.base + p })
        await sleep(2600)
        // 等页面出现实质内容再量
        for (let i = 0; i < 20; i++) {
          const n = await evaluate(
            "document.querySelectorAll('.xy-card, .el-table, form, .xy-page-title, .home__cards, .screen__grid').length",
          )
          if (n > 0) break
          await sleep(400)
        }
        await sleep(500)

        const info = JSON.parse((await evaluate(PROBE)) || '{}')
        const name = label + '__' + vp.name + '__' + p.replace(/[^\w]+/g, '_').replace(/^_|_$/g, '')
        const shot = await send('Page.captureScreenshot', { format: 'png', captureBeyondViewport: false })
        fs.writeFileSync(path.join(args.out, name + '.png'), Buffer.from(shot.result.data, 'base64'))

        report.push({ set: label, viewport: vp.name, path: p, ...info })
        const who = (info.wide || []).join(' | ')
        console.log(
          '[' + vp.name + '] ' + p + '  横向溢出=' + info.overflowX + 'px  ' + (who ? '溢出元素: ' + who : '无溢出元素'),
        )
      }
    }
  }

  // 未登录页面：必须清掉登录态，否则 /login 会被守卫送回首页
  if (!args.student && !args.counselor) {
    await seedSession(null)
    await send('Page.navigate', { url: args.base + '/favicon.ico' })
    await sleep(900)
    await evaluate('localStorage.clear(); sessionStorage.clear(); "ok"')
    await runSet('guest', null, GUEST_PATHS)
  } else {
    // 清一次，避免上一轮的状态影响未登录页
    await send('Page.navigate', { url: args.base + '/favicon.ico' })
    await sleep(900)
    await evaluate('localStorage.clear(); sessionStorage.clear(); "ok"')
  }

  if (args.student) {
    await runSet('student', await signIn(args.student, 'student'), DEFAULT_STUDENT_PATHS)
  }
  if (args.counselor) {
    await runSet('counselor', await signIn(args.counselor, 'counselor'), DEFAULT_COUNSELOR_PATHS)
  }

  fs.writeFileSync(path.join(args.out, 'report.json'), JSON.stringify(report, null, 2))

  const bad = report.filter((r) => r.overflowX > 2)
  console.log('\n页面异常：' + (pageErrors.length ? pageErrors.join(' ;; ') : '无'))
  console.log('有横向溢出的页面：' + bad.length + ' / ' + report.length)
  bad.forEach((b) => console.log('  ' + b.viewport + ' ' + b.path + '  ' + b.overflowX + 'px'))
  console.log('截图与 report.json 已写入：' + path.resolve(args.out))
  console.log('提示：表格与数据大屏的"溢出元素"是**预期**的（它们在各自容器里横向滚动），');
  console.log('      判断标准是 overflowX（页面级溢出）而不是 wide 列表。');

  ws.close()
  process.exit(bad.length > 0 ? 1 : 0)
}

main().catch((e) => {
  console.error('审计失败：' + e.message)
  process.exit(2)
})
