<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { usePetBody } from '@/composables/usePetBody'
import { getPsychBookings } from '@/api/booking'
import { getMyReferrals } from '@/api/referral'

/**
 * 心理老师端桌宠（任务11：右键「查看预约和任务进度」）。
 *
 * ── 和学生端那只的区别 ──
 * 学生那只点开是聊天框，它是树洞的入口；
 * 这 **点开是待办**：今天还有几个预约没确认、几条推送单没接。
 * 老师不缺口头发言窗口，缺的是"我下一件事是什么"。
 *
 * ── 为什么不在桌宠里直接操作 ──
 * "确认预约""接单结案"都要看学生信息、写跟进记录，
 * 那是完整页面的活。桌宠只做**提醒与跳转**，
 * 把按钮塞进一个 130px 宽的浮层里，误触的代价是点错人。
 *
 * ── 数字怎么算 ──
 * 全部来自已有接口（/booking 与 /referral），不在前端自己编：
 *   · 待确认预约 —— status 是待确认（status=0）
 *   · 今天的预约 —— 有至少一条日期是今天的活跃单
 *   · 待接单 —— 推送单 status=pending，含"公海"单（还没人接走）
 * 拉不到数据时显示"—"而不是 0：0 会让人以为"今天没事"，那是错误的信息。
 */

const router = useRouter()

const body = usePetBody({ posKey: 'xinyu_pet_pos_psych' })
const { visible, settled, pos, dragging, menuOpen, petStyle, menuStyle, petImage } = body

const loading = ref(false)
const pendingConfirm = ref(null)
const pendingClaim = ref(null)
const todayCount = ref(null)
const expandOpen = ref(false)

/** 有没有需要老师现在就动手的事 —— 决定桌宠头顶要不要冒一个小红点 */
const hasTodo = computed(
  () => (pendingConfirm.value || 0) + (pendingClaim.value || 0) > 0,
)

const todoText = computed(() => {
  if (loading.value) return '正在看看今天有什么…'
  if (pendingConfirm.value == null && pendingClaim.value == null) {
    return '暂时没拿到待办，稍后再看看。'
  }
  const parts = []
  if (pendingClaim.value) parts.push(`${pendingClaim.value} 条推送单等你接单`)
  if (pendingConfirm.value) parts.push(`${pendingConfirm.value} 个预约等你确认`)
  if (todayCount.value) parts.push(`今天有 ${todayCount.value} 个预约`)
  if (!parts.length) return '今天没有待办，辛苦了。'
  return parts.join('，') + '。'
})

async function loadTodo() {
  loading.value = true
  const today = new Date()
  const ymd = `${today.getFullYear()}-${String(today.getMonth() + 1).padStart(2, '0')}-${String(today.getDate()).padStart(2, '0')}`

  // 两个接口互不影响：一个挂了另一个照样显示
  const [bookings, referrals] = await Promise.allSettled([getPsychBookings(), getMyReferrals()])

  if (bookings.status === 'fulfilled') {
    const list = Array.isArray(bookings.value) ? bookings.value : []
    const active = list.filter((b) => b.status === 0 || b.status === 1)
    pendingConfirm.value = list.filter((b) => b.status === 0).length
    todayCount.value = active.filter((b) => b.date === ymd).length
  } else {
    pendingConfirm.value = null
    todayCount.value = null
  }

  if (referrals.status === 'fulfilled') {
    const list = Array.isArray(referrals.value) ? referrals.value : []
    pendingClaim.value = list.filter((r) => r.status === 'pending').length
  } else {
    pendingClaim.value = null
  }

  loading.value = false
}

/**
 * 设置页改完桌宠开关/大小后会广播 `xinyu:pet-scale`，
 * {@link StaffDeskPet} 转发成 `xinyu:pet-refresh` 落到这里：
 * 重读设置 → 重新夹回屏幕内。
 */
async function onRefresh() {
  await body.reload()
  body.reclamp?.()
}

onMounted(async () => {
  window.addEventListener('xinyu:pet-refresh', onRefresh)
  const shown = await body.init()
  if (shown) {
    await loadTodo()
    // 有推过来的单要人接，就把尾巴（其实是"冒个泡"）亮出来
    if (hasTodo.value) {
      setTimeout(() => {
        expandOpen.value = true
        setTimeout(() => (expandOpen.value = false), 6000)
      }, 1500)
    }
  }
})

onBeforeUnmount(() => window.removeEventListener('xinyu:pet-refresh', onRefresh))

function toggle() {
  expandOpen.value = !expandOpen.value
  if (expandOpen.value) loadTodo()
}

function go(path, query) {
  body.closeMenu()
  expandOpen.value = false
  router.push({ path, query })
}
</script>

