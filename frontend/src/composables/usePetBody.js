import { computed, onBeforeUnmount, ref } from 'vue'
import { getSettings, updateSettings } from '@/api/settings'
import petImage from '@/assets/pet.webp'

/**
 * 手机端桌宠的缩放系数。
 *
 * 桌宠的尺寸是"桌面尺度的 1/3 左右"，不是简单乘 0.6：
 * 132px 在 390px 宽的屏上占掉 1/3 屏宽，加上右侧聊天框就基本没法用了。
 * 0.58 大约是 77×137，刚好是"能看到是什么、又不挡路"的大小。
 */
const MOBILE_SCALE = 0.58

/** 长按判定毫秒数。500ms 是移动端菜单的常见约定（Android 是 500，iOS 是 500 左右） */
const LONG_PRESS_MS = 500

/** 长按期间允许的抖动（超过就算拖动，不算长按） */
const MOVE_TOLERANCE = 8

/**
 * 桌宠的"身体"：定位、拖拽、缩放、显示开关、右键菜单的开关。
 *
 * ── 为什么要抽出来 ──
 * 学生端和心理老师端都要一只桌宠，但**内容完全不同**：
 *   学生端 —— 点一下弹聊天框（它是树洞的入口）
 *   老师端 —— 点一下弹待办（预约 + 推送单，它是工作台的入口）
 * 唯一一样的是"怎么飘、怎么拖、怎么藏"，所以只抽这一层。
 *
 * ── 手机端的三种手势 ──
 * 手机没有鼠标，右键菜单这一套搬不过去。约定是：
 *   轻点（按住不到 500ms 就抬手）→ 打开内容（聊天框 / 待办）
 *   长按（按住 500ms 不动）      → 弹出右键菜单
 *   拖动（按住移动超过 8px）      → 换位置，且**不**触发上面两个
 *
 * ⚠️ 长按菜单必须在长按计时器触发时就弹，**不能等抬手**。
 * 等抬手会有两个问题：用户按住不动等半天没反应，以为坏了；
 * 而且抬手后还会再触发一次"轻点"，菜单刚出来就被自己关掉。
 *
 * ── 三个守则（两个版本都必须满足）──
 * 1. 可关闭：设置里"显示桌宠"关掉就整个消失，且写回后端（换设备也不出现）
 * 2. 位置记得住：存 localStorage，纯本地偏好，不进数据库
 * 3. 不吃点击：容器 pointer-events:none，只有本体那一小块可点
 */
