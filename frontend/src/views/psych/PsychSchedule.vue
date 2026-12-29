<script setup>
import { computed, onMounted, ref } from 'vue'
import { closePsychSlot, getPsychCalendar, openPsychSlot, updatePsychSlot } from '@/api/booking'
import EmptyState from '@/components/common/EmptyState.vue'
import { ElMessage, ElMessageBox } from 'element-plus'

/**
 * 我的排班：开放哪些时段给学生约。
 *
 * ── 为什么是"按周铺 + 点格子开/关"，而不是"新建一个时段"表单 ──
 * 排班是一件**重复且低频思考**的事：周三下午 2 点到 4 点，每周都开。
 * 表单每次都要选日期、填两个时间、点保存，做十几遍就没人愿意用了。
 * 这里的做法是：默认给出下一周工作日 09:00 / 10:00 / 14:00 / 15:00 四个整点档，
 * 点一下就是开、再点一下就是关 —— 一次点击 = 一个可约时段。
 *
 * ── 为什么"有预约的格子不能关" ──
 * 后端会拒（BookingService.closeSlot），前端置灰是为了避免
 * "点了、报错了、不知道为什么"。规则：一个格子一旦学生约了，
 * 就只能等这笔预约走完（完成/爽约/取消），期间不能把这个人"关掉"。
 */

const loading = ref(false)
const weeks = ref([])
const weekOffset = ref(0)

/** 每天给四个整点档（老师想加更细的时段走"自定义"对话框） */
const HOURS = ['09:00', '10:00', '14:00', '15:00']

const CUSTOM_HOURS = [
  '08:00', '09:00', '10:00', '11:00', '12:00',
  '13:00', '14:00', '15:00', '16:00', '17:00', '18:00', '19:00',
]

const customVisible = ref(false)
const customForm = ref({ date: '', startTime: '14:00', endTime: '14:50' })

/**
 * 编辑模式：同一个对话框既用来"新开一个时段"，也用来"改一个已经有人的时段"。
 *
 * ── 为什么改时段要单独一条接口 ──
 * 「关闭再重开」在语义上不是"改时间"：`uk_psych_slot(psych_id, slot_date, start_time)`
 * 会让"改到同一个开始时间的另一天"撞唯一键，而且中途失败会留下一个被关掉的洞。
 * 后端 `updateSlot` 在一条事务里校验 + 改写，前端只需要把 slotId 带上。
 */
const editingId = ref(null)

const range = computed(() => {
  const cols = []
  for (let i = 0; i < 7; i += 1) {
    const d = new Date()
    d.setDate(d.getDate() + weekOffset.value * 7 + i)
    // 只给下周一到下周日：这周已经过去的日子排了也没人能约
    cols.push(d)
  }
  return cols
})

const from = computed(() => fmt(range.value[0]))
const to = computed(() => fmt(range.value[6]))

onMounted(load)

