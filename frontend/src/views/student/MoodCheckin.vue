<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { deleteMood, getMoodOverview, getMoodWeek, submitMood } from '@/api/mood'
import BaseChart from '@/components/chart/BaseChart.vue'

/**
 * 日常打卡（任务8；优化里从"情绪打卡"改名）。
 *
 * ── 需求拆成四块 ──
 *   1. 打卡：五级情绪 + 关键词 + 一句话备注；一天一条，重复提交是"改"；
 *   2. 一周一循环：本周进度条，周一起算（课表与作业周期都按周一划分）；
 *   3. 周末自动出折线图：`/mood/week` 恒返回 7 天，没打的那天留空点；
 *   4. 情绪单可回看：左右箭头翻周，任意历史周都能打开、能打印导成 PDF。
 *
 * ── 一条必须写在页面上的话 ──
 * "打卡不参与任何预警判定"。这句话不是免责声明，是功能能用的前提：
 * 学生一旦怀疑"记低落会被辅导员找谈话"，就会开始记"安全答案"，
 * 曲线立刻变成一条平的假线 —— 那还不如不做这个功能。
 *
 * ── 为什么不做"连续打卡天数"的强提醒 ──
 * 断签焦虑本身就是新的压力源。这里的天数只是顺手显示，
 * 断一天不弹任何东西、也不变红。想记的时候来记就好。
 */

const loading = ref(true)
const saving = ref(false)
const overview = ref(null)

/** 折线要展示的那一周（null = 本周） */
const weekDate = ref('')
const week = ref(null)
const weekLoading = ref(false)

/** 表单：默认带上今天的记录（可能已经有） */
const form = reactive({
  moodLevel: null,
  tags: [],
  note: '',
  date: '',
})

/** 关键词候选。选中的会拼成逗号串提交，也可以自己输入 */
const TAG_OPTIONS = ['学业', '考试', '人际', '家庭', '睡眠', '身体', '感情', '社团', '科研', '就业']

