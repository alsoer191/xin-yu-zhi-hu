import { onBeforeUnmount, onMounted, ref, watch } from 'vue'

/**
 * usePinchZoom —— 给一个可滚动的容器加上「双指捏合缩放 + 双指平移 + 双击切换」。
 *
 * ── 为什么需要 ──
 * 数据大屏在手机上是"保持三列版面 + 横向滑动"（见 DataScreen.vue 的
 * `@media (max-width: 780px)`：`.screen__grid` 最小宽 900px，外层 overflow-x: auto）。
 * 这样图表不会被压扁，但**只能看到局部**，想看全貌得不停地横滑。
 * 所以这里加缩放：捏合可以缩小到"整屏刚好铺满"，一屏看完；也可以放大看细节。
 *
 * ── 手势规则 ──
 *   · 双指捏合/张开 → 缩放，范围 [fitScale, MAX]
 *   · 双指拖动       → 平移（放大后内容超出屏幕，需要能看四周）
 *   · 单指滑动       → **不拦截**，交给浏览器做原生横向滚动
 *   · 双击           → 在"适配整屏"与 2× 之间切换（单手也能用）
 *   · 缩放按钮        → 一键回到"适配整屏"
 *
 * ── 实现要点（踩过的坑都记在这里）──
 *
 * ⚠️ ① **最小缩放 = 适配屏宽，而不是写死的 1。**
 *    大屏内容布局宽 900px（手机可视宽度只有 ~390px），如果 minScale 写 1，
 *    就只能放大不能缩小 —— 用户提的需求"缩到能看全整个大屏"就做不到。
 *    所以 minScale 动态算成 `容器宽 / 内容布局宽`（约 0.36），
 *    缩到这个值正好整屏铺满。
 *
 * ⚠️ ② **transform-origin 必须是 0 0。**
 *    用 scale + translate 组合时，origin 不是左上角会让平移量算不准，
 *    表现为"拖动时内容跑得比手快/慢"。
 *
 * ⚠️ ③ **单指不 preventDefault。**
 *    一旦在 touchstart 里拦下单指事件，浏览器就不会再自己滚动容器，
 *    结果是"缩放能用了，但横滑看右边图表的功能没了"。
 *    只有 `touches.length >= 2` 时才接管。
 *
 * ⚠️ ④ **缩放后要通知图表重新绘制。**
 *    CSS transform 只是视觉变换，容器布局尺寸没变，
 *    BaseChart 内部的 ResizeObserver **不会触发**，
 *    所以放大后的 canvas 会是被拉伸的糊图。用 onScaleEnd 回调让调用方 resize。
 *
 * ⚠️ ⑤ **平移量的夹紧要分两种情况。**
 *    内容比容器**大**：限制在 [容器-内容, 0]，不让拖出空白。
 *    内容比容器**小**（缩小到 fit 附近时会出现）：居中显示，而不是贴在左边。
 *    只写 `Math.min(0, ...)` 那种夹法会让缩小后的内容歪在一边。
 *
 * ⚠️ ⑥ **初始要缩放到 fit，且在内容尺寸变化后重新计算。**
 *    手机上进大屏的第一眼就该是整屏可见；而图表数据加载后行高会变，
 *    内容宽度可能跟着变，所以要观察内容尺寸并重新 fit（仅当用户还没手动缩放时）。
 *
 * @param {object} options
 * @param {import('vue').Ref<HTMLElement|null>} options.containerRef 滚动容器（可视区）
 * @param {import('vue').Ref<HTMLElement|null>} options.contentRef   被缩放的内容层
 * @param {number} [options.max] 最大缩放倍数
 * @param {boolean} [options.fitOnMount] 挂载后是否自动缩放到"适配整屏"
 * @param {() => void} [options.onScaleStart]
 * @param {() => void} [options.onScaleEnd]
 * @returns {{ scale, minScale, isFit, reset, zoomIn, zoomOut, handlers }}
 */
