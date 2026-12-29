<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { usePetBody } from '@/composables/usePetBody'
import { getAlertStatistics, getCrisisPending } from '@/api/alert'

/**
 * 辅导员端桌宠（优化8：「辅导员端桌宠不见了，要恢复」）。
 *
 * ── 三端桌宠的分工 ──
 *   学生端 —— 点开是聊天框（树洞的入口）
 *   老师端 —— 点开是待办（预约 + 推送单）
 *   辅导员 —— 点开是**值班面板**：危机工单几条、待处理几条，一键跳看板
 * 三个都需要"学生在墙角陪着你"的那点人味，但只有学生端需要对话框。
 *
 * ── 数字全部来自已有接口 ──
 * `/alert/statistics/overview` 给待处理/危机/高危的总数，
 * `/alert/crisis/pending` 给值班通道里真正"等着人动"的那几条。
 * **不做任何前端推算**：危机单到底算不算"待处理"由后端定义，
 * 前端再算一遍就会出现"角标说 3 条、点进去 5 条"。
 *
 * 拉不到数据时显示"—"而不是 0：0 会让人以为"今天没事"，那是错误的信息。
 */

const router = useRouter()

const body = usePetBody({ posKey: 'xinyu_pet_pos_counselor' })
const { visible, settled, pos, dragging, menuOpen, petStyle, menuStyle, petImage } = body

const loading = ref(false)
const crisisPending = ref(null)
const pending = ref(null)
const crisisTotal = ref(null)
const expandOpen = ref(false)

/** 有危机单等着处置就冒红点 —— 辅导员端最要紧的就是这件事 */
const hasTodo = computed(() => (crisisPending.value || 0) > 0)

const panelText = computed(() => {
  if (loading.value) return '正在看看今天的工单…'
  if (crisisPending.value == null && pending.value == null) {
    return '暂时没拿到工单数据，稍后再看看。'
  }
  const parts = []
  if (crisisPending.value) parts.push(`${crisisPending.value} 条危机工单等你处置`)
  if (pending.value) parts.push(`${pending.value} 条待处理`)
  if (crisisTotal.value) parts.push(`今年累计危机 ${crisisTotal.value} 条`)
  if (!parts.length) return '管辖范围内暂时没有待处理的工单，辛苦了。'
  return parts.join('，') + '。'
})

async function loadTodo() {
  loading.value = true
  // 两个接口互不影响：一个挂了另一个照样显示
  const [stats, crisis] = await Promise.allSettled([
    getAlertStatistics(),
    getCrisisPending(),
  ])

  if (stats.status === 'fulfilled' && stats.value) {
    const s = stats.value
    pending.value = Number(s.pending ?? s.pendingCount ?? 0)
    crisisTotal.value = Number(s.crisis ?? s.crisisCount ?? 0)
  } else {
    pending.value = null
    crisisTotal.value = null
  }

  if (crisis.status === 'fulfilled') {
    const list = Array.isArray(crisis.value) ? crisis.value : []
    crisisPending.value = list.length
  } else {
    crisisPending.value = null
  }

  loading.value = false
}

/**
 * 设置页改完桌宠开关/大小后会广播 `xinyu:pet-scale`，
 * {@link StaffDeskPet} 转发成 `xinyu:pet-refresh` 落到这里：
 * 重读设置 → 重新夹回屏幕内。少了这一句，老师端改完大小要刷新才生效。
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

function go(path) {
  body.closeMenu()
  expandOpen.value = false
  router.push(path)
}
</script>

<template>
  <div v-if="visible && settled" class="pet">
    <!-- 值班小卡 -->
    <transition name="pet-pop">
      <div
        v-if="expandOpen"
        class="pet__panel"
        :style="{ left: `${pos.x + 140}px`, top: `${pos.y + 40}px` }"
        @click.stop
      >
        <div class="pet__panel-head">
          <span>值班情况</span>
          <button type="button" class="pet__panel-x" @click="expandOpen = false">收起</button>
        </div>
        <p class="pet__panel-text">{{ panelText }}</p>
        <div class="pet__panel-actions">
          <button type="button" class="pet__act" @click="go('/counselor/alerts')">预警看板</button>
          <button type="button" class="pet__act" @click="go('/counselor/dashboard')">工作台</button>
          <button type="button" class="pet__act" @click="go('/counselor/screen')">数据大屏</button>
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
      aria-label="桌面助手，按回车查看值班情况"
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
          查看值班情况
        </button>
        <button type="button" class="pet__menu-item" @click="go('/counselor/alerts')">
          打开预警看板
        </button>
        <button type="button" class="pet__menu-item" @click="go('/counselor/students')">
          打开学生列表
        </button>
        <button type="button" class="pet__menu-item" @click="go('/counselor/settings')">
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

/* 有危机单就冒红点——辅导员端最要紧的就是这件事 */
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
  background: #fff;
  border: 1px solid rgba(90, 120, 160, 0.18);
  box-shadow: 0 12px 32px rgba(40, 52, 80, 0.16);
  pointer-events: auto;
}

.pet__panel-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 12.5px;
  font-weight: 650;
  color: #33404d;
}

.pet__panel-x {
  border: none;
  background: transparent;
  font-size: 11.5px;
  color: #8d97a1;
  cursor: pointer;
  font-family: inherit;
}

.pet__panel-text {
  margin: 8px 0 0;
  font-size: 12.5px;
  line-height: 1.65;
  color: #44505c;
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
  border: 1px solid rgba(90, 130, 200, 0.35);
  background: #f2f7fd;
  color: #3f5f8c;
  font-size: 11.5px;
  cursor: pointer;
  font-family: inherit;
}

.pet__act:hover {
  background: #e5eefa;
}

.pet__panel-hint {
  margin: 8px 0 0;
  font-size: 11px;
  color: #a0a8b2;
}

.pet__menu {
  position: absolute;
  min-width: 152px;
  padding: 4px;
  border-radius: 10px;
  background: #fff;
  border: 1px solid rgba(90, 120, 160, 0.18);
  box-shadow: 0 8px 24px rgba(40, 52, 80, 0.18);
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
  color: #44505c;
  cursor: pointer;
  font-family: inherit;
}

.pet__menu-item:hover {
  background: #f1f5fa;
}

.pet__menu-item--off {
  color: #a0604f;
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