export function usePetBody({ posKey = 'xinyu_pet_pos', width = PET_WIDTH, height = PET_HEIGHT } = {}) {
  const visible = ref(false)
  const settled = ref(false)
  const scale = ref(1)
  const pos = ref({ x: 0, y: 0 })
  const dragging = ref(false)
  const menuOpen = ref(false)
  /** 当前视口是不是手机（窄屏）。模板据此切换尺寸与手势说明 */
  const isMobile = ref(false)

  let dragOffset = { x: 0, y: 0 }
  let dragMoved = false
  let longPressTimer = null
  /** 长按已经弹出过菜单 —— 抬手时不能再当成"轻点" */
  let longPressFired = false
  let pressStart = { x: 0, y: 0 }

  const petStyle = computed(() => ({
    transform: `translate3d(${pos.value.x}px, ${pos.value.y}px, 0) scale(${renderScale.value})`,
  }))

  /** 菜单跟着桌宠走：挂在本体右上角，留 20px 不遮立绘 */
  const menuStyle = computed(() => ({ left: `${pos.value.x + 20}px`, top: `${pos.value.y + 20}px` }))

  /** 实际生效的缩放：用户设的倍率 × 手机端折扣 */
  const renderScale = computed(() => scale.value * (isMobile.value ? MOBILE_SCALE : 1))

  function clampIntoView() {
    const w = width * renderScale.value
    const h = height * renderScale.value
    const maxX = window.innerWidth - w - 8
    const maxY = window.innerHeight - h - 8
    pos.value = {
      x: Math.min(Math.max(pos.value.x, 8), Math.max(maxX, 8)),
      y: Math.min(Math.max(pos.value.y, 8), Math.max(maxY, 8)),
    }
  }

  function restorePosition() {
    try {
      const raw = localStorage.getItem(posKey)
      if (raw) {
        const p = JSON.parse(raw)
        if (Number.isFinite(p.x) && Number.isFinite(p.y)) {
          pos.value = { x: p.x, y: p.y }
        }
      }
    } catch {
      /* 存了个坏值就当没存过 */
    }
    clampIntoView()
  }

  /** 视口从桌面切到手机（或反过来）时重新夹一次位置：尺寸变了，旧坐标可能出界 */
  function syncViewport() {
    const wasMobile = isMobile.value
    isMobile.value = window.innerWidth <= 860
    if (wasMobile !== isMobile.value) clampIntoView()
  }

  function clearLongPress() {
    if (longPressTimer) {
      clearTimeout(longPressTimer)
      longPressTimer = null
    }
  }

  function onPointerDown(e) {
    if (e.button !== 0) return // 右键留给菜单（桌面）
    dragging.value = true
    dragMoved = false
    longPressFired = false
    pressStart = { x: e.clientX, y: e.clientY }
    dragOffset = { x: e.clientX - pos.value.x, y: e.clientY - pos.value.y }

    // 只有触屏才排长按：桌面上左键按住不动不该弹菜单（那是右键的活）
    if (e.pointerType === 'touch' || isMobile.value) {
      clearLongPress()
      longPressTimer = setTimeout(() => {
        if (dragMoved) return
        longPressFired = true
        // 长按即弹菜单，不等抬手
        openMenu()
      }, LONG_PRESS_MS)
    }

    window.addEventListener('pointermove', onPointerMove)
    window.addEventListener('pointerup', onPointerUp)
    window.addEventListener('pointercancel', onPointerCancel)
  }

  function onPointerMove(e) {
    if (!dragging.value) return
    // 手指移超过容差就取消长按候选 —— 这是在拖，不是在长按
    if (
      Math.abs(e.clientX - pressStart.x) > MOVE_TOLERANCE ||
      Math.abs(e.clientY - pressStart.y) > MOVE_TOLERANCE
    ) {
      clearLongPress()
    }
    const nx = e.clientX - dragOffset.x
    const ny = e.clientY - dragOffset.y
    if (Math.abs(nx - pos.value.x) > 3 || Math.abs(ny - pos.value.y) > 3) {
      dragMoved = true
    }
    pos.value = { x: nx, y: ny }
  }

  /** 「点了」和「拖了」的区别：拖动结束后要记住位置，点一下要打开内容 */
  function onPointerUp(onClick) {
    clearLongPress()
    dragging.value = false
    window.removeEventListener('pointermove', onPointerMove)
    window.removeEventListener('pointerup', onPointerUp)
    window.removeEventListener('pointercancel', onPointerCancel)
    if (dragMoved) {
      clampIntoView()
      localStorage.setItem(posKey, JSON.stringify(pos.value))
      return
    }
    // 长按已经弹过菜单了，抬手不能再当成"轻点"
    if (longPressFired) {
      longPressFired = false
      return
    }
    if (typeof onClick === 'function') onClick()
  }

  /** 系统打断（来电、切后台）时的收尾，不然 dragging 会一直卡在 true */
  function onPointerCancel() {
    clearLongPress()
    dragging.value = false
    window.removeEventListener('pointermove', onPointerMove)
    window.removeEventListener('pointerup', onPointerUp)
    window.removeEventListener('pointercancel', onPointerCancel)
  }

  function onContextMenu(e) {
    e.preventDefault()
    openMenu()
  }

  function openMenu() {
    dragging.value = false
    menuOpen.value = true
    // 菜单刚打开这一下不能被"点外部关闭"吃掉
    setTimeout(() => window.addEventListener('pointerdown', closeMenuOnOutside), 0)
  }

  function closeMenuOnOutside(e) {
    if (e.target?.closest?.('.pet__menu')) return
    closeMenu()
  }

  function closeMenu() {
    menuOpen.value = false
    window.removeEventListener('pointerdown', closeMenuOnOutside)
  }

  /** 关闭桌宠：写回后端设置，刷新、换设备都不再出现 */
  async function hidePet() {
    closeMenu()
    try {
      await updateSettings({ petEnabled: false })
    } catch {
      /* 改不动也先藏起来，至少这一屏清净 */
    }
    visible.value = false
  }

  /**
   * 读设置并落位。返回是否显示——调用方据此决定要不要做后续（问候/拉待办）。
   *
   * 拿不到设置时**不显示**：桌宠是可选项，出错时少一个浮层比多个浮层安全。
   */
  async function init() {
    try {
      const s = await getSettings()
      visible.value = s.petEnabled !== false
      scale.value = Number(s.petScale) || 1
    } catch {
      visible.value = false
    }
    restorePosition()
    settled.value = true
    syncViewport()
    window.addEventListener('resize', onResize)
    return visible.value
  }

  /** 窗口尺寸变化：先同步手机/桌面判定（尺寸不同），再夹一次位置 */
  function onResize() {
    syncViewport()
    clampIntoView()
  }

  onBeforeUnmount(() => {
    clearLongPress()
    window.removeEventListener('resize', onResize)
    window.removeEventListener('pointermove', onPointerMove)
    window.removeEventListener('pointerup', onPointerUp)
    window.removeEventListener('pointercancel', onPointerCancel)
    window.removeEventListener('pointerdown', closeMenuOnOutside)
  })

  /**
   * 重新读一次设置里的开关与缩放（设置页改完会广播 xinyu:pet-scale）。
   * 返回是否应当显示。
   */
  async function reload() {
    try {
      const s = await getSettings()
      visible.value = s.petEnabled !== false
      scale.value = Number(s.petScale) || 1
    } catch {
      return visible.value
    }
    restorePosition()
    return visible.value
  }

  /** 缩放或窗口变了以后重新夹位置，别让桌宠半个身子在屏幕外 */
  function reclamp() {
    syncViewport()
    clampIntoView()
  }

  return {
    visible,
    settled,
    scale,
    renderScale,
    isMobile,
    pos,
    dragging,
    menuOpen,
    petStyle,
    menuStyle,
    petImage,
    init,
    reload,
    reclamp,
    onPointerDown,
    onPointerMove,
    onPointerUp,
    onContextMenu,
    closeMenu,
    hidePet,
  }
}

/**
 * 立绘的固定宽高（CSS 像素，scale=1 时）。
 *
 * 高度是**真实图片比例**算出来的：pet.webp 是 512×920，宽 132 时高约 237。
 * 之前 DeskPet 里写"约 1.8 倍宽"到处算位置，和真实比例对不上，
 * 桌宠放大以后对话框就会压到脸上 —— 所以常量放在这里，谁用谁取。
 */
export const PET_WIDTH = 132
export const PET_HEIGHT = 237