export function usePinchZoom({
  containerRef,
  contentRef,
  max = 3,
  fitOnMount = true,
  /**
   * 生效的视口宽度上限（px）。≥ 这个宽度时**完全不启用**，把 transform 清掉。
   *
   * ⚠️⚠️ 这个参数不是可选项，是修复一个真实 bug 的关键。
   * 大屏的"横向滚动 + 缩放"只在窄屏需要（样式侧对应 DataScreen.vue 的
   * `@media (max-width: 780px)`：`.screen__grid` 最小宽 900px）。
   * 但最初 JS 是**无条件运行**的 —— 桌面端也被套上 transform，
   * 而桌面端内容本来比容器小（差左右各 24px 的内边距），
   * clampAxis 的"居中"逻辑据此算出 tx = +24px、ty = +12px，
   * 整个大屏被往右下推了一截：左边距看着变大、右边被挤掉。
   * 用户的原话是"排版乱了"，根因就在这里。
   */
  onlyBelow = 780,
  onScaleStart,
  onScaleEnd,
} = {}) {
  const scale = ref(1)
  const minScale = ref(1)
  const tx = ref(0)
  const ty = ref(0)

  /** 用户是否手动缩放过：一旦动过，就不再自动 fit（否则会与用户操作打架） */
  let userAdjusted = false
  let active = false
  let startDist = 0
  let startScale = 1
  let startTx = 0
  let startTy = 0
  let startMidX = 0
  let startMidY = 0
  let lastTapAt = 0
  let lastTapX = 0
  let lastTapY = 0
  let ro = null
  let mql = null
  /** matchMedia 解绑函数（不同浏览器 API 名不同，统一成这个回调） */
  let removeViewportListener = null

  /**
   * 当前视口是否在启用范围内。
   *
   * ⚠️ 用 matchMedia 而不是 window.innerWidth 判断：前者在**不触发 resize 的场合**
   * （手机横竖屏切换、浏览器缩放）也会通过 change 事件通知，判断更可靠。
   */
  const isEnabled = () => (mql ? mql.matches : false)

  const isFit = () => Math.abs(scale.value - minScale.value) < 0.01

  /** 把 transform 彻底清掉（回到浏览器默认布局） */
  function clearTransform() {
    const el = contentRef.value
    if (!el) return
    el.style.transform = ''
    el.style.transformOrigin = ''
    el.style.willChange = ''
  }

  function layoutSize() {
    const c = containerRef.value
    const inner = contentRef.value
    if (!c || !inner) return null

    /*
     * ⚠️ 宽度与高度要用**两种不同的取法**，这里踩过坑：
     *
     * 宽度：取子元素里最宽的那个。
     *   `.screen__inner` 是 `max-width: 1680px; margin: 0 auto` 的块，
     *   它的 offsetWidth 恒等于**容器宽**；而真正需要适配的是内部网格的
     *   `min-width: 900px`。直接用 offsetWidth 会把 fitScale 恒算成 1，
     *   等于没有缩小功能。
     *
     * 高度：取 `inner` 自身的 offsetHeight。
     *   最初写的是"和宽度一样取子元素最大值"—— **那是错的**。
     *   大屏的区块（顶栏 / 指标行 / 三列网格 / 趋势卡）是**纵向堆叠**的，
     *   总高是它们之和，而"最大单个区块"只有 300~400px。
     *   于是 ty 被算成 (容器高 ~1000 − 单块高 ~370) / 2 ≈ **+315px**，
     *   整个大屏被往下推了三百多像素：顶部内容被推出视口、
     *   底部多出一大块空白。用户反馈的"排版乱了"主要就是这个。
     *   `inner` 包裹了全部子元素，所以它自己的 offsetHeight 才是堆叠后的总高。
     */
    let w = 0
    const kids = inner.children
    for (let i = 0; i < kids.length; i++) {
      w = Math.max(w, kids[i].offsetWidth || 0)
    }
    if (w === 0) w = inner.offsetWidth
    const h = inner.offsetHeight || 0
    return { cw: c.clientWidth, ch: c.clientHeight, iw: w, ih: h }
  }

  /** 重新计算"适配整屏"的缩放比 */
  function recalcMinScale() {
    if (!isEnabled()) {
      minScale.value = 1
      return
    }
    const s = layoutSize()
    if (!s || !s.iw) return
    /*
     * fit 按**宽度**算：横向看不全是最主要的不满，缩到宽度刚好铺满即可。
     *
     * ⚠️ 分母要用"可用宽度"（clientWidth 减去左右内边距），不能用 clientWidth。
     *    `.screen` 在窄屏下是 `padding: 16px 14px` 的横向滚动容器，
     *    可放置内容的宽度是 clientWidth − 28px；而 `clientWidth` **包含** padding。
     *    用 clientWidth 算出来的 fit 会偏大一点点（390/900 而非 362/900），
     *    缩完右侧仍有约 28px 溢出 —— 也就是说"适配整屏"其实差了 28px 没适配。
     *    getComputedStyle 只在 measure 时调用（不是每帧），开销可接受。
     */
    let availW = s.cw
    const c = containerRef.value
    if (c && typeof window !== 'undefined' && typeof window.getComputedStyle === 'function') {
      const cs = window.getComputedStyle(c)
      const padL = parseFloat(cs.paddingLeft) || 0
      const padR = parseFloat(cs.paddingRight) || 0
      if (s.cw - padL - padR > 0) availW = s.cw - padL - padR
    }
    const next = Math.min(1, availW / s.iw)
    minScale.value = next > 0 ? next : 1
    if (scale.value < minScale.value) scale.value = minScale.value
  }

  function apply() {
    const el = contentRef.value
    if (!el) return
    // ⚠️ 未启用（桌面端）时**必须清掉 transform**，不能只靠"偏移是 0"。
    //    残留的 identity transform 会让元素成为新的包含块，
    //    并让子元素的 position:fixed 失效 —— 这类副作用排查成本很高，
    //    不如干脆不写 style。
    if (!isEnabled()) {
      clearTransform()
      return
    }
    el.style.transformOrigin = '0 0'
    el.style.willChange = 'transform'
    el.style.transform = `translate(${tx.value}px, ${ty.value}px) scale(${scale.value})`
  }

  /**
   * 把一个方向的平移量夹紧。
   *
   * ⚠️ 内容比容器小时返回 **0**，不是"居中"。
   *    最初这里返回 `(viewSize - scaledSize) / 2`，本意是缩小后居中好看；
   *    但桌面端"内容比容器小"是**常态**（内容宽度 = 容器宽 − 左右内边距），
   *    于是算出 +24px 的偏移，把整个大屏往右推。
   *    而手机端缩到 fit 时 `scaledSize === viewSize`，本来就走不到"居中"那一支，
   *    所以居中逻辑一次都没派上用场，只制造了这个偏移。删掉。
   */
  function clampAxis(value, scaledSize, viewSize) {
    if (scaledSize <= viewSize) {
      return 0
    }
    const limit = scaledSize - viewSize
    return Math.min(0, Math.max(-limit, value))
  }

  function clampTranslate() {
    // 未启用时不做任何平移计算，避免给桌面端留下偏移
    if (!isEnabled()) return
    const s = layoutSize()
    if (!s) return
    tx.value = clampAxis(tx.value, s.iw * scale.value, s.cw)
    ty.value = clampAxis(ty.value, s.ih * scale.value, s.ch)
  }

  /** 平移到"适配整屏"的位置（居中，偏移归零后由 clamp 处理） */
  function reset() {
    recalcMinScale()
    userAdjusted = false
    scale.value = minScale.value
    tx.value = 0
    ty.value = 0
    clampTranslate()
    apply()
    onScaleEnd?.()
  }

  function distance(t1, t2) {
    return Math.hypot(t1.clientX - t2.clientX, t1.clientY - t2.clientY)
  }
  function midpoint(t1, t2) {
    return { x: (t1.clientX + t2.clientX) / 2, y: (t1.clientY + t2.clientY) / 2 }
  }

  function onTouchStart(e) {
    // 桌面端不接管任何手势：既不拦默认，也不改 transform
    if (!isEnabled()) return
    if (e.touches.length >= 2) {
      const [a, b] = e.touches
      active = true
      userAdjusted = true
      startDist = distance(a, b)
      startScale = scale.value
      startTx = tx.value
      startTy = ty.value
      const mid = midpoint(a, b)
      startMidX = mid.x
      startMidY = mid.y
      // ⚠️ 只有确定是双指时才阻止默认行为。
      //    单指时绝不能拦，否则原生横向滚动失效。
      e.preventDefault()
      onScaleStart?.()
    }
  }

  function onTouchMove(e) {
    if (!isEnabled() || !active || e.touches.length < 2) return
    // 双指期间必须持续阻止默认，否则浏览器会去做页面级缩放
    e.preventDefault()
    const [a, b] = e.touches
    const dist = distance(a, b)
    if (startDist > 0) {
      const next = startScale * (dist / startDist)
      // ⚠️ 下界是 minScale（适配整屏），不是 1 —— 这是"能缩小看全貌"的关键
      scale.value = Math.min(max, Math.max(minScale.value, next))
    }
    const mid = midpoint(a, b)
    tx.value = startTx + (mid.x - startMidX)
    ty.value = startTy + (mid.y - startMidY)
    clampTranslate()
    apply()
  }

  function onTouchEnd(e) {
    // 桌面端不处理：既不结束手势（本来就没开始），也不探测双击
    if (!isEnabled()) return
    if (e.touches.length >= 2) return

    if (active) {
      active = false
      // 已经贴到 fit 时把偏移归零，让内容干净地居中
      if (isFit()) {
        tx.value = 0
        ty.value = 0
        clampTranslate()
      }
      apply()
      onScaleEnd?.()
      return
    }

    // ── 双击：在"适配整屏"与 2× 之间切换 ──
    if (e.changedTouches.length === 1) {
      const t = e.changedTouches[0]
      const now = Date.now()
      const near = Math.hypot(t.clientX - lastTapX, t.clientY - lastTapY) < 30
      if (now - lastTapAt < 300 && near) {
        lastTapAt = 0
        userAdjusted = true
        if (scale.value > minScale.value + 0.01) {
          // 回到适配整屏
          scale.value = minScale.value
          tx.value = 0
          ty.value = 0
        } else {
          // 放大到 2×，并以点击处为中心（点哪放大哪）
          scale.value = Math.min(max, 2)
          const c = containerRef.value
          if (c) {
            const rect = c.getBoundingClientRect()
            const px = t.clientX - rect.left
            const py = t.clientY - rect.top
            tx.value = px - px * scale.value
            ty.value = py - py * scale.value
          }
        }
        clampTranslate()
        apply()
        onScaleEnd?.()
      } else {
        lastTapAt = now
        lastTapX = t.clientX
        lastTapY = t.clientY
      }
    }
  }

  function zoomIn() {
    if (!isEnabled()) return
    userAdjusted = true
    scale.value = Math.min(max, scale.value * 1.4)
    clampTranslate()
    apply()
    onScaleEnd?.()
  }

  function zoomOut() {
    if (!isEnabled()) return
    userAdjusted = true
    scale.value = Math.max(minScale.value, scale.value / 1.4)
    if (isFit()) {
      tx.value = 0
      ty.value = 0
      clampTranslate()
    }
    apply()
    onScaleEnd?.()
  }

  // 缩放变化后重新夹紧：从 3× 缩回 fit 时，原先合法的偏移可能已越界
  watch(scale, () => {
    clampTranslate()
    apply()
  })

  onMounted(() => {
    // 数据加载与字体渲染会改变内容尺寸，这里跟着重算 fit
    const measure = () => {
      // ⚠️ 桌面端直接清掉 transform 就返回。
      //    这一条是"排版乱了"的修复核心：不加这个判断，
      //    桌面端也会被算出一个非零的 tx/ty，把整个大屏往右下推。
      if (!isEnabled()) {
        clearTransform()
        return
      }
      recalcMinScale()
      // ⚠️ 只在用户**还没手动缩放过**时自动跟随。
      //    否则用户刚捏到 2× 看细节，数据一刷新就被拽回 fit，非常恼人。
      if (fitOnMount && !userAdjusted) {
        scale.value = minScale.value
        tx.value = 0
        ty.value = 0
      }
      clampTranslate()
      apply()
    }

    /**
     * 监听视口是否进入/离开启用范围。
     *
     * ⚠️ 这个监听是必需的，不只是"锦上添花"：手机上把浏览器转成横屏、
     *    或者桌面端把窗口拖窄到 780px 以下，布局会切到"横向滚动"形态，
     *    此时必须重新 fit 一次，否则内容停在 1× 但容器已变窄 → 又看全了不。
     *    反向（拖宽）时必须清掉 transform，否则桌面端会带着手机端的缩放残留。
     */
    if (typeof window !== 'undefined' && typeof window.matchMedia === 'function') {
      mql = window.matchMedia(`(max-width: ${onlyBelow}px)`)
      const onViewportChange = () => {
        if (!mql.matches) {
          // 离开窄屏：回到 1×、清掉偏移，恢复浏览器默认布局
          scale.value = 1
          tx.value = 0
          ty.value = 0
          userAdjusted = false
          clearTransform()
          onScaleEnd?.()
        } else {
          // 进入窄屏：重新按当前尺寸算 fit
          userAdjusted = false
          measure()
        }
      }
      // addEventListener 在旧版 Safari 上要写 addListener，这里做个兼容
      if (typeof mql.addEventListener === 'function') {
        mql.addEventListener('change', onViewportChange)
        removeViewportListener = () => mql.removeEventListener('change', onViewportChange)
      } else if (typeof mql.addListener === 'function') {
        mql.addListener(onViewportChange)
        removeViewportListener = () => mql.removeListener(onViewportChange)
      }
    }

    // 等一帧，让模板渲染出真实子元素尺寸
    requestAnimationFrame(measure)

    const inner = contentRef.value
    if (inner && typeof ResizeObserver !== 'undefined') {
      ro = new ResizeObserver(() => {
        // 内容尺寸变化（图表撑开、行数变化）→ 重算 fit
        measure()
      })
      ro.observe(inner)
    }
    const c = containerRef.value
    if (c && typeof ResizeObserver !== 'undefined') {
      // 容器尺寸变化（横竖屏切换）→ 重算 fit
      const ro2 = new ResizeObserver(() => measure())
      ro2.observe(c)
      const oldRo = ro
      ro = {
        disconnect() {
          oldRo?.disconnect()
          ro2.disconnect()
        },
      }
    }
  })

  onBeforeUnmount(() => {
    active = false
    ro?.disconnect()
    ro = null
    removeViewportListener?.()
    removeViewportListener = null
    mql = null
    // 离开页面时把 transform 清掉：大屏是 keep-alive 之外的路由组件，
    // 但若将来加缓存，残留的 scale 会带到下一次进入
    clearTransform()
  })

  return {
    scale,
    minScale,
    isFit,
    reset,
    zoomIn,
    zoomOut,
    handlers: {
      touchstart: onTouchStart,
      touchmove: onTouchMove,
      touchend: onTouchEnd,
      touchcancel: onTouchEnd,
    },
  }
}