<template>
  <div v-if="visible && settled" class="pet">
    <!-- 待办小卡：点桌宠或右键打开 -->
    <transition name="pet-pop">
      <div
        v-if="expandOpen"
        class="pet__panel"
        :style="{ left: `${pos.x + 140}px`, top: `${pos.y + 40}px` }"
        @click.stop
      >
        <div class="pet__panel-head">
          <span>今天的事</span>
          <button type="button" class="pet__panel-x" @click="expandOpen = false">收起</button>
        </div>
        <p class="pet__panel-text">{{ todoText }}</p>
        <div class="pet__panel-actions">
          <button type="button" class="pet__act" @click="go('/psych/bookings')">预约管理</button>
          <button type="button" class="pet__act" @click="go('/psych/students')">推送单</button>
          <button type="button" class="pet__act" @click="go('/psych/schedule')">排班</button>
        </div>
        <p v-if="loading" class="pet__panel-hint">刷新中…</p>
      </div>
    </transition>

    <!-- 桌宠本体 -->
    <div
      class="pet__body"
      :class="{ 'pet__body--drag': dragging }"
      :style="petStyle"
      role="button"
      tabindex="0"
      aria-label="桌面助手，按回车查看今天的预约与推送单"
      @pointerdown="body.onPointerDown"
      @contextmenu="body.onContextMenu"
      @keydown.enter="toggle"
    >
      <img :src="petImage" alt="" class="pet__img" draggable="false" />
      <span v-if="hasTodo" class="pet__dot" aria-hidden="true" />
    </div>

    <!-- 右键菜单 -->
    <transition name="pet-pop">
      <div v-if="menuOpen" class="pet__menu" :style="menuStyle" @click.stop>
        <button type="button" class="pet__menu-item" @click="toggle(); body.closeMenu()">
          查看预约和任务进度
        </button>
        <button type="button" class="pet__menu-item" @click="go('/psych/bookings')">
          打开预约管理
        </button>
        <button type="button" class="pet__menu-item" @click="go('/psych/students')">
          打开推送单
        </button>
        <button type="button" class="pet__menu-item" @click="go('/psych/settings')">
          桌面助手设置
        </button>
        <button type="button" class="pet__menu-item pet__menu-item--off" @click="body.hidePet">
          关闭桌宠
        </button>
      </div>
    </transition>
  </div>
</template>

<style scoped>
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
  animation: pet-breathe 4.2s ease-in-out infinite;
}

/* 有活干就冒个红点——老师端不常盯着这一页，红点比什么都省事 */
.pet__dot {
  position: absolute;
  top: 8px;
  right: 12px;
  width: 10px;
  height: 10px;
  border-radius: 50%;
  background: #f56c6c;
  box-shadow: 0 0 0 3px rgba(245, 108, 108, 0.22);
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

.pet__panel {
  position: absolute;
  width: 248px;
  padding: 12px 14px;
  border-radius: 12px;
  background: #fffdfb;
  border: 1px solid rgba(120, 110, 100, 0.16);
  box-shadow: 0 12px 32px rgba(40, 52, 80, 0.16);
  pointer-events: auto;
}

.pet__panel-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 12.5px;
  font-weight: 650;
  color: #3a3632;
}

.pet__panel-x {
  border: none;
  background: transparent;
  font-size: 11.5px;
  color: #8d867e;
  cursor: pointer;
  font-family: inherit;
}

.pet__panel-text {
  margin: 8px 0 0;
  font-size: 12.5px;
  line-height: 1.65;
  color: #4a4540;
}

.pet__panel-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 10px;
}

.pet__act {
  padding: 4px 10px;
  border-radius: 7px;
  border: 1px solid rgba(120, 140, 200, 0.4);
  background: #f3f6fd;
  color: #4a5b8c;
  font-size: 11.5px;
  cursor: pointer;
  font-family: inherit;
}

.pet__act:hover {
  background: #e7edfa;
}

.pet__panel-hint {
  margin: 8px 0 0;
  font-size: 11px;
  color: #a09a92;
}

.pet__menu {
  position: absolute;
  min-width: 172px;
  padding: 5px;
  border-radius: 10px;
  background: #fffdfb;
  border: 1px solid rgba(120, 110, 100, 0.16);
  box-shadow: 0 10px 26px rgba(40, 52, 80, 0.16);
  pointer-events: auto;
}

.pet__menu-item {
  display: block;
  width: 100%;
  padding: 7px 10px;
  border: none;
  border-radius: 7px;
  background: transparent;
  text-align: left;
  font-size: 12.5px;
  color: #4a4540;
  cursor: pointer;
  font-family: inherit;
}

.pet__menu-item:hover {
  background: #f4f1ed;
}

.pet__menu-item--off {
  color: #a0604f;
}

.pet-pop-enter-active,
.pet-pop-leave-active {
  transition:
    opacity 0.16s ease,
    transform 0.16s ease;
}

.pet-pop-enter-from,
.pet-pop-leave-to {
  opacity: 0;
  transform: translateY(4px);
}

@media (prefers-reduced-motion: reduce) {
  .pet__img {
    animation: none;
  }
}

@media (max-width: 720px), print {
  .pet {
    display: none;
  }
}
</style>