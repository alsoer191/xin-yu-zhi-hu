import { onScopeDispose, ref } from 'vue'
import { defineStore } from 'pinia'
import { getCrisisPending } from '@/api/alert'

const COLLAPSE_KEY = 'xinyu_sidebar_collapsed'

/**
 * 窄屏断点（px）。
 *
 * 选 860 的依据：侧边栏展开是 208px，主内容区里最窄的可用区域是
 * 表格（min-width 合计约 560px）+ 页面内边距（24×2）。
 * 208 + 560 + 48 ≈ 816，再留 44px 余量给滚动条与卡片边距，
 * 所以 860 以下就该把侧边栏收成抽屉，而不是继续挤内容。
 *
 * ⚠️ 这个常量必须和 CSS 里的媒体查询**保持同值**。
 * CSS 里写 860px，这里写别的数字，就会出现"JS 以为是手机、CSS 以为是桌面"
 * 的错位状态（抽屉样式生效了，但汉堡按钮没出现，等于导航彻底打不开）。
 * 所以两处都改了才安全，这里也写清了这个约束。
 */
export const MOBILE_BREAKPOINT = 860

/**
 * 界面级共享状态。
 *
 * 只放"跨页面、且不属于任何业务实体"的东西：侧边栏开合、值班通道角标、大屏全屏态。
 * 不要把接口数据往这里塞——那会变成第二个后端。
 */
export const useUiStore = defineStore('ui', () => {
  const sidebarCollapsed = ref(localStorage.getItem(COLLAPSE_KEY) === 'true')

  function toggleSidebar() {
    sidebarCollapsed.value = !sidebarCollapsed.value
    localStorage.setItem(COLLAPSE_KEY, String(sidebarCollapsed.value))
  }

  /* ── 窄屏适配 ──
   *
   * 手机上侧边栏不再参与文档流（放进抽屉），所以"折叠成 64px 图标条"
   * 这个策略在手机上没有意义——64px 依然是 16% 的屏宽。
   * 这里用两个独立状态：sidebarCollapsed 管桌面端的图标条，
   * mobileNavOpen 管移动端抽屉的开关。
   *
   * 用 matchMedia 的 change 事件而不是 window.resize：
   * resize 在拖动窗口时会触发上百次，每次都要重算布局；
   * matchMedia 只在**跨过断点那一刻**触发一次，语义也更准确。
   */
  const isMobile = ref(
    typeof window !== 'undefined' && window.matchMedia
      ? window.matchMedia(`(max-width: ${MOBILE_BREAKPOINT}px)`).matches
      : false,
  )

  const mobileNavOpen = ref(false)

  function openMobileNav() {
    mobileNavOpen.value = true
  }

  function closeMobileNav() {
    mobileNavOpen.value = false
  }

  function toggleMobileNav() {
    mobileNavOpen.value = !mobileNavOpen.value
  }

  // store 是单例，生命周期跟应用一致，所以这里不需要 stop()；
  // 但保留 onScopeDispose 是为了在测试里能正确清理监听。
  if (typeof window !== 'undefined' && window.matchMedia) {
    const mql = window.matchMedia(`(max-width: ${MOBILE_BREAKPOINT}px)`)
    const onChange = (e) => {
      isMobile.value = e.matches
      // 切回桌面宽度时把抽屉状态清掉：否则下次缩窄会在没点过的状态下直接展开
      if (!e.matches) mobileNavOpen.value = false
    }
    mql.addEventListener('change', onChange)
    onScopeDispose(() => mql.removeEventListener('change', onChange))
  }

  /**
   * 值班通道角标：危机且待处理的工单数。
   * 辅导员登录后由布局定时刷新——危机工单不能等用户主动点开才被发现。
   */
  const dutyCount = ref(0)
  const dutyLoading = ref(false)
  let timer = null

  async function refreshDuty() {
    dutyLoading.value = true
    try {
      const list = await getCrisisPending()
      dutyCount.value = Array.isArray(list) ? list.length : 0
    } catch {
      // 轮询失败静默处理：角标不准比弹一堆报错好
    } finally {
      dutyLoading.value = false
    }
  }

  /** 开始轮询（60s 一次；离开布局时务必调用 stopDuty） */
  function startDuty() {
    stopDuty()
    refreshDuty()
    timer = setInterval(refreshDuty, 60000)
  }

  function stopDuty() {
    if (timer) {
      clearInterval(timer)
      timer = null
    }
  }

  /** 大屏模式：进全屏页时收起侧边栏，退出时恢复 */
  const screenMode = ref(false)

  return {
    sidebarCollapsed,
    toggleSidebar,
    dutyCount,
    dutyLoading,
    refreshDuty,
    startDuty,
    stopDuty,
    screenMode,
    isMobile,
    mobileNavOpen,
    openMobileNav,
    closeMobileNav,
    toggleMobileNav,
  }
})
