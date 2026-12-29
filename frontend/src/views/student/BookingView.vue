<script setup>
import { computed, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { cancelBooking, createBooking, getBookingSlots, getMyBookings } from '@/api/booking'

/**
 * 学生端「预约心理老师」（任务9）。
 *
 * ── 这个页面在解决什么 ──
 *
 * 不是"把空档列出来让用户点"。真正的难点是：**很多学生走到这一步就不动了**。
 * 所以页面里刻意做了三件事：
 * 1. 把"要不要去"的心理成本往下压：写清楚"聊什么""会被谁看到""不去也行"，
 *    这些在一份空档表里是看不出来的，但不写，学生就会在点下去之前去找别的理由。
 * 2. 第一次约的人不知道"说些什么"，所以留了「想聊的事情」输入框，并给了几个常见例子。
 *    这一栏是**可选**的 —— 强制填写会把"我最近不太好但说不清"的人挡在门外。
 * 3. 约完立刻能看见"等老师确认"，而不是一个空表让人怀疑点没点上。
 *
 * ── 为什么只显示 P1/P2 这类编号 ──
 *
 * 学生的顾虑很具体："万一约到的是室友的家长""万一是给我们上过课的人"。
 * 一看到名字，学生就会先去搜这个人，于是"约了再说"变成"先判断值不值得约"——
 * 而那恰好是最需要被打断的一步。编号稳定（同一个老师每次都一样），
 * 所以"上次聊得还行，这次还想找 P2"仍然成立。
 */

const loading = ref(true)
const busy = ref(false)

/** 全部空档 */
const slots = ref([])
/** 我的预约 */
const mine = ref([])

/** 按日期分组后的空档：[{ date, weekday, items: [] }] */
const groups = computed(() => {
  const map = new Map()
  for (const s of slots.value) {
    if (!map.has(s.date)) map.set(s.date, [])
    map.get(s.date).push(s)
  }
  return [...map.entries()]
    .sort((a, b) => (a[0] < b[0] ? -1 : 1))
    .map(([date, items]) => ({
      date,
      weekday: weekdayOf(date),
      dayLabel: `${date.slice(5, 7)}/${date.slice(8, 10)}`,
      items: items.sort((x, y) => String(x.startTime).localeCompare(String(y.startTime))),
    }))
})

/** 未完成的预约（标题区用来提示"你已经约了"） */
const activeMine = computed(() => mine.value.filter((b) => b.status === 0 || b.status === 1))
const historyMine = computed(() => mine.value.filter((b) => b.status !== 0 && b.status !== 1))

const hasOpen = computed(() => slots.value.length > 0)

// ── 下单对话框 ────────────────────────────────────────────────────────────
const dialog = ref(false)
const target = ref(null)
const topic = ref('')
const submitting = ref(false)

const TOPIC_HINTS = [
  '最近总是睡不好',
  '和室友相处有压力',
  '对考试特别紧张',
  '心里闷闷的，说不清原因',
]

function weekdayOf(date) {
  const names = ['周日', '周一', '周二', '周三', '周四', '周五', '周六']
  return names[new Date(`${date}T00:00:00`).getDay()]
}

/** "09:00:00" → "09:00" */
function hm(time) {
  return String(time || '').slice(0, 5)
}

async function load() {
  loading.value = true
  try {
    // 两个接口互不依赖：任何一个失败都不该让另一块空白
    const [slotList, mineList] = await Promise.all([
      getBookingSlots().catch(() => []),
      getMyBookings().catch(() => []),
    ])
    slots.value = slotList || []
    mine.value = mineList || []
  } finally {
    loading.value = false
  }
}

function openDialog(slot) {
  if (slot.taken) return
  target.value = slot
  topic.value = ''
  dialog.value = true
}

async function submit() {
  if (!target.value) return
  submitting.value = true
  try {
    await createBooking({ slotId: target.value.id, topic: topic.value.trim() || undefined })
    dialog.value = false
    ElMessage.success('约好了，等老师确认')
    await load()
  } catch {
    // 常见失败是"这个时段刚被别人约走了"——拦截器已经弹过 msg，这里只需刷新
    await load()
  } finally {
    submitting.value = false
  }
}

async function cancel(booking) {
  try {
    await ElMessageBox.confirm(
      `取消 ${booking.label} 的这次预约吗？取消后这个时间会释放给其他同学。`,
      '取消预约',
      { confirmButtonText: '取消预约', cancelButtonText: '再想想', type: 'warning' },
    )
  } catch {
    return
  }
  busy.value = true
  try {
    await cancelBooking(booking.id)
    ElMessage.success('已取消')
    await load()
  } finally {
    busy.value = false
  }
}

function statusTagType(status) {
  return { 0: 'warning', 1: 'primary', 2: 'success', 3: 'info', 4: 'danger' }[status] || 'info'
}

onMounted(load)
</script>

<template>
  <div class="xy-page bk">
    <h1 class="xy-page-title">预约心理老师</h1>
    <p class="xy-page-desc">
      和专业老师聊一聊，是一次正常的求助，不丢人，也不会写进任何成绩或评语。
    </p>

    <!-- 已经在路上的预约 -->
    <el-alert
      v-if="activeMine.length"
      type="success"
      :closable="false"
      show-icon
      class="bk__notice"
    >
      <template #title>
        你有一个待进行的预约：{{ activeMine[0].label }}（{{ activeMine[0].statusText }}）
      </template>
      <span v-if="activeMine[0].status === 0">
        老师在确认中。到点前记得来，不来会被记成「未到场」。
      </span>
      <span v-else>老师已经确认了，到点前 5 分钟到心理中心就可以。</span>
    </el-alert>

    <div class="bk__grid">
      <!-- 左：可约空档 -->
      <section class="bk__main xy-card">
        <div class="bk__head">
          <div class="bk__head-title">选一个时间</div>
          <el-tag v-if="hasOpen" type="info" effect="plain" round>
            共 {{ slots.length }} 个时段可约
          </el-tag>
        </div>

        <el-skeleton v-if="loading" :rows="5" animated />

        <el-empty
          v-else-if="!hasOpen"
          description="近四周还没有老师开放的可约时间"
        >
          <p class="bk__empty-tip">
            老师一般会在周初集中开放本周的时段，过一两天再来看看；<br />
            如果最近状态很不好，不用等预约——直接去心理中心，工作日白天都有人。
          </p>
        </el-empty>

        <template v-else>
          <div v-for="g in groups" :key="g.date" class="bk__group">
            <div class="bk__day">
              <span class="bk__day-num">{{ g.dayLabel }}</span>
              <span class="bk__day-week">{{ g.weekday }}</span>
            </div>
            <div class="bk__items">
              <button
                v-for="s in g.items"
                :key="s.id"
                class="bk__slot"
                :class="{ 'bk__slot--taken': s.taken }"
                :disabled="s.taken"
                @click="openDialog(s)"
              >
                <span class="bk__slot-time">{{ hm(s.startTime) }}–{{ hm(s.endTime) }}</span>
                <span class="bk__slot-code">{{ s.psychCode }} 老师</span>
                <span class="bk__slot-state">{{ s.taken ? '已被约' : '可约' }}</span>
              </button>
            </div>
          </div>
        </template>
      </section>

      <!-- 右：我的预约 + 说明 -->
      <aside class="bk__side">
        <section class="bk__panel xy-card">
          <div class="bk__head">
            <div class="bk__head-title">我的预约</div>
          </div>

          <el-skeleton v-if="loading" :rows="3" animated />

          <el-empty v-else-if="!mine.length" :image-size="70" description="还没有约过" />

          <template v-else>
            <div v-for="b in mine" :key="b.id" class="bk__mine">
              <div class="bk__mine-top">
                <span class="bk__mine-time">{{ b.label }}</span>
                <el-tag :type="statusTagType(b.status)" size="small" effect="light">
                  {{ b.statusText }}
                </el-tag>
              </div>
              <div class="bk__mine-meta">
                {{ b.psychCode }} 老师
                <span v-if="b.topic">· {{ b.topic }}</span>
              </div>
              <div v-if="b.canCancel" class="bk__mine-actions">
                <el-button link type="danger" :disabled="busy" @click="cancel(b)">
                  取消这次预约
                </el-button>
              </div>
            </div>
          </template>
        </section>

        <section class="bk__panel bk__panel--plain xy-card">
          <div class="bk__head-title">去之前，你可能想知道</div>
          <ul class="bk__faq">
            <li>
              <b>聊什么？</b>什么都可以。说不清"为什么难受"也没关系，这本身就是可以聊的事。
            </li>
            <li>
              <b>会被别人知道吗？</b>内容只你和老师知道。系统里只有"你约过、来过没有"，
              不带谈话记录。
            </li>
            <li>
              <b>老师是谁？</b>先按编号排班，见面时老师会自我介绍。想找上次那位，
              记下编号（比如 P2），下次优先约同一编号的时段。
            </li>
            <li>
              <b>临时来不了？</b>提前取消就好，取消不算违约。真有事错过也没关系，
              标记只是为了老师知道时间空出来了。
            </li>
          </ul>
        </section>
      </aside>
    </div>

    <!-- 下单对话框 -->
    <el-dialog
      v-model="dialog"
      :title="target ? `预约 ${target.label}` : '预约'"
      width="480px"
      align-center
    >
      <div v-if="target" class="bk__confirm">
        <p>
          时间：<b>{{ target.label }}</b>　老师：<b>{{ target.psychCode }}</b>
        </p>
        <div class="bk__topic">
          <div class="bk__topic-label">
            想聊的事情 <span class="bk__optional">（可以不填）</span>
          </div>
          <el-input
            v-model="topic"
            type="textarea"
            :rows="3"
            maxlength="480"
            show-word-limit
            placeholder="一句话就行，比如「最近总是睡不好」。不想写也可以，见面再聊。"
          />
          <div class="bk__chips">
            <el-tag
              v-for="h in TOPIC_HINTS"
              :key="h"
              class="bk__chip"
              effect="plain"
              @click="topic = h"
            >
              {{ h }}
            </el-tag>
          </div>
        </div>
        <p class="bk__tip">
          约上之后老师会确认。这段时间只会为你保留，别的同学就约不到了 ——
          如果临时有变，记得回来取消。
        </p>
      </div>
      <template #footer>
        <el-button @click="dialog = false">再想想</el-button>
        <el-button type="primary" :loading="submitting" @click="submit">确认预约</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.bk__notice {
  margin-bottom: 16px;
  border-radius: var(--xy-radius-sm);
}

.bk__grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 340px;
  gap: 16px;
  align-items: start;
}

