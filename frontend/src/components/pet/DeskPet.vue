<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { chat } from '@/api/ai'
import { usePetBody, PET_WIDTH } from '@/composables/usePetBody'

/**
 * 学生端桌面助手（任务7 的桌宠）。
 *
 * ── 它到底是什么 ──
 * 不是一个新的聊天系统，是**树洞的一个浮在页面上的入口**。所以：
 *   · 说话走同一个 `POST /ai/chat`，会话号也共用——在桌宠这儿说的，
 *     点"进入树洞"进去还在，不会断成两段；
 *   · 危机词命中时的固定陪伴文案由后端给，这里不另写一套。
 * 如果做成两套会话，学生会在两个地方各说一半，谁也接不上。
 *
 * ── 三个必须守住的行为 ──
 * 1. **可关闭**。设置里"显示桌宠"关掉它就整个消失，刷新也不再出现。
 *    桌宠是会动的装饰，任何会动的东西都必须能关——这是无障碍的基本要求。
 * 2. **可拖动，且位置记得住**。位置存 localStorage（纯本地偏好，不进后端）。
 * 3. **不抢焦点、不挡点击**。除了它自己那一小块，其余区域 pointer-events:none。
 *
 * ── 物理层为什么在 composable 里 ──
 * 拖拽/摆放/缩放这套逻辑老师端那只完全一样，只有"点开是什么"不一样
 * （学生端是对话框，老师端是待办）。所以物理层抽到 `usePetBody`，
 * 两边各自只写内容。这里曾经自己复制过一份，结果改缩放时两边不同步。
 */

const router = useRouter()

/** 问候语按时间段给，早上那句是任务书点名的 */
const GREETING_HOURS = {
  dawn: [5, 6, 7, 8],
  morning: [9, 10, 11],
  noon: [12, 13],
  afternoon: [14, 15, 16, 17],
  evening: [18, 19, 20, 21],
  night: [22, 23, 0, 1, 2, 3, 4],
}

const GREETINGS = {
  dawn: '这么早就起来了呀，先喝口水再开始吧。',
  morning: '早上好啊，同学。今天也是新的一天，不用急着把所有事都做好。',
  noon: '中午啦，记得吃点东西，别又用一杯咖啡顶过去。',
  afternoon: '下午容易犯困，起来走两步会好一些。',
  evening: '今天辛苦了。有什么想说的，我在这儿。',
  night: '这么晚还没睡呀。如果心里有事，可以跟我说说；如果只是睡不着，也别硬熬。',
}

/**
 * 聊天框是否展开。
 *
 * 默认**关**：桌宠是从登录起就一直挂在屏上的，如果它一出现就自动把聊天框摊开，
 * 就等于替学生决定"现在要聊天"。问候语只让桌宠头上冒一个小气泡，
 * 学生点一下、或者右键「打开聊天框」，才把真正能说话的面板展开。
 */
const PET_PANEL_KEY = 'xinyu_pet_panel_open'
const panelOpen = ref(false)
const hintOpen = ref(false)

const body = usePetBody({ posKey: 'xinyu_pet_pos' })
const { visible, settled, scale, pos, dragging, menuOpen, petStyle, menuStyle, petImage, closeMenu } =
  body


const bubbleText = ref('')
const draft = ref('')
const sending = ref(false)
const bubbleInput = ref(null)
const saidHello = ref(false)

/**
 * 聊天框的位置：**一律贴在桌宠右侧**。
 *
 * 它不能挂在 .pet__body 里面：body 上有 scale，气泡会跟着缩小、字号也糊。
 * 所以气泡是独立元素，位置靠这里的 transform 跟着桌宠走。
 *
 * ⚠️ 右边放不下时**翻到左边**（`placement === 'left'`），而不是硬挤——
 * 以前是"左边界对齐桌宠右边界"，桌宠拖到屏幕中间时，面板就整个压住立绘，
 * 脸上还盖着"发送/收起"两个按钮（截图里就是这样）。
 *
 * 竖直方向：面板顶边对齐立绘顶边（缩放后），立绘上半截在屏幕外时下移对齐。
 */
const BUBBLE_W = 268
const PANEL_W = 300
const PANEL_H = 300
const GAP = 10

