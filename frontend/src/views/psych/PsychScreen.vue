<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import {
  getCollegeDistribution,
  getGradeTrend,
  getOverview,
  getRiskPie,
  getDimensionRanking,
} from '@/api/stats'
import { getReferralOverview } from '@/api/referral'
import BaseChart from '@/components/chart/BaseChart.vue'
import { CHART_PALETTE, RISK_COLORS } from '@/utils/echarts'
import { RISK, RISK_TEXT, gradeLabel } from '@/utils/constants'
import { usePinchZoom } from '@/composables/usePinchZoom'

/**
 * 全校心理检测数字大屏（任务10）。
 *
 * ── 和辅导员大屏（counselor/DataScreen.vue）的关系 ──
 * 同一个数据中心、同一套深色图表主题，但**版面重心不同**：
 *   - 辅导员大屏：学院 → 年级，全部围绕"我管的这片怎么样"，可下钻。
 *   - 心理老师大屏：全校关掉下钻，多一块"推送处理情况"
 *     —— 老师关心的是"全校哪些问题多、有多少人正在我这儿、结了多少"。
 *
 * 为什么关掉下钻：心理老师本来就是全校视角，下钻到单个学院之后
 * 另一块（推送处理）不会跟着收窄，屏幕上就会出现
 * "总量是某学院、推送是全校"的自相矛盾数字 —— 这是辅导员大屏
 * 踩过的坑（见它源码里的注释），这里直接不做这个功能。
 *
 * 为什么要显示"推送处理情况"：这是任务书里"学生测评 → 辅导员推 →
 * 心理老师疏导"这条工作流的唯一可视化。没有它，大屏只能说明
 * "学校整体怎么样"，说明不了"这条链路通不通"。
 */

const loading = ref(true)
const lastUpdate = ref(null)

const overview = ref(null)
const collegeDist = ref([])
const riskDist = ref([])
const dimensionRanking = ref([])

/** 大屏 13 维度取前 5（后端给全 13 个，大屏只放得下 5 根柱子） */
const topDimensions = computed(() => {
  const list = dimensionRanking.value ?? []
  const filled = list.filter((d) => Number(d.value) > 0)
  const rest = list.filter((d) => !(Number(d.value) > 0))
  return [...filled, ...rest].slice(0, 5)
})
const gradeTrend = ref(null)
const referral = ref({ pending: 0, following: 0, resolvedThisWeek: 0 })

// ─────────────────────────── 深色图表主题 ───────────────────────────
// 与辅导员大屏保持一致：深底上坐标轴文字必须显式给色，
// 浅色图表组件（PieChart / BarChart）在深底上是一片灰，不能用。

const AXIS_LABEL = { color: 'rgba(178,208,214,0.72)', fontSize: 11 }
const AXIS_LINE = { lineStyle: { color: 'rgba(124,192,178,0.22)' } }
const SPLIT_LINE = { lineStyle: { color: 'rgba(124,192,178,0.1)' } }
const DARK_TOOLTIP = {
  backgroundColor: 'rgba(8,26,34,0.94)',
  borderColor: 'rgba(124,192,178,0.32)',
  textStyle: { color: '#dbe9ec', fontSize: 12 },
}

function pieOption(data, { colors, centerLabel = '' } = {}) {
  const total = data.reduce((sum, d) => sum + (d.value || 0), 0)
  return {
    color: colors,
    tooltip: {
      trigger: 'item',
      ...DARK_TOOLTIP,
      formatter: (p) => `${p.name}<br/><b>${p.value}</b> 例（${p.percent}%）`,
    },
    legend: {
      bottom: 0,
      icon: 'circle',
      itemWidth: 8,
      itemHeight: 8,
      textStyle: { color: 'rgba(178,208,214,0.78)', fontSize: 11 },
    },
    series: [
      {
        type: 'pie',
        radius: ['46%', '68%'],
        center: ['50%', '43%'],
        avoidLabelOverlap: true,
        label: {
          show: true,
          formatter: '{b}\n{d}%',
          color: 'rgba(200,226,231,0.82)',
          fontSize: 11,
          lineHeight: 14,
        },
        labelLine: { length: 6, length2: 6, lineStyle: { color: 'rgba(124,192,178,0.3)' } },
        itemStyle: { borderColor: '#0a1a22', borderWidth: 2 },
        data,
      },
    ],
    graphic: centerLabel
      ? [
          {
            type: 'text',
            left: 'center',
            top: '37%',
            style: {
              text: centerLabel,
              fill: 'rgba(178,208,214,0.7)',
              fontSize: 12,
              textAlign: 'center',
            },
          },
          {
            type: 'text',
            left: 'center',
            top: '43%',
            style: {
              text: String(total),
              fill: '#e8f4f2',
              fontSize: 24,
              fontWeight: 600,
              textAlign: 'center',
            },
          },
        ]
      : undefined,
  }
}