.bk__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding-bottom: 12px;
  border-bottom: 1px solid var(--xy-border);
  margin-bottom: 16px;
}

.bk__head-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--xy-text);
}

/* ── 空档 ── */
.bk__group {
  display: flex;
  gap: 16px;
  padding: 12px 0;
  border-bottom: 1px dashed var(--xy-border);
}

.bk__group:last-child {
  border-bottom: none;
}

.bk__day {
  width: 62px;
  flex: none;
  padding-top: 8px;
}

.bk__day-num {
  display: block;
  font-size: 16px;
  font-weight: 600;
  color: var(--xy-text);
  font-variant-numeric: tabular-nums;
}

.bk__day-week {
  font-size: 12px;
  color: var(--xy-text-muted);
}

.bk__items {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
}

.bk__slot {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 10px 14px;
  min-width: 132px;
  text-align: left;
  border: 1px solid var(--xy-border);
  border-radius: var(--xy-radius-sm);
  background: var(--xy-surface, #fff);
  cursor: pointer;
  transition: border-color 0.15s, box-shadow 0.15s, transform 0.15s;
}

.bk__slot:hover:not(:disabled) {
  border-color: var(--xy-accent);
  box-shadow: 0 2px 10px rgb(0 0 0 / 6%);
  transform: translateY(-1px);
}

.bk__slot-time {
  font-size: 14px;
  font-weight: 600;
  color: var(--xy-text);
  font-variant-numeric: tabular-nums;
}

.bk__slot-code {
  font-size: 12px;
  color: var(--xy-text-muted);
}

.bk__slot-state {
  font-size: 11px;
  color: var(--xy-accent);
}

/* 被约掉的时段仍然显示：让学生看到"这里确实有人约"，
   而不是整片空白让他以为老师压根没排班 */
.bk__slot--taken {
  cursor: not-allowed;
  opacity: 0.55;
  background: var(--xy-bg-soft, #f7f8fa);
}

.bk__slot--taken .bk__slot-state {
  color: var(--xy-text-muted);
}

.bk__empty-tip {
  margin-top: 8px;
  font-size: 12.5px;
  line-height: 1.9;
  color: var(--xy-text-muted);
  text-align: center;
}

/* ── 侧栏 ── */
.bk__side {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.bk__panel--plain {
  padding-top: 16px;
}

.bk__mine {
  padding: 12px 0;
  border-bottom: 1px dashed var(--xy-border);
}

.bk__mine:last-child {
  border-bottom: none;
}

.bk__mine-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.bk__mine-time {
  font-size: 13.5px;
  font-weight: 600;
  color: var(--xy-text);
}

.bk__mine-meta {
  margin-top: 4px;
  font-size: 12px;
  color: var(--xy-text-muted);
  word-break: break-all;
}

.bk__mine-actions {
  margin-top: 6px;
}

.bk__faq {
  margin: 12px 0 0;
  padding: 0;
  list-style: none;
}

.bk__faq li {
  position: relative;
  padding-left: 14px;
  margin-bottom: 12px;
  font-size: 12.5px;
  line-height: 1.85;
  color: var(--xy-text-muted);
}

.bk__faq li::before {
  content: '';
  position: absolute;
  left: 0;
  top: 8px;
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: var(--xy-accent);
  opacity: 0.5;
}

.bk__faq b {
  color: var(--xy-text);
  font-weight: 600;
}

/* ── 对话框 ── */
.bk__confirm p {
  margin: 0 0 14px;
  font-size: 13.5px;
  color: var(--xy-text);
}

.bk__topic-label {
  font-size: 13px;
  font-weight: 600;
  color: var(--xy-text);
  margin-bottom: 8px;
}

.bk__optional {
  font-weight: 400;
  color: var(--xy-text-muted);
}

.bk__chips {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 10px;
}

.bk__chip {
  cursor: pointer;
}

.bk__tip {
  margin: 14px 0 0;
  font-size: 12px;
  line-height: 1.8;
  color: var(--xy-text-muted);
}

@media (max-width: 960px) {
  .bk__grid {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>