const todayStr = () => {
  const d = new Date()
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`
}

const labels = computed(() => overview.value?.levelLabels || [
  '状态良好', '情绪平稳', '情绪烦躁', '情绪低落', '情绪严重不适',
])
const colors = computed(() => overview.value?.levelColors || [
  '#67c23a', '#a0cfff', '#e6a23c', '#8b9bd1', '#f56c6c',
])

/** 今天已经打过了吗 */
const checkedToday = computed(() => Boolean(overview.value?.today))

/** 本周完成度（0~100） */
const weekPercent = computed(() => {
  const o = overview.value
  if (!o || !o.weekTarget) return 0
  return Math.round((o.weekDays / o.weekTarget) * 100)
})

async function loadOverview() {
  loading.value = true
  try {
    const data = await getMoodOverview()
    overview.value = data
    // 预填表单：今天打过就回填，方便直接改
    if (data.today) {
      form.moodLevel = data.today.moodLevel
      form.tags = data.today.tags ? data.today.tags.split(',') : []
      form.note = data.today.note || ''
      form.date = data.today.date
    } else {
      form.date = todayStr()
    }
  } catch {
    ElMessage.error('心情数据加载失败，可以下拉重试')
  } finally {
    loading.value = false
  }
}

async function loadWeek() {
  weekLoading.value = true
  try {
    week.value = await getMoodWeek(weekDate.value || undefined)
  } catch {
    week.value = null
  } finally {
    weekLoading.value = false
  }
}

onMounted(async () => {
  await loadOverview()
  await loadWeek()
})

/**
 * 折线图配置。
 *
 * 反着画 Y 轴：1（状态良好）在顶上、5（严重不适）在底下 ——
 * 这样"线往上走 = 状态变好"符合直觉。如果按常规让 1 在底部，
 * 一条往上爬的线会被读成"越来越糟"，每次看图都要在脑子里翻译一遍。
 */
const chartOption = computed(() => {
  const days = week.value?.days || []
  const dates = days.map((d) => d.date?.slice(5) || '')
  const series = days.map((d) => (d.moodLevel == null ? null : d.moodLevel))
  return {
    grid: { left: 40, right: 20, top: 24, bottom: 30 },
    tooltip: {
      trigger: 'axis',
      formatter: (params) => {
        const p = params[0]
        const day = days[p.dataIndex]
        if (!day || day.moodLevel == null) return `${p.name}<br/>这天没有记录`
        const tags = day.tags ? `<br/>${day.tags}` : ''
        const note = day.note ? `<br/><i>${day.note}</i>` : ''
        return `${p.name}（周${'一二三四五六日'[day.dayOfWeek - 1]}）<br/>`
          + `<b>${day.label}</b>${tags}${note}`
      },
    },
    xAxis: {
      type: 'category',
      data: dates,
      boundaryGap: false,
      axisLabel: { fontSize: 11 },
    },
    yAxis: {
      type: 'value',
      inverse: true,
      min: 0.5,
      max: 5.5,
      interval: 1,
      axisLabel: { formatter: (v) => labels.value[v - 1] || '' },
      splitLine: { lineStyle: { type: 'dashed' } },
    },
    series: [
      {
        type: 'line',
        data: series,
        connectNulls: false,
        smooth: 0.3,
        symbolSize: 9,
        lineStyle: { width: 2.5, color: '#2e8b7a' },
        itemStyle: {
          color: (p) => colors.value[(days[p.dataIndex]?.moodLevel || 1) - 1],
        },
        areaStyle: { opacity: 0.12, color: '#2e8b7a' },
        markLine: {
          silent: true,
          symbol: 'none',
          lineStyle: { type: 'dotted', color: '#dcdfe6' },
          data: [
            { yAxis: 1.5, label: { formatter: '← 好', position: 'insideStartTop', fontSize: 10 } },
            { yAxis: 4.5, label: { formatter: '← 需要照顾', position: 'insideStartTop', fontSize: 10 } },
          ],
        },
      },
    ],
  }
})

/** 折线图有没有值得画的东西：7 天里至少一天有记录 */
const hasWeekData = computed(() => (week.value?.days || []).some((d) => d.moodLevel != null))

/** 翻周：往前/往后移 7 天。不允许翻到未来 */
const canGoNext = computed(() => {
  if (!week.value?.to) return false
  return week.value.to < todayStr()
})

async function shiftWeek(delta) {
  if (!week.value) return
  const base = new Date(`${week.value.from}T00:00:00`)
  base.setDate(base.getDate() + delta * 7)
  const p = (n) => String(n).padStart(2, '0')
  weekDate.value = `${base.getFullYear()}-${p(base.getMonth() + 1)}-${p(base.getDate())}`
  if (delta > 0 && weekDate.value > todayStr()) {
    weekDate.value = ''
  }
  await loadWeek()
}

async function pickWeek() {
  if (!week.value) return
  const base = new Date(`${week.value.from}T00:00:00`)
  const p = (n) => String(n).padStart(2, '0')
  weekDate.value = `${base.getFullYear()}-${p(base.getMonth() + 1)}-${p(base.getDate())}`
  await loadWeek()
}

async function onPickDate(v) {
  weekDate.value = v
  await loadWeek()
}

async function submit() {
  if (!form.moodLevel) {
    ElMessage.warning('先选一个今天的情绪状态')
    return
  }
  saving.value = true
  try {
    const created = await submitMood({
      moodLevel: form.moodLevel,
      tags: form.tags.join(','),
      note: form.note.trim(),
      date: form.date || undefined,
    })
    ElMessage.success(created ? '记下了' : '已更新今天的记录')
    await Promise.all([loadOverview(), loadWeek()])
  } catch {
    /* 原因（日期越界 / 等级越界）由后端 message 给出 */
  } finally {
    saving.value = false
  }
}

async function removeToday() {
  const d = overview.value?.today?.date
  if (!d) return
  try {
    await ElMessageBox.confirm('删掉这一天的记录？删了就查不回来了。', '删除打卡', {
      confirmButtonText: '删除',
      cancelButtonText: '留着',
      type: 'warning',
    })
  } catch {
    return
  }
  await deleteMood(d)
  form.moodLevel = null
  form.tags = []
  form.note = ''
  ElMessage.success('已删除')
  await Promise.all([loadOverview(), loadWeek()])
}

/** 情绪单打印（浏览器"打印 → 另存为 PDF"） */
function printWeek() {
  window.print()
}

const WEEKDAY = ['一', '二', '三', '四', '五', '六', '日']
</script>

<template>
  <div class="xy-page mood">
    <div class="mood__head">
      <div>
        <h1 class="xy-page-title">日常打卡</h1>
        <p class="xy-page-desc">
          一天记一次，几十秒的事。记下来是为了自己看清起伏，不是为了让谁打分。
        </p>
      </div>
      <div v-if="overview" class="mood__stat">
        <div class="mood__stat-item">
          <b>{{ overview.streakDays }}</b>
          <span>连续</span>
        </div>
        <div class="mood__stat-item">
          <b>{{ overview.weekDays }}/{{ overview.weekTarget }}</b>
          <span>本周</span>
        </div>
        <div class="mood__stat-item">
          <b>{{ overview.weekAverage ?? '—' }}</b>
          <span>本周均值</span>
        </div>
      </div>
    </div>

    <div class="mood__grid">
      <!-- 左：打卡 -->
      <div class="mood__card xy-card">
        <div class="xy-card-title">
          {{ checkedToday ? '今天已经记过了' : '今天感觉怎么样' }}
        </div>

        <el-skeleton v-if="loading" :rows="4" animated />

        <template v-else>
          <div class="mood__levels">
            <button
              v-for="(label, i) in labels"
              :key="i"
              type="button"
              class="mood__level"
              :class="{ 'is-active': form.moodLevel === i + 1 }"
              :style="{ '--lv': colors[i] }"
              @click="form.moodLevel = i + 1"
            >
              <span class="mood__dot"></span>
              <span class="mood__level-text">{{ label }}</span>
            </button>
          </div>

          <div class="mood__field">
            <div class="mood__field-label">是什么影响了心情（可不选）</div>
            <el-select
              v-model="form.tags"
              multiple
              filterable
              allow-create
              default-first-option
              placeholder="选几个，或者自己输入"
              class="mood__tags"
            >
              <el-option v-for="t in TAG_OPTIONS" :key="t" :label="t" :value="t" />
            </el-select>
          </div>

          <div class="mood__field">
            <div class="mood__field-label">想说一句（可不写）</div>
            <el-input
              v-model="form.note"
              type="textarea"
              :rows="3"
              :maxlength="480"
              show-word-limit
              placeholder="比如：今天早八差点没起来，但下午把作业赶完了，还行。"
            />
          </div>

          <div class="mood__actions">
            <el-button type="primary" :loading="saving" @click="submit">
              {{ checkedToday ? '更新今天的记录' : '打卡' }}
            </el-button>
            <el-button v-if="checkedToday" plain @click="removeToday">删除</el-button>
          </div>

          <el-alert type="info" :closable="false" class="mood__note">
            <template #title>这些记录不会变成预警</template>
            打卡<b>不参与</b>任何风险判定，也不会自动推给辅导员 —— 只有你自己看得到。
            如果你希望有人陪你聊聊，可以在「心理测评」里做一次筛查，或者直接联系辅导员。
          </el-alert>
        </template>
      </div>

      <!-- 右：本周 -->
      <div class="mood__card xy-card">
        <div class="mood__week-head">
          <div class="xy-card-title" style="margin-bottom: 0">一周情绪曲线</div>
          <div class="mood__week-nav">
            <el-button size="small" text @click="shiftWeek(-1)">
              <el-icon><ArrowLeft /></el-icon>
            </el-button>
            <el-date-picker
              v-model="weekDate"
              type="week"
              value-format="YYYY-MM-DD"
              size="small"
              :clearable="false"
              format="YYYY 第 ww 周"
              class="mood__week-picker"
              @change="onPickDate"
            />
            <el-button size="small" text :disabled="!canGoNext" @click="shiftWeek(1)">
              <el-icon><ArrowRight /></el-icon>
            </el-button>
            <el-button size="small" text @click="pickWeek">本周</el-button>
            <el-button size="small" text :disabled="!hasWeekData" @click="printWeek">
              <el-icon><Printer /></el-icon> 打印
            </el-button>
          </div>
        </div>

        <p v-if="week" class="mood__week-label">
          {{ week.weekLabel }} · {{ week.from }} ~ {{ week.to }}
          <span v-if="week.average != null">· 平均 {{ week.average }}</span>
        </p>

        <div v-loading="weekLoading" class="mood__chart">
          <BaseChart
            v-if="hasWeekData"
            :option="chartOption"
            :height="260"
            :empty-text="''"
            :loading="weekLoading"
          />
          <div v-else class="mood__empty">
            <el-icon :size="26"><TrendCharts /></el-icon>
            <p>这一周还没有记录</p>
            <span>从这里记下第一个点，折线就会长出来。</span>
          </div>
        </div>

        <p v-if="week?.trendHint" class="mood__hint">{{ week.trendHint }}</p>

        <!-- 情绪单：7 天的明细，打印时只留这一块 -->
        <div v-if="week" class="mood__sheet">
          <div class="mood__sheet-title">本周情绪单</div>
          <div class="mood__sheet-row" v-for="d in week.days" :key="d.date">
            <span class="mood__sheet-date">
              {{ d.date?.slice(5) }} 周{{ WEEKDAY[d.dayOfWeek - 1] }}
            </span>
            <span
              class="mood__sheet-badge"
              :style="{ background: d.moodLevel ? d.color : 'transparent', color: d.moodLevel ? '#fff' : 'var(--xy-text-placeholder)' }"
            >
              {{ d.moodLevel ? d.label : '未记录' }}
            </span>
            <span class="mood__sheet-text">
              <template v-if="d.moodLevel">
                <b v-if="d.tags">{{ d.tags }}</b>
                <i v-if="d.note"> · {{ d.note }}</i>
              </template>
              <template v-else>—</template>
            </span>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.mood__head {
  display: flex;
  align-items: flex-start;
  gap: 24px;
  flex-wrap: wrap;
  margin-bottom: 16px;
}

.mood__stat {
  margin-left: auto;
  display: flex;
  gap: 8px;
}

.mood__stat-item {
  min-width: 76px;
  padding: 10px 14px;
  border-radius: var(--xy-radius-sm);
  background: var(--xy-surface-2);
  text-align: center;
}

.mood__stat-item b {
  display: block;
  font-size: 18px;
  color: var(--xy-text);
  font-variant-numeric: tabular-nums;
}

.mood__stat-item span {
  font-size: 11.5px;
  color: var(--xy-text-muted);
}

.mood__grid {
  display: grid;
  grid-template-columns: minmax(320px, 1fr) minmax(360px, 1.15fr);
  gap: 16px;
  align-items: start;
}

.mood__card {
  padding: 20px;
}

/* ── 五级情绪 ── */
.mood__levels {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-bottom: 18px;
}

.mood__level {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  padding: 11px 14px;
  border: 1px solid var(--xy-border);
  border-radius: var(--xy-radius-sm);
  background: var(--xy-surface);
  cursor: pointer;
  font-size: 13.5px;
  color: var(--xy-text-regular);
  text-align: left;
  transition: all 0.15s ease;
}

.mood__level:hover {
  border-color: var(--lv);
  background: var(--xy-surface-2);
}

.mood__level.is-active {
  border-color: var(--lv);
  /* 用一级色的极淡底做"选中"，不整块刷成彩色：
     整块彩色会让五个选项看起来像五种警报级别，而不是五种状态 */
  background: color-mix(in srgb, var(--lv) 12%, transparent);
  font-weight: 600;
  color: var(--xy-text);
}

.mood__dot {
  width: 10px;
  height: 10px;
  border-radius: 50%;
  background: var(--lv);
  flex: none;
}

.mood__field {
  margin-bottom: 16px;
}

.mood__field-label {
  font-size: 12.5px;
  color: var(--xy-text-muted);
  margin-bottom: 8px;
}

.mood__tags {
  width: 100%;
}

.mood__actions {
  display: flex;
  gap: 10px;
  margin-top: 4px;
}

.mood__note {
  margin-top: 16px;
  border-radius: var(--xy-radius-sm);
}

/* ── 周视图 ── */
.mood__week-head {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

.mood__week-nav {
  margin-left: auto;
  display: flex;
  align-items: center;
  gap: 2px;
}

.mood__week-picker {
  width: 130px !important;
}

.mood__week-label {
  font-size: 12px;
  color: var(--xy-text-muted);
  margin: 8px 0 4px;
  font-variant-numeric: tabular-nums;
}

.mood__chart {
  min-height: 260px;
}

.mood__empty {
  height: 260px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 6px;
  color: var(--xy-text-placeholder);
}

.mood__empty p {
  font-size: 13.5px;
  color: var(--xy-text-muted);
}

.mood__empty span {
  font-size: 12px;
}

.mood__hint {
  font-size: 12.5px;
  line-height: 1.75;
  color: var(--xy-text-muted);
  padding: 10px 12px;
  border-radius: var(--xy-radius-sm);
  background: var(--xy-surface-2);
}

.mood__sheet {
  margin-top: 16px;
  border-top: 1px solid var(--xy-border);
  padding-top: 12px;
}

.mood__sheet-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--xy-text);
  margin-bottom: 8px;
}

.mood__sheet-row {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 7px 0;
  font-size: 12.5px;
  border-bottom: 1px dashed var(--xy-border);
}

.mood__sheet-row:last-child {
  border-bottom: none;
}

.mood__sheet-date {
  width: 92px;
  flex: none;
  color: var(--xy-text-muted);
  font-variant-numeric: tabular-nums;
}

.mood__sheet-badge {
  flex: none;
  min-width: 82px;
  padding: 2px 8px;
  border-radius: 20px;
  font-size: 11.5px;
  text-align: center;
}

.mood__sheet-text {
  color: var(--xy-text-regular);
  line-height: 1.6;
}

.mood__sheet-text b {
  font-weight: 600;
}

.mood__sheet-text i {
  font-style: normal;
  color: var(--xy-text-muted);
}

/**
 * 打印：只留情绪单。
 *
 * 打印是整个窗口的事，所以要用 :global 把布局里的其它东西藏掉
 * （侧边栏、顶栏、氛围背景）。这里的选择器都是"页面自己的祖先"，
 * 用 :global 是因为它们不在本组件的 scoped 范围内。
 */
@media print {
  :global(.sidebar),
  :global(.app-header),
  :global(.layout__scene),
  :global(.el-message),
  .mood__head .xy-page-desc,
  .mood__stat,
  .mood__week-nav,
  .mood__hint {
    display: none !important;
  }

  .mood__grid {
    display: block;
  }

  .mood__card {
    border: none;
    box-shadow: none;
    background: #fff;
    break-inside: avoid;
  }

  .mood__sheet {
    break-inside: avoid;
  }
}

@media (max-width: 960px) {
  .mood__grid {
    grid-template-columns: 1fr;
  }

  .mood__stat {
    margin-left: 0;
  }
}
</style>