const bubbleStyle = computed(() => {
  const petW = PET_WIDTH * scale.value
  const right = pos.value.x + petW + GAP
  const left = pos.value.x - PANEL_W - GAP
  const placement = right + PANEL_W <= window.innerWidth - 8 ? 'right' : 'left'
  let x = placement === 'right' ? right : left
  x = Math.max(8, Math.min(x, window.innerWidth - PANEL_W - 8))
  return {
    left: `${x}px`,
    top: `${panelTop(PANEL_H)}px`,
    placement,
  }
})

/** 面板顶边：优先对齐立绘顶边，屏幕放不下就夹在 8 ~ 底边-8 之间 */
function panelTop(height) {
  const petTop = pos.value.y
  const maxY = window.innerHeight - height - 8
  return Math.max(8, Math.min(petTop, maxY))
}

onMounted(async () => {
  // 记住上次是展开还是收起：学生要是习惯开着聊天框，刷新后别又给它收起来
  panelOpen.value = localStorage.getItem(PET_PANEL_KEY) === '1'
  const shown = await body.init()
  if (shown && !panelOpen.value) {
    // 等布局稳定再打招呼，避免在页面还在加载时就冒出来
    setTimeout(greet, 1200)
  }
})

/**
 * 缩放改了以后重新夹一遍位置。
 *
 * 设置页改完桌宠大小会 `window.dispatchEvent(new Event('xinyu:pet-scale'))`，
 * 这里收到就重新读一次设置并落位 —— 用户改完滑块回到任何一页，
 * 桌宠都要立刻是新的大小，而不是等下次刷新。
 */
async function onScaleChanged() {
  try {
    const s = await body.reload()
    if (!s) {
      panelOpen.value = false
      hintOpen.value = false
      return
    }
  } catch {
    /* 读不到就维持原样 */
  }
  body.reclamp()
}

onMounted(() => window.addEventListener('xinyu:pet-scale', onScaleChanged))
onBeforeUnmount(() => window.removeEventListener('xinyu:pet-scale', onScaleChanged))

watch(visible, (v) => {
  if (v) {
    body.reclamp()
    if (!panelOpen.value) setTimeout(greet, 600)
  } else {
    panelOpen.value = false
    hintOpen.value = false
  }
})

/**
 * 问一句「早上好」——一天只说一次，刷新不重复。
 *
 * 只冒**小气泡**（一句话 + 一个"聊聊"按钮），不展开聊天框：
 * 见文件顶部 PET_PANEL_KEY 那段的说明。
 */
function greet() {
  if (saidHello.value) return
  saidHello.value = true
  const h = new Date().getHours()
  const key = Object.keys(GREETING_HOURS).find((k) => GREETING_HOURS[k].includes(h))
  if (!key) return
  bubbleText.value = GREETINGS[key]
  hintOpen.value = true
}

/** 展开聊天框（右键菜单「打开聊天框」、点桌宠、点问候气泡上的按钮都走这里） */
async function openBubble() {
  closeMenu()
  hintOpen.value = false
  panelOpen.value = true
  localStorage.setItem(PET_PANEL_KEY, '1')
  if (!bubbleText.value) {
    bubbleText.value = GREETINGS.morning
  }
  await nextTick()
  bubbleInput.value?.focus()
}

/** 收起聊天框：只收起面板，桌宠还在，问候语也留着 */
function closeBubble() {
  panelOpen.value = false
  localStorage.setItem(PET_PANEL_KEY, '0')
  draft.value = ''
}

function dismissHint() {
  hintOpen.value = false
}

async function send() {
  const text = draft.value.trim()
  if (!text || sending.value) return
  sending.value = true
  bubbleText.value = '（让我想想…）'
  try {
    const res = await chat({ message: text })
    bubbleText.value = res.reply
    draft.value = ''
  } catch {
    bubbleText.value = '我这边没接上话，你可以点「进入树洞」再试一次。'
  } finally {
    sending.value = false
  }
}

/** 点一下桌宠 = 打开对话框 */
function onClickBody() {
  openBubble()
}

function enterChat() {
  closeMenu()
  closeBubble()
  router.push('/student/ai')
}
</script>