function fmt(d) {
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`
}

function weekdayOf(d) {
  return ['周日', '周一', '周二', '周三', '周四', '周五', '周六'][d.getDay()]
}

async function load() {
  loading.value = true
  try {
    const data = (await getPsychCalendar({ from: from.value, to: to.value })) ?? []
    weeks.value = data
  } finally {
    loading.value = false
  }
}

function slotsOf(date) {
  const row = weeks.value.find((w) => w.date === fmt(date))
  return row?.slots ?? []
}

/**
 * 找出某天某个整点档的状态。
 * 没记录 = 没开；status=1 = 已开放；status=0 = 手动关了。
 * 这四个整点里前端只关心"有没有这个 slot"，因为关闭是删除式语义
 * （closeSlot 不是软删，是 status=0 不再下发），所以关掉的格子和从没开过的
 * 看起来一样 —— 这是刻意的：老师不需要知道"我上次关过它"。
 */
function stateOf(date, hour) {
  const slot = slotsOf(date).find((s) => s.startTime.startsWith(hour))
  if (!slot) return { open: false, slot: null }
  return { open: slot.status === 1, slot }
}

async function toggle(date, hour) {
  const st = stateOf(date, hour)
  if (st.slot?.taken) {
    ElMessage.warning('这个时段已经有学生约了，要等这笔预约走完才能关')
    return
  }
  try {
    if (st.open && st.slot) {
      await closePsychSlot(st.slot.slotId)
      ElMessage.success('已关闭这个时段')
    } else {
      await openPsychSlot({ date: fmt(date), startTime: hour, endTime: endOfHour(hour) })
      ElMessage.success('已开放，学生端马上能看到')
    }
    load()
  } catch (e) {
    /* 接口层已提示 */
  }
}

async function submitCustom() {
  const { date, startTime, endTime } = customForm.value
  if (!date || !startTime || !endTime) {
    ElMessage.warning('日期和时间都要填')
    return
  }
  if (endTime <= startTime) {
    ElMessage.warning('结束时间要晚于开始时间')
    return
  }
  try {
    if (editingId.value) {
      await updatePsychSlot(editingId.value, { date, startTime, endTime })
      ElMessage.success('时段已修改')
    } else {
      await openPsychSlot({ date, startTime, endTime })
      ElMessage.success('已开放')
    }
    customVisible.value = false
    editingId.value = null
    load()
  } catch (e) {
    /* 接口层已提示 */
  }
}

/** 打开"改这个时段"：把格子原来的日期与起止时间填进对话框 */
function editSlot(d, hour) {
  const st = stateOf(d, hour)
  if (!st.slot) {
    // 没开过的格子直接走"开放"，让"点一下就有"这件事不被多一次点击打断
    openCustom(fmt(d), hour)
    return
  }
  editingId.value = st.slot.slotId
  customForm.value = {
    date: fmt(d),
    startTime: (st.slot.startTime ?? hour).slice(0, 5),
    endTime: (st.slot.endTime ?? '').slice(0, 5) || '15:00',
  }
  customVisible.value = true
}

function openCustom(date = '', hour = '14:00') {
  editingId.value = null
  customForm.value = { date, startTime: hour, endTime: endOfHour(hour) }
  customVisible.value = true
}

/**
 * "09:00" → "09:50"（一个时段 50 分钟，与学生端文案一致）。
 *
 * ⚠️ 这里**不要跨到下一小时**。早先写成 hour+1 再拼 ":50"，
 * 得到的是 09:00-10:50（1 小时 50 分），有两个后果：
 * 1. 学生端显示"09:00-10:50"，看着像个笔误；
 * 2. 格子只按 startTime 匹配，10:00 那一格仍显示"空闲"，
 *    老师再点 10:00 → 后端报"和已有 09:00 那个时段重叠了"。
 * 所以时段必须收在本小时内，格子的"空闲"才和真实可约性一致。
 */
function endOfHour(hour) {
  return `${hour.slice(0, 2)}:50`
}

function shiftWeek(delta) {
  // 只允许往后看四周、不能看过去（过去的排班改了也没意义）
  const next = weekOffset.value + delta
  if (next < 0 || next > 4) return
  weekOffset.value = next
  load()
}

async function closeWithConfirm(slot) {
  try {
    await ElMessageBox.confirm(
      '关闭后学生端就看不见这个时段了。已经有预约的时段不能关。',
      '关闭时段',
      { type: 'warning', confirmButtonText: '关闭', cancelButtonText: '算了' },
    )
    await closePsychSlot(slot.slotId)
    ElMessage.success('已关闭')
    load()
  } catch (e) {
    /* 用户取消 或 接口层已提示 */
  }
}
</script>

<template>
  <div class="xy-page">
    <div class="psch__head">
      <div>
        <h1 class="xy-page-title">我的排班</h1>
        <p class="xy-page-desc">
          点一下格子就是"这个时段可以约"；再点一下取消。灰掉的是已经有人约了。
        </p>
      </div>
      <div class="xy-flex xy-gap-sm">
        <el-button plain @click="openCustom()">自定义时段</el-button>
        <el-button :disabled="weekOffset <= 0" @click="shiftWeek(-1)">
          <el-icon><ArrowLeft /></el-icon>上一周
        </el-button>
        <el-button :disabled="weekOffset >= 4" @click="shiftWeek(1)">
          下一周<el-icon><ArrowRight /></el-icon>
        </el-button>
      </div>
    </div>

    <div v-loading="loading" class="psch__grid">
      <div v-for="d in range" :key="fmt(d)" class="psch__day xy-card">
        <div class="psch__day-head">
          <span class="psch__wd">{{ weekdayOf(d) }}</span>
          <span class="psch__date">{{ d.getMonth() + 1 }}/{{ d.getDate() }}</span>
        </div>
        <div class="psch__slots">
          <button
            v-for="hour in HOURS"
            :key="hour"
            type="button"
            class="psch__slot"
            :class="{
              'psch__slot--open': stateOf(d, hour).open,
              'psch__slot--taken': stateOf(d, hour).slot?.taken,
            }"
            @click="toggle(d, hour)"
          >
            <span class="psch__time">{{ hour }}</span>
            <span class="psch__tag">
              <template v-if="stateOf(d, hour).slot?.taken">
                {{ stateOf(d, hour).slot.studentName || '已约' }}
              </template>
              <template v-else-if="stateOf(d, hour).open">可约</template>
              <template v-else>空闲</template>
            </span>
            <!-- 改时间单独一个按钮：点格子本体是"开/关"，语义不能被改时间挤掉 -->
            <span
              v-if="stateOf(d, hour).slot"
              class="psch__edit"
              role="button"
              tabindex="0"
              title="修改这个时段的时间"
              @click.stop="editSlot(d, hour)"
              @keydown.enter.stop="editSlot(d, hour)"
            >改</span>
          </button>
        </div>
      </div>
    </div>

    <EmptyState
      v-if="!loading && weeks.length === 0"
      compact
      title="这一周还没有任何时段"
      description="点上面的格子开放时段，学生端就能看到并预约。"
    />

    <div class="psch__hint xy-card">
      <h3 class="psch__hint-title">排班的几条约定</h3>
      <ul class="psch__hint-list">
        <li>一个时段 50 分钟：留 10 分钟记录和缓冲，比排满更可持续。</li>
        <li>一个时段只能被一个学生约走；被约后格子仍然显示，方便你知道几点有人来。</li>
        <li>已经有学生约了的时段不能关 —— 它得等这笔预约走完（完成 / 爽约 / 学生取消）。</li>
        <li>学生看到的是「P1、P2」这样的编号，不是你的名字；同一个编号永远对应同一位老师。</li>
      </ul>
    </div>

    <el-dialog v-model="customVisible" :title="editingId ? '修改时段' : '自定义一个时段'" width="420px">
      <el-form label-width="72px">
        <el-form-item label="日期">
          <el-date-picker
            v-model="customForm.date"
            type="date"
            value-format="YYYY-MM-DD"
            placeholder="选一天"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="开始">
          <el-select v-model="customForm.startTime" style="width: 100%">
            <el-option v-for="h in CUSTOM_HOURS" :key="h" :label="h" :value="h" />
          </el-select>
        </el-form-item>
        <el-form-item label="结束">
          <el-select v-model="customForm.endTime" style="width: 100%">
            <el-option
              v-for="h in CUSTOM_HOURS"
              :key="h"
              :label="h"
              :value="h"
              :disabled="h <= customForm.startTime"
            />
          </el-select>
        </el-form-item>
      </el-form>
      <p class="psch__dialog-tip">
        时长 20~120 分钟；周末单段不超过 60 分钟。同时段不能重叠。
      </p>
      <template #footer>
        <el-button @click="customVisible = false">取消</el-button>
        <el-button type="primary" @click="submitCustom">{{ editingId ? '保存修改' : '开放这个时段' }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.psch__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 18px;
  flex-wrap: wrap;
}

.psch__grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(150px, 1fr));
  gap: 12px;
  margin-bottom: 16px;
}

.psch__day {
  padding: 14px;
}

.psch__day-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  margin-bottom: 10px;
}

.psch__wd {
  font-size: 13.5px;
  font-weight: 600;
  color: var(--xy-text);
}

.psch__date {
  font-size: 12px;
  color: var(--xy-text-muted);
  font-variant-numeric: tabular-nums;
}

.psch__slots {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.psch__slot {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 8px 10px;
  border: 1px dashed var(--xy-border);
  border-radius: 8px;
  background: transparent;
  cursor: pointer;
  font-family: inherit;
  transition: all 0.16s ease;
}

.psch__slot:hover {
  border-color: var(--xy-primary-lighter);
  background: var(--xy-primary-bg);
}

.psch__slot--open {
  border-style: solid;
  border-color: var(--xy-primary-lighter);
  background: var(--xy-primary-bg);
}

/* 已被约走的格子：实心、不可点、把学生名字顶上去。
   这是老师这天唯一"真的有信息量"的格子，视觉上应该最重 */
.psch__slot--taken {
  border-style: solid;
  border-color: var(--xy-risk-crisis);
  background: var(--xy-risk-crisis-bg, #fdeaeb);
  cursor: not-allowed;
}

.psch__time {
  font-size: 12.5px;
  font-variant-numeric: tabular-nums;
  color: var(--xy-text);
}

.psch__tag {
  font-size: 11.5px;
  color: var(--xy-text-muted);
  max-width: 76px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.psch__slot--taken .psch__tag {
  color: var(--xy-risk-crisis);
  font-weight: 600;
}

/* 「改」角标：只挂在已有 slot 的格子上（开着的、被约的都能改）。
   放在绝对定位的右上角，不挤压时间与学生名字 —— 那两个才是老师扫一眼要读的 */
.psch__edit {
  position: absolute;
  top: 2px;
  right: 4px;
  padding: 0 3px;
  font-size: 10.5px;
  line-height: 1.4;
  color: var(--xy-text-muted);
  border-radius: 4px;
  cursor: pointer;
  opacity: 0;
  transition: opacity 0.15s ease;
}

.psch__slot:hover .psch__edit,
.psch__edit:focus-visible {
  opacity: 1;
}

.psch__edit:hover {
  color: var(--xy-primary);
  background: #fff;
}

.psch__hint {
  margin-top: 4px;
}

.psch__hint-title {
  margin: 0 0 8px;
  font-size: 13.5px;
  font-weight: 600;
  color: var(--xy-text);
}

.psch__hint-list {
  margin: 0;
  padding-left: 18px;
  font-size: 12.5px;
  line-height: 1.9;
  color: var(--xy-text-secondary);
}

.psch__dialog-tip {
  margin: 0;
  font-size: 12px;
  line-height: 1.7;
  color: var(--xy-text-muted);
}

/**
 * 手机端排班（断点与 stores/ui.js 的 MOBILE_BREAKPOINT 同值）。
 *
 * 这个页面是心理老师端在手机上最容易废掉的一页：一周七列在 390px 屏上
 * 每列只有 50px 左右，时间文字会被压成两行、格子点不开。
 *
 * 处理方式是把"周视图"降级成"日卡片纵向排列"：
 * grid 的 minmax(150px) 本来就会自动塌成单列，所以只需要调其余几处——
 *   - 每个时段从 34px 提到 44px：这是 iOS HIG 给出的最小触摸目标，
 *     34px 的格子在手机上点十次错三次。
 *   - "改"按钮在触屏上没有 hover，opacity:0 等于永远看不见，
 *     必须常显，并放大到能点中。
 *   - 顶部工具栏（自定义时段 / 上一周 / 下一周）在 390px 上会挤成两行，
 *     改成整行铺开、按钮等宽，拇指够得到。
 */
@media (max-width: 860px) {
  .psch__head {
    flex-direction: column;
    align-items: stretch;
    gap: 12px;
    margin-bottom: 14px;
  }

  /* 工具栏占满一行，三个按钮等分 —— 拇指够得到，也不会因为文字换行把按钮撑高 */
  .psch__head > .xy-flex {
    display: flex;
    gap: 8px;
  }

  .psch__head > .xy-flex :deep(.el-button) {
    flex: 1;
    margin-left: 0;
    min-width: 0;
    padding-inline: 8px;
  }

  .psch__day {
    padding: 12px;
  }

  .psch__slot {
    min-height: 44px;
    padding: 10px 12px;
    /* 常显"改"按钮后，右侧要给它留出位置，否则会压到"可约"标签上 */
    padding-right: 46px;
  }

  .psch__edit {
    opacity: 1;
    font-size: 12px;
    /* 触屏上手指比鼠标粗，8px 内边距才点得准 */
    padding: 6px 8px;
  }

  .psch__hint-list {
    padding-left: 16px;
    font-size: 12px;
  }
}

/**
 * 手机竖屏（< 640px）。
 *
 * `.psch__grid` 是 `repeat(auto-fit, minmax(150px, 1fr))`：在 375px 上会被算成两列，
 * 每个时段只剩 ~160px，「周五」+「11-14」+「14:00-14:50」+ 「可约」全挤在一起，
 * 时间会被折行成两行、格子的高度跟着抖。改成单列之后一天的时段竖着排，
 * 上下滚动比左右挤要好读得多 —— 老师找的是"下周三下午还有没有空"，不是看整周概览。
 */
@media (max-width: 640px) {
  .psch__grid {
    grid-template-columns: 1fr;
    gap: 10px;
  }

  .psch__day {
    padding: 12px 14px;
  }

  .psch__slot {
    /* 单列之后横向空间充足，按钮不用再挤在最右边 */
    padding-right: 52px;
  }
}
</style>