const collegeOption = computed(() =>
  pieOption(
    collegeDist.value.map((d, i) => ({
      ...d,
      itemStyle: { color: CHART_PALETTE[i % CHART_PALETTE.length] },
    })),
    { colors: CHART_PALETTE, centerLabel: '学院数' },
  ),
)

const riskOption = computed(() =>
  pieOption(riskDist.value, {
    colors: riskDist.value.map((d) => RISK_COLORS[d.name] || '#c7d2d0'),
    centerLabel: '工单总数',
  }),
)

const tagOption = computed(() => {
  const cats = topDimensions.value.map((d) => d.name).reverse()
  const vals = topDimensions.value.map((d) => d.value).reverse()
  return {
    grid: { left: 8, right: 46, top: 10, bottom: 6, containLabel: true },
    tooltip: {
      trigger: 'axis',
      axisPointer: { type: 'shadow' },
      ...DARK_TOOLTIP,
      formatter: (params) => `${params[0].name}<br/><b>${params[0].value}</b> 人`,
    },
    xAxis: { type: 'value', axisLabel: AXIS_LABEL, splitLine: SPLIT_LINE },
    yAxis: {
      type: 'category',
      data: cats,
      axisLine: AXIS_LINE,
      axisTick: { show: false },
      axisLabel: { color: 'rgba(200,226,231,0.85)', fontSize: 12 },
    },
    series: [
      {
        type: 'bar',
        barWidth: 13,
        data: vals,
        itemStyle: { borderRadius: [0, 6, 6, 0], color: '#2e8b7a' },
        label: { show: true, position: 'right', color: 'rgba(178,208,214,0.7)', fontSize: 11 },
      },
    ],
  }
})

const trendOption = computed(() => {
  const months = gradeTrend.value?.months || []
  const series = gradeTrend.value?.series || []
  return {
    color: CHART_PALETTE,
    grid: { left: 40, right: 20, top: 36, bottom: 22 },
    tooltip: { trigger: 'axis', ...DARK_TOOLTIP },
    legend: {
      top: 0,
      icon: 'roundRect',
      itemWidth: 10,
      itemHeight: 10,
      textStyle: { color: 'rgba(178,208,214,0.8)', fontSize: 11 },
    },
    xAxis: {
      type: 'category',
      boundaryGap: false,
      data: months,
      axisLine: AXIS_LINE,
      axisLabel: AXIS_LABEL,
    },
    yAxis: { type: 'value', axisLabel: AXIS_LABEL, splitLine: SPLIT_LINE },
    series: series.map((s) => ({
      name: `${s.grade} 级（${gradeLabel(s.grade)}）`,
      type: 'line',
      smooth: true,
      symbolSize: 6,
      data: s.data,
      lineStyle: { width: 2 },
      areaStyle: { opacity: 0.07 },
    })),
  }
})

// ─────────────────────────── 数据 ───────────────────────────

const collegeChartRef = ref(null)
const riskChartRef = ref(null)
const tagChartRef = ref(null)
const trendChartRef = ref(null)

function resizeAllCharts() {
  ;[collegeChartRef, riskChartRef, tagChartRef, trendChartRef].forEach((r) => {
    const comp = r.value
    if (comp && typeof comp.resize === 'function') comp.resize()
  })
}

async function load() {
  loading.value = true
  try {
    const [ov, colleges, risk, tags, trend, refs] = await Promise.allSettled([
      getOverview(),
      getCollegeDistribution(),
      getRiskPie(),
      getDimensionRanking(),
      getGradeTrend(),
      getReferralOverview(),
    ])
    overview.value = ov.value ?? null
    collegeDist.value = colleges.value ?? []
    riskDist.value = risk.value ?? []
    dimensionRanking.value = tags.value ?? []
    gradeTrend.value = trend.value ?? null
    referral.value = refs.value ?? referral.value
    lastUpdate.value = new Date()
  } finally {
    loading.value = false
    await nextTick()
  }
}

// ─────────────────────────── 顶栏时钟与全屏 ───────────────────────────

const now = ref(new Date())
const isFullscreen = ref(false)
let clockTimer = null

const WEEKDAYS = ['星期日', '星期一', '星期二', '星期三', '星期四', '星期五', '星期六']
const pad = (n) => String(n).padStart(2, '0')

const clockText = computed(() => {
  const d = now.value
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(
    d.getMinutes(),
  )}:${pad(d.getSeconds())}`
})

const weekdayText = computed(() => WEEKDAYS[now.value.getDay()])

function onFullscreenChange() {
  isFullscreen.value = Boolean(document.fullscreenElement)
}

async function toggleFullscreen() {
  try {
    if (document.fullscreenElement) await document.exitFullscreen()
    else await document.documentElement.requestFullscreen()
  } catch {
    // 浏览器策略或 iframe 限制下会失败，静默即可——大屏本身仍然可用
  }
}

onMounted(() => {
  clockTimer = setInterval(() => {
    now.value = new Date()
  }, 1000)
  document.addEventListener('fullscreenchange', onFullscreenChange)
  load()
})

onBeforeUnmount(() => {
  clearInterval(clockTimer)
  document.removeEventListener('fullscreenchange', onFullscreenChange)
  if (document.fullscreenElement) document.exitFullscreen().catch(() => {})
})

const screenRef = ref(null)
const screenInnerRef = ref(null)

/* ─────────────────────── 手机端双指缩放 ───────────────────────
   与辅导员大屏（counselor/DataScreen.vue）完全一致的行为：
   手机上保持多列版面、横向滑动查看，并支持双指放大 / 一键适配整屏。
   这里只缩放**内容区**（.screen__inner），用系统手势缩放会把侧边栏一起放大。 */
const {
  scale: zoomScale,
  isFit: zoomIsFit,
  reset: resetZoom,
  zoomIn,
  zoomOut,
  handlers: zoomHandlers,
} = usePinchZoom({
  containerRef: screenRef,
  contentRef: screenInnerRef,
  max: 3,
  // 手机上进来先缩到"整屏刚好铺满"，一屏看完；桌面端容器够宽，fit 结果就是 1
  fitOnMount: true,
  onScaleEnd: () => nextTick(resizeAllCharts),
})

/** 倍率文字：小于 1 显示百分比（"36%"），大于等于 1 显示倍数（"1×"） */
const zoomText = computed(() => {
  const s = zoomScale.value
  if (s < 0.995) return `${Math.round(s * 100)}%`
  return `${Number(s.toFixed(2))}×`
})

const STAT_CARDS = computed(() => [
  { key: 'studentTotal', label: '全校学生', value: overview.value?.studentTotal, cls: '' },
  { key: 'warningTotal', label: '累计预警', value: overview.value?.warningTotal, cls: '' },
  { key: 'crisisTotal', label: '危机工单', value: overview.value?.crisisTotal, cls: 'is-crisis' },
  { key: 'highTotal', label: '高风险', value: overview.value?.highTotal, cls: 'is-high' },
  { key: 'closedTotal', label: '已结案', value: overview.value?.closedTotal, cls: 'is-closed' },
])

const RISK_LEGEND = [RISK.CRISIS, RISK.HIGH, RISK.MEDIUM, RISK.LOW]
const riskLegend = computed(() =>
  RISK_LEGEND.map((level) => ({
    level,
    text: RISK_TEXT[level],
    value: riskDist.value.find((d) => d.name === level)?.value || 0,
  })),
)
</script>

<template>
  <div ref="screenRef" class="screen" v-on="zoomHandlers">
    <!-- 内容层：双指缩放/平移作用在这一层。transform 由 usePinchZoom 直接写 style，
         所以这里不绑样式，只挂 ref。
         ⚠️ 手势挂在**外层 .screen** 上而不是这里（与辅导员大屏一致）：
             .screen 才是 containerRef（滚动容器），
             内层在双指缩放期间会随 transform 移动，
             把 touch 事件挂上去会让"容器宽 / 内容宽"的测量基准跟着漂。 -->
    <div ref="screenInnerRef" class="screen__inner">
      <header class="screen__head">
        <div class="screen__title">
          <span class="screen__title-mark" />
          <div>
            <h1>全校心理健康检测数字大屏</h1>
            <p>数据范围：全校学生 · 由心理中心统一查看</p>
          </div>
        </div>

        <div class="screen__head-right">
          <div class="screen__clock">
            <span class="screen__clock-time">{{ clockText }}</span>
            <span class="screen__clock-day">{{ weekdayText }}</span>
          </div>

          <button type="button" class="screen__fs" @click="toggleFullscreen">
            {{ isFullscreen ? '退出全屏' : '整屏显示' }}
          </button>

          <!-- 缩放条：只在窄屏出现（基础样式 display:none），与辅导员大屏一致 -->
          <div class="screen__zoombar">
            <button type="button" class="screen__zoombtn" title="缩小" @click="zoomOut">−</button>
            <button
              type="button"
              class="screen__zoomval"
              :class="{ 'screen__zoomval--fit': zoomIsFit() }"
              :title="zoomIsFit() ? '当前已适配整屏' : '点击适配整屏'"
              @click="resetZoom"
            >
              {{ zoomText }}
            </button>
            <button type="button" class="screen__zoombtn" title="放大" @click="zoomIn">+</button>
          </div>
        </div>
      </header>

      <!-- 手机端手势提示。桌面端 display:none（见样式里的媒体查询）。
           大屏在手机上是"保持多列版面 + 横向滑动"，而触屏没有滚动条，
           不提示的话用户看到的是"右边被切掉"，会以为图本来就画坏了。
           ⚠️ 缩放提示必须写上：否则用户不知道该功能存在，
              只会去用系统手势，结果是整页（含侧边栏）一起放大。 -->
      <p class="screen__pan-hint">
        <el-icon :size="13"><ArrowRight /></el-icon>
        双指捏合可缩放（缩小到整屏可见）· 单指横滑查看全部图表
      </p>

      <!-- 指标 -->
      <div class="screen__stats">
        <div
          v-for="(card, ci) in STAT_CARDS"
          :key="card.key"
          class="screen__stat"
          :class="card.cls"
          :style="{ '--i': ci }"
        >
          <span class="screen__stat-value">{{ card.value ?? '—' }}</span>
          <span class="screen__stat-label">{{ card.label }}</span>
        </div>
      </div>

      <!-- 推送处理情况：这条工作流唯一可见的地方 -->
      <section class="screen__flow">
        <div class="screen__flow-head">
          <span class="screen__flow-title">高危推送处理</span>
          <span class="screen__hint">
            辅导员推送 → 心理老师接单 → 跟进 → 结案
          </span>
        </div>
        <div class="screen__flow-body">
          <div class="screen__flow-step">
            <span class="screen__flow-num">{{ referral.pending ?? 0 }}</span>
            <span class="screen__flow-label">待接单</span>
          </div>
          <span class="screen__flow-arrow">→</span>
          <div class="screen__flow-step">
            <span class="screen__flow-num">{{ referral.following ?? 0 }}</span>
            <span class="screen__flow-label">跟进中</span>
          </div>
          <span class="screen__flow-arrow">→</span>
          <div class="screen__flow-step">
            <span class="screen__flow-num">{{ referral.resolvedThisWeek ?? 0 }}</span>
            <span class="screen__flow-label">本周结案</span>
          </div>
        </div>
      </section>

      <!-- 图表区 -->
      <div class="screen__grid">
        <section class="screen__card" :style="{ '--i': 5 }">
          <div class="screen__card-title">
            学院预警分布
            <span class="screen__hint">全校</span>
          </div>
          <BaseChart
            ref="collegeChartRef"
            :option="collegeOption"
            :loading="loading"
            :height="252"
            empty-text="暂无预警数据"
          />
        </section>

        <section class="screen__card" :style="{ '--i': 6 }">
          <div class="screen__card-title">
            风险等级分布
            <span class="screen__hint">按工单数</span>
          </div>
          <BaseChart
            ref="riskChartRef"
            :option="riskOption"
            :loading="loading"
            :height="252"
            empty-text="暂无预警数据"
          />
          <div class="screen__risk-legend">
            <span v-for="item in riskLegend" :key="item.level" class="screen__risk-item">
              <i :style="{ background: RISK_COLORS[item.level] }" />
              {{ item.text }} {{ item.value }}
            </span>
          </div>
        </section>

        <section class="screen__card" :style="{ '--i': 7 }">
          <div class="screen__card-title">
            13 维度排行
            <span class="screen__hint">每维偏高人数 · 取每人最近一次测评</span>
          </div>
          <BaseChart
            ref="tagChartRef"
            :option="tagOption"
            :loading="loading"
            :height="252"
            empty-text="暂无维度数据"
          />
        </section>

        <section class="screen__card screen__card--wide" :style="{ '--i': 8 }">
          <div class="screen__card-title">
            近 12 个月预警趋势
            <span class="screen__hint">
              按年级分组{{ lastUpdate ? ` · 更新于 ${pad(lastUpdate.getHours())}:${pad(lastUpdate.getMinutes())}:${pad(lastUpdate.getSeconds())}` : '' }}
            </span>
          </div>
          <BaseChart
            ref="trendChartRef"
            :option="trendOption"
            :loading="loading"
            :height="248"
            empty-text="暂无趋势数据"
          />
        </section>
      </div>
    </div>
  </div>
</template>

<style scoped>
/* 深色大屏：这个页面刻意脱离浅色卡片体系。
   老师投屏演示时需要一个显眼、对比度高、远看能读的界面，
   浅色卡片在投影仪上会糊成一片白。 */
.screen {
  margin: -20px;
  padding: 20px;
  min-height: calc(100vh - 64px);
  background:
    radial-gradient(circle at 18% 0%, rgba(46, 139, 122, 0.22), transparent 46%),
    radial-gradient(circle at 84% 12%, rgba(60, 126, 168, 0.18), transparent 42%),
    #08161d;
  color: #dbe9ec;
  overflow-x: auto;
}

.screen__inner {
  min-width: 900px;
}

.screen__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 20px;
  margin-bottom: 18px;
  flex-wrap: wrap;
}

.screen__title {
  display: flex;
  align-items: center;
  gap: 12px;
}

.screen__title-mark {
  width: 4px;
  height: 34px;
  border-radius: 2px;
  background: linear-gradient(180deg, #4fd1b5, #2e8b7a);
}

.screen__title h1 {
  margin: 0;
  font-size: 20px;
  font-weight: 600;
  letter-spacing: 0.5px;
  color: #e8f4f2;
}

.screen__title p {
  margin: 4px 0 0;
  font-size: 12px;
  color: rgba(178, 208, 214, 0.66);
}

.screen__head-right {
  display: flex;
  align-items: center;
  gap: 16px;
}

.screen__clock {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  font-variant-numeric: tabular-nums;
}

.screen__clock-time {
  font-size: 14px;
  color: #cbe6e0;
}

.screen__clock-day {
  font-size: 11.5px;
  color: rgba(178, 208, 214, 0.6);
}

.screen__fs {
  padding: 7px 14px;
  border: 1px solid rgba(124, 192, 178, 0.4);
  border-radius: 8px;
  background: rgba(124, 192, 178, 0.1);
  color: #bfe0d8;
  font-size: 12.5px;
  font-family: inherit;
  cursor: pointer;
  transition: all 0.16s ease;
}

.screen__fs:hover {
  background: rgba(124, 192, 178, 0.2);
  border-color: rgba(124, 192, 178, 0.7);
}

/* ── 指标 ── */
.screen__stats {
  display: grid;
  grid-template-columns: repeat(5, 1fr);
  gap: 12px;
  margin-bottom: 14px;
}

/*
 * 大屏进场：统计卡与图表卡逐个淡入上浮。
 *
 * 大屏是"挂在墙上一直亮着"的东西，正常情况下用户很少盯着它刷新，
 * 所以进场动画的意义不是好看，而是**让刚进页面的人知道数据在哪几块**——
 * 一次浮现把视线引过去，比静态的六块深色面板好认得多。
 *
 * 用 animation + --i 计算延迟，而不是给每个元素手写 nth-child：
 * 卡片数量会随权限（辅导员看本院 / 老师看全校）变化，写死序号会错位。
 * 延迟封顶 6 档（0.06s × 6 ≈ 0.36s 起播），再往后加会让人等。
 */
.screen__stat,
.screen__card {
  animation: screen-rise 0.5s cubic-bezier(0.22, 0.61, 0.36, 1) both;
  animation-delay: calc(var(--i, 0) * 0.06s);
}

@keyframes screen-rise {
  from {
    opacity: 0;
    transform: translateY(14px);
  }
  to {
    opacity: 1;
    transform: translateY(0);
  }
}

/* 关掉系统动效偏好时直接给终态，不要"淡入一半" */
@media (prefers-reduced-motion: reduce) {
  .screen__stat,
  .screen__card {
    animation: none;
  }
}

.screen__stat {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 14px 18px;
  border-radius: 10px;
  border: 1px solid rgba(124, 192, 178, 0.16);
  background: linear-gradient(160deg, rgba(20, 46, 56, 0.86), rgba(12, 30, 38, 0.7));
}

.screen__stat-value {
  font-size: 26px;
  font-weight: 700;
  line-height: 1.1;
  color: #e8f4f2;
  font-variant-numeric: tabular-nums;
}

.screen__stat.is-crisis .screen__stat-value {
  color: #ff6b6b;
}

.screen__stat.is-high .screen__stat-value {
  color: #ffa94d;
}

.screen__stat.is-closed .screen__stat-value {
  color: #69db7c;
}

.screen__stat-label {
  font-size: 12px;
  color: rgba(178, 208, 214, 0.68);
}

/* ── 推送处理 ── */
.screen__flow {
  margin-bottom: 14px;
  padding: 16px 20px;
  border-radius: 10px;
  border: 1px solid rgba(124, 192, 178, 0.2);
  background: linear-gradient(120deg, rgba(24, 54, 62, 0.9), rgba(14, 34, 44, 0.72));
}

.screen__flow-head {
  display: flex;
  align-items: baseline;
  gap: 12px;
  margin-bottom: 12px;
}

.screen__flow-title {
  font-size: 14px;
  font-weight: 600;
  color: #e8f4f2;
}

.screen__hint {
  font-size: 11.5px;
  font-weight: 400;
  color: rgba(178, 208, 214, 0.55);
}

.screen__flow-body {
  display: flex;
  align-items: center;
  gap: 22px;
}

.screen__flow-step {
  display: flex;
  align-items: baseline;
  gap: 8px;
}

.screen__flow-num {
  font-size: 24px;
  font-weight: 700;
  color: #4fd1b5;
  font-variant-numeric: tabular-nums;
}

.screen__flow-label {
  font-size: 12.5px;
  color: rgba(178, 208, 214, 0.7);
}

.screen__flow-arrow {
  font-size: 16px;
  color: rgba(124, 192, 178, 0.45);
}

/* ── 图表网格 ── */
.screen__grid {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 14px;
}

.screen__card {
  padding: 14px 16px 10px;
  border-radius: 10px;
  border: 1px solid rgba(124, 192, 178, 0.14);
  background: rgba(13, 32, 41, 0.72);
}

.screen__card--wide {
  grid-column: 1 / -1;
}

.screen__card-title {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 10px;
  margin-bottom: 6px;
  font-size: 13.5px;
  font-weight: 600;
  color: #dbe9ec;
}

.screen__risk-legend {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 14px;
  padding: 6px 0 4px;
  font-size: 11.5px;
  color: rgba(178, 208, 214, 0.7);
}

.screen__risk-item {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}

.screen__risk-item i {
  width: 8px;
  height: 8px;
  border-radius: 50%;
}

/**
 * 横向平移提示。
 * 桌面端不显示 —— 那里一块屏放得下全部图表，提示只会变成噪声。
 */
.screen__pan-hint {
  display: none;
  align-items: center;
  gap: 6px;
  margin: 0 0 14px;
  padding: 8px 12px;
  border-radius: var(--xy-radius-sm);
  border: 1px dashed rgba(122, 214, 194, 0.4);
  color: #7ad6c2;
  font-size: 12px;
}

.screen__pan-arrow {
  font-size: 14px;
  line-height: 1;
}

/* ── 缩放控制组 ──
   触屏用双指捏合，这里给不能捏合的场合（鼠标操作、投屏演示）留按钮。
   同时它让"当前缩放状态"可见 —— 缩小到适配时用户最容易以为
   "字怎么变小了"，有倍率显示就不会误解。 */
.screen__zoombar {
  /* ⚠️ 桌面端**不显示**：缩放（usePinchZoom）只在窄屏启用，
     桌面端留着它只会多一个点了没反应的控件。
     真正的显示规则在下面的 `@media (max-width: 780px)` 里打开。
     两处必须同步 —— 若这里改成 inline-flex 却忘了 JS 的 onlyBelow 门槛，
     就会出现"按钮能点但页面不变"的死控件。 */
  display: none;
  align-items: center;
  gap: 2px;
  padding: 2px;
  border-radius: 8px;
  border: 1px solid var(--xy-border, rgba(124, 192, 178, 0.18));
  background: rgba(124, 192, 178, 0.08);
}

.screen__zoombtn {
  width: 26px;
  height: 24px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border: 0;
  border-radius: 5px;
  background: transparent;
  color: inherit;
  font-size: 15px;
  line-height: 1;
  cursor: pointer;
  transition: background 0.15s;
}

.screen__zoombtn:hover {
  background: rgba(124, 192, 178, 0.22);
}

.screen__zoomval {
  min-width: 46px;
  height: 24px;
  padding: 0 6px;
  border: 0;
  border-radius: 5px;
  background: transparent;
  color: rgba(178, 208, 214, 0.72);
  font-size: 12px;
  font-variant-numeric: tabular-nums;
  cursor: pointer;
  transition: background 0.15s, color 0.15s;
}

.screen__zoomval:hover {
  background: rgba(124, 192, 178, 0.16);
  color: inherit;
}

/* 已适配整屏：用强调色标一下，这是"当前状态"而不是一个可点的动作 */
.screen__zoomval--fit {
  color: #7ad6c2;
}

@media (max-width: 1100px) {
  .screen__stats {
    grid-template-columns: repeat(3, 1fr);
  }

  .screen__grid {
    grid-template-columns: repeat(2, 1fr);
  }
}

/**
 * ── 手机端：不压扁，改成横向平移（与辅导员大屏同一套策略）──
 *
 * 大屏是一块**固定信息密度的看板**：4 个图表各自有坐标轴、图例与数据标签，
 * 最小可读宽度约 300px。在 390px 屏上把它们塞进单列，结果不是"适配了"，
 * 而是每个图被压到读不出来。所以保持版面、允许横向平移，并给一个提示。
 *
 * 900px 是 3 列布局的最小可用宽度：3 × 300 + 间距。
 * 这里图区是 3 列（辅导员大屏也是 3 列），所以同一组数值直接沿用，
 * 两块大屏在手机上滑动手感一致。
 */
@media (max-width: 780px) {
  .screen__grid {
    /* 不再塌成单列：给一个最小宽度，让多列结构保留、由外层横向滚动 */
    grid-template-columns: repeat(3, minmax(280px, 1fr));
    min-width: 900px;
  }

  .screen__stats {
    grid-template-columns: repeat(auto-fit, minmax(120px, 1fr));
  }

  .screen {
    padding: 16px 14px 22px;
    /* 横向滚动交给 .screen__inner：它是 max-width 容器，宽度由内容决定 */
    overflow-x: auto;
    -webkit-overflow-scrolling: touch;
    /* ⚠️ 显式允许浏览器处理单指平移手势。
       不写（默认 auto）时，浏览器会在检测到手势后**延迟约 300ms** 才决定
       是否滚动，表现为"手指划过之后内容才跟上"，横向滑动发涩。
       写 pan-x pan-y 后单指滚动立即响应，而双指缩放仍由 usePinchZoom
       通过 preventDefault 接管 —— 两者不冲突：
         · 单指 → 浏览器原生滚动（我们完全不拦）
         · 双指 → 我们 preventDefault，浏览器不做页面级缩放 */
    touch-action: pan-x pan-y;
    /* 双指缩放时避免浏览器自带的整页缩放把侧边栏一起放大 */
    overscroll-behavior-x: contain;
  }

  .screen__inner {
    min-width: 900px;
    /* 缩放时的性能与质量：transform 走合成层，不触发重排 */
    will-change: transform;
    transform-origin: 0 0;
  }

  /* 缩放控件只在窄屏出现（基础样式里是 display:none） */
  .screen__zoombar {
    display: inline-flex;
  }

  /* 平移提示：手机上没有滚动条，"右边还有内容"必须明说 */
  .screen__pan-hint {
    display: flex;
  }
}
</style>