<template>
  <div v-if="visible && settled" class="pet" aria-hidden="false">
    <!-- 聊天框：贴在桌宠右侧（放不下才翻到左边），默认收起 -->
    <transition name="pet-pop">
      <div
        v-if="panelOpen"
        class="pet__bubble"
        :class="`pet__bubble--${bubbleStyle.placement}`"
        :style="bubbleStyle"
        @click.stop
      >
        <div class="pet__panel-head">
          <span class="pet__panel-title">心语树洞</span>
          <button type="button" class="pet__panel-close" title="收起聊天框" @click.stop="closeBubble">
            ×
          </button>
        </div>
        <p class="pet__text">{{ bubbleText }}</p>
        <div class="pet__input-row">
          <el-input
            ref="bubbleInput"
            v-model="draft"
            size="small"
            placeholder="想说什么…"
            maxlength="200"
            @keyup.enter="send"
            @click.stop
          />
          <el-button
            size="small"
            type="primary"
            :loading="sending"
            :disabled="!draft.trim()"
            @click.stop="send"
          >
            发送
          </el-button>
        </div>
        <div class="pet__links">
          <button type="button" class="pet__link" @click.stop="enterChat">进入树洞</button>
          <button type="button" class="pet__link" @click.stop="closeBubble">收起</button>
        </div>
      </div>
    </transition>

    <!-- 问候小气泡：只在没展开聊天框时出现，一句话 + 一个按钮，不抢地方 -->
    <transition name="pet-pop">
      <div
        v-if="hintOpen && !panelOpen"
        class="pet__hint"
        :class="`pet__bubble--${bubbleStyle.placement}`"
        :style="bubbleStyle"
        @click.stop
      >
        <p class="pet__text">{{ bubbleText }}</p>
        <div class="pet__links">
          <button type="button" class="pet__link pet__link--strong" @click.stop="openBubble">
            聊聊
          </button>
          <button type="button" class="pet__link" @click.stop="dismissHint">知道了</button>
        </div>
      </div>
    </transition>

    <!-- 桌宠本体：拖动 / 点击打开 / 右键菜单。
         手机上没有右键，所以 usePetBody 里加了一条手势约定：
         轻点 = 打开聊天框，长按 500ms = 弹出菜单（同右键），拖动 = 换位置。 -->
    <div
      class="pet__body"
      :class="{ 'pet__body--drag': dragging }"
      :style="petStyle"
      role="button"
      tabindex="0"
      :aria-label="body.isMobile.value ? '桌面助手，轻点打开对话，长按弹出菜单' : '桌面助手，点击打开对话，右键更多'"
      @pointerdown="body.onPointerDown"
      @contextmenu="body.onContextMenu"
      @keydown.enter="openBubble"
    >
      <img :src="petImage" alt="" class="pet__img" draggable="false" />
    </div>

    <!-- 右键菜单：第一项就是"打开聊天框"，让它和小三角一样好找 -->
    <transition name="pet-pop">
      <div v-if="menuOpen" class="pet__menu" :style="menuStyle" @click.stop>
        <button type="button" class="pet__menu-item" @click="openBubble">打开聊天框</button>
        <button type="button" class="pet__menu-item" @click="enterChat">打开 AI 树洞</button>
        <button type="button" class="pet__menu-item" @click="closeMenu(); router.push('/student/settings')">
          桌面助手设置
        </button>
        <button
          type="button"
          class="pet__menu-item pet__menu-item--off"
          @click="body.hidePet"
        >
          关闭桌宠
        </button>
      </div>
    </transition>
  </div>
</template>

<style scoped>
/* 容器铺满视口但**不接指针**，只有桌宠本体那一块可点——
   否则一个全屏浮层会把整个页面的点击吃掉 */
.pet {
  position: fixed;
  inset: 0;
  z-index: 1900;
  pointer-events: none;
}

.pet__body {
  position: absolute;
  top: 0;
  left: 0;
  width: 132px;
  transform-origin: bottom left;
  cursor: grab;
  pointer-events: auto;
  user-select: none;
  /* 不放在 left/bottom 上做动画：用 transform 才能跑在合成层，拖起来不掉帧 */
  will-change: transform;
  filter: drop-shadow(0 6px 14px rgba(40, 52, 80, 0.18));
  transition: filter 0.2s ease;
}

.pet__body:hover {
  filter: drop-shadow(0 8px 18px rgba(40, 52, 80, 0.26));
}

.pet__body--drag {
  cursor: grabbing;
}

.pet__img {
  display: block;
  width: 100%;
  height: auto;
  pointer-events: none;
  /* 立绘本身是透明底，加一点点呼吸感就够了，不要上下乱跳 */
  animation: pet-breathe 4.2s ease-in-out infinite;
}

@keyframes pet-breathe {
  0%,
  100% {
    transform: translateY(0);
  }
  50% {
    transform: translateY(-4px);
  }
}

/* 尊重"减少动态效果"的系统设置：不加呼吸动画 */
@media (prefers-reduced-motion: reduce) {
  .pet__img {
    animation: none;
  }
}

.pet__bubble {
  position: absolute;
  width: 300px;
  max-width: calc(100vw - 32px);
  padding: 12px 14px;
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.96);
  backdrop-filter: blur(10px);
  box-shadow: 0 10px 30px rgba(40, 52, 80, 0.16);
  border: 1px solid rgba(255, 255, 255, 0.9);
  pointer-events: auto;
  /* left/top 由 bubbleStyle 给：贴在桌宠右侧，右边放不下就翻到左边（见 script 说明） */
}

/* 左边那句是小三角，指向立绘；面板在右侧时三角在左缘，翻到左侧时三角在右缘 */
.pet__bubble::before,
.pet__hint::before {
  content: '';
  position: absolute;
  top: 18px;
  width: 10px;
  height: 10px;
  background: inherit;
  border: inherit;
  border-radius: 2px;
  transform: rotate(45deg);
}

.pet__bubble--right::before,
.pet__hint.pet__bubble--right::before {
  left: -6px;
  border-right: none;
  border-top: none;
}

.pet__bubble--left::before,
.pet__hint.pet__bubble--left::before {
  right: -6px;
  border-left: none;
  border-bottom: none;
}

.pet__hint {
  position: absolute;
  width: 268px;
  max-width: calc(100vw - 32px);
  padding: 11px 14px;
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.97);
  backdrop-filter: blur(10px);
  box-shadow: 0 10px 30px rgba(40, 52, 80, 0.14);
  border: 1px solid rgba(255, 255, 255, 0.9);
  pointer-events: auto;
}

.pet__panel-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8px;
}

.pet__panel-title {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--xy-text-secondary);
  letter-spacing: 0.02em;
}

.pet__panel-close {
  width: 20px;
  height: 20px;
  padding: 0;
  border: none;
  border-radius: 50%;
  background: none;
  color: var(--xy-text-placeholder);
  font-size: 16px;
  line-height: 1;
  cursor: pointer;
  font-family: inherit;
}

.pet__panel-close:hover {
  background: var(--xy-surface-soft, #f5f3ef);
  color: var(--xy-text);
}

.pet__text {
  margin: 0 0 10px;
  font-size: 13px;
  line-height: 1.75;
  color: var(--xy-text);
  white-space: pre-wrap;
  max-height: 40vh;
  overflow-y: auto;
}

.pet__input-row {
  display: flex;
  gap: 6px;
}

.pet__links {
  display: flex;
  justify-content: flex-end;
  gap: 12px;
  margin-top: 8px;
}

.pet__link {
  padding: 0;
  border: none;
  background: none;
  color: var(--xy-accent, #6b7fb4);
  font-size: 12px;
  cursor: pointer;
  font-family: inherit;
}

.pet__link:hover {
  text-decoration: underline;
}

.pet__link--strong {
  font-weight: 600;
}

.pet__menu {
  position: absolute;
  min-width: 152px;
  padding: 4px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.98);
  box-shadow: 0 8px 24px rgba(40, 52, 80, 0.18);
  border: 1px solid var(--xy-border, #e6e3dd);
  pointer-events: auto;
}

.pet__menu-item {
  display: block;
  width: 100%;
  padding: 7px 10px;
  border: none;
  border-radius: 6px;
  background: none;
  text-align: left;
  font-size: 12.5px;
  color: var(--xy-text-secondary);
  cursor: pointer;
  font-family: inherit;
}

.pet__menu-item:hover {
  background: var(--xy-surface-soft, #f5f3ef);
  color: var(--xy-text);
}

.pet__menu-item--off {
  color: var(--xy-text-placeholder);
}

.pet-pop-enter-active,
.pet-pop-leave-active {
  transition:
    opacity 0.14s ease,
    transform 0.14s ease;
}

.pet-pop-enter-from,
.pet-pop-leave-to {
  opacity: 0;
  transform: translateY(6px) scale(0.97);
}

/* 窄屏上桌宠会挡住大半屏，直接不显示（设置里也关不掉的那种遮挡是不可接受的） */
@media (max-width: 720px) {
  .pet {
    display: none;
  }
}

/* 打印时不出现 */
@media print {
  .pet {
    display: none !important;
  }
}
</style>