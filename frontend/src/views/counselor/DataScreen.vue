<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import {
  getCollegeDistribution,
  getGradeTrend,
  getOverview,
  getRiskPie,
  getDimensionRanking,
} from '@/api/stats'
import BaseChart from '@/components/chart/BaseChart.vue'
import { usePinchZoom } from '@/composables/usePinchZoom'
import { CHART_PALETTE, RISK_COLORS } from '@/utils/echarts'
import { RISK, RISK_TEXT, gradeLabel } from '@/utils/constants'

/**
 * 数据大屏。
 *
 * ── 三个刻意的选择 ──
 *
 * 1. **留在布局内，靠 Fullscreen API 拿全屏感**。把路由移出布局确实能独占屏幕，
 *    代价是投屏演示时无法切页面、无法一键退出。整屏按钮一行代码就能做到，
 *    不必拿导航能力去换。
 *
 * 2. **深色主题下不复用浅色图表组件**。PieChart / BarChart 的坐标轴文字是写死的
 *    浅色卡片配色，放在深底上是一片灰。这里直接用 BaseChart 画深色 option——
 *    复用错了地方比不复用更贵。
 *
 * 3. **下钻是全屏联动，不是一个图自己变**。点学院扇区后，风险分布、标签排行、
 *    年级趋势一起收窄到该学院。只改一个图，大屏上就会出现"总分是全院、分布是单院"
 *    的自相矛盾数字，看的人只会怀疑数据。
 */

const loading = ref(true)
const lastUpdate = ref(null)

const overview = ref(null)
const collegeDist = ref([])
const riskDist = ref([])
const dimensionRanking = ref([])
const gradeTrend = ref(null)

/**
 * 13 维度取前 5（大屏只放得下 5 根柱子）。
 *
 * 后端返回全部 13 个维度（0 人的也在）。大屏上**优先显示有人的**，
 * 不够 5 根时用 0 人的补齐 —— 大屏是给别人看的，空着的维度比缺柱子更诚实。
 */
const topDimensions = computed(() => {
  const list = dimensionRanking.value ?? []
  const filled = list.filter((d) => Number(d.value) > 0)
  const rest = list.filter((d) => !(Number(d.value) > 0))
  return [...filled, ...rest].slice(0, 5)
})

/** 下钻到某个学院；null 表示全院视图 */
const drillCollege = ref(null)

// ─────────────────────────── 深色图表主题 ───────────────────────────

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
            style: { text: centerLabel, fill: 'rgba(178,208,214,0.7)', fontSize: 12, textAlign: 'center' },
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

/** 学院分布：用语义色表让"哪个学院预警多"一眼可比 */
const collegeOption = computed(() =>
  pieOption(
    collegeDist.value.map((d, i) => ({
      ...d,
      itemStyle: { color: CHART_PALETTE[i % CHART_PALETTE.length] },
    })),
    { colors: CHART_PALETTE, centerLabel: drillCollege.value ? '年级数' : '学院数' },
  ),
)

const riskOption = computed(() =>
  pieOption(riskDist.value, {
    colors: riskDist.value.map((d) => RISK_COLORS[d.name] || '#c7d2d0'),
    centerLabel: '工单总数',
  }),
)

const tagOption = computed(() => {
  // 横向柱：Y 轴类目从下往上排，倒序否则第一名沉底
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
let boundInstance = null

/* ─────────────────────── 手机端双指缩放（见 composables/usePinchZoom.js）───
   大屏在手机上保持三列版面、靠横向滑动查看，但字与数字偏小，需要能放大。
   这里只缩放**内容区**（.screen__inner），不涉及页面其它部分 ——
   用系统手势缩放会把侧边栏一起放大，体验很糟。

   ⚠️ 缩放后必须手动 resize 图表：CSS transform 不改变布局尺寸，
      BaseChart 内部的 ResizeObserver 不会触发，canvas 会是被拉伸的糊图。 */
const screenRef = ref(null)
const screenInnerRef = ref(null)
const riskChartRef = ref(null)
const tagChartRef = ref(null)
const trendChartRef = ref(null)

/**
 * 把当前页面上所有图表重新绘制一遍（缩放结束后调用）
 */
function resizeAllCharts() {
  // ⚠️ 正确用法：模板 ref 拿到的是 **BaseChart 组件实例**，
  //    它通过 defineExpose 暴露了 resize()。
  //    最初我写成 `ref.value.getInstance().resize()` —— 也能跑，但多绕一层，
  //    而且若某张图还没挂载（getInstance 返回 null）会抛异常，
  //    导致它**后面**的图表都 resize 不到。所以这里逐张判类型。
  const refs = [collegeChartRef, riskChartRef, tagChartRef, trendChartRef]
  refs.forEach((r) => {
    const comp = r.value
    if (comp && typeof comp.resize === 'function') comp.resize()
  })
}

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
  // 手机上进来就先缩到"整屏刚好铺满"，一屏看完；桌面端容器够宽，fit 结果就是 1
  fitOnMount: true,
  // 缩放结束时重绘图表，避免放大的图表变糊
  onScaleEnd: () => nextTick(resizeAllCharts),
})

/**
 * 倍率文字。
 * 小于 1 显示百分比（"36%"）—— 这是缩小到适配时的自然读法；
 * 大于等于 1 显示倍数（"1×"/"2×"）。
 */
const zoomText = computed(() => {
  const s = zoomScale.value
  if (s < 0.995) return `${Math.round(s * 100)}%`
  // 去掉多余的小数位：1.00 → 1，1.50 → 1.5
  return `${Number(s.toFixed(2))}×`
})

/**
 * 扇区点击 → 下钻。BaseChart 不透传 echarts 事件，所以拿到实例自己挂。
 * 记录已挂载的实例，避免数据刷新时重复 `on('click')` 导致一次点击触发多次请求。
 */
function bindCollegeClick() {
  const inst = collegeChartRef.value?.getInstance?.()
  if (!inst || inst === boundInstance) return
  inst.on('click', (params) => {
    if (drillCollege.value) return
    drillCollege.value = params.name
    load()
  })
  boundInstance = inst
}

async function load() {
  loading.value = true
  const college = drillCollege.value || undefined
  try {
    const [ov, colleges, risk, tags, trend] = await Promise.allSettled([
      getOverview(),
      getCollegeDistribution(college ? { college } : undefined),
      getRiskPie({ college }),
      getDimensionRanking({ college }),
      getGradeTrend({ college }),
    ])
    overview.value = ov.value ?? null
    collegeDist.value = colleges.value ?? []
    riskDist.value = risk.value ?? []
    dimensionRanking.value = tags.value ?? []
    gradeTrend.value = trend.value ?? null
    lastUpdate.value = new Date()
  } finally {
    loading.value = false
    await nextTick()
    bindCollegeClick()
  }
}

function backToAll() {
  drillCollege.value = null
  load()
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
  // 离开页面时退出全屏，否则用户会以为"整个系统卡在全屏了"
  if (document.fullscreenElement) document.exitFullscreen().catch(() => {})
})

/** 危机数单独取色：这是大屏上唯一必须被记住的数字 */
const STAT_CARDS = computed(() => [
  { key: 'studentTotal', label: '管辖学生', value: overview.value?.studentTotal, cls: '' },
  { key: 'warningTotal', label: '累计预警', value: overview.value?.warningTotal, cls: '' },
  { key: 'crisisTotal', label: '危机工单', value: overview.value?.crisisTotal, cls: 'is-crisis' },
  { key: 'highTotal', label: '高风险', value: overview.value?.highTotal, cls: 'is-high' },
  { key: 'closedTotal', label: '已结案', value: overview.value?.closedTotal, cls: 'is-closed' },
])

/** 风险图例按固定顺序展示，避免数据变化时颜色跟着换 */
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
  <!-- ⚠️ 手势只挂在 .screen 上（它才是横向滚动容器）。
       v-on="zoomHandlers" 里只有两指才 preventDefault，
       单指滑动仍交给浏览器做原生横向滚动 —— 大屏原本就靠它看右边的图表。 -->
  <div ref="screenRef" class="screen" v-on="zoomHandlers">
    <!-- 内容层：双指缩放/平移作用在这一层。transform 由 usePinchZoom 直接写 style，
         不走 :style 绑定 —— 手势期间每帧都要更新，走响应式会带来不必要的 diff。 -->
    <div ref="screenInnerRef" class="screen__inner">
      <!-- 顶栏 -->
      <header class="screen__head">
        <div class="screen__title">
          <span class="screen__title-mark" />
          <div>
            <h1>心理健康多维筛查与预警驾驶舱</h1>
            <p>数据范围：当前登录辅导员的管辖学生 · 全部统计由服务端按权限收窄</p>
          </div>
        </div>

        <div class="screen__head-right">
          <button
            v-if="drillCollege"
            type="button"
            class="screen__drill"
            @click="backToAll"
          >
            下钻中：{{ drillCollege }}
            <span class="screen__drill-x">×</span>
          </button>

          <div class="screen__clock">
            <span class="screen__clock-time">{{ clockText }}</span>
            <span class="screen__clock-day">{{ weekdayText }}</span>
          </div>

          <button type="button" class="screen__fs" @click="toggleFullscreen">
            {{ isFullscreen ? '退出全屏' : '整屏显示' }}
          </button>

          <!-- ── 缩放控制组 ──
               触屏用双指捏合，这里给不能捏合的场合（鼠标、投屏演示）留按钮，
               同时也让"当前处于什么缩放状态"可见 —— 缩小到适配时用户最容易
               以为"字怎么变小了"，有倍率显示就不会误解。 -->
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
           大屏在手机上是"保持三列版面 + 横向滑动"，而触屏没有滚动条，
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

      <!-- 图表区 -->
      <div class="screen__grid">
        <section class="screen__card" :style="{ '--i': 5 }">
          <div class="screen__card-title">
            {{ drillCollege ? `${drillCollege} · 年级分布` : '学院预警分布' }}
            <span v-if="!drillCollege" class="screen__hint">点击扇区可下钻</span>
          </div>
          <div :class="{ 'screen__drillable': !drillCollege }">
            <BaseChart
              ref="collegeChartRef"
              :option="collegeOption"
              :loading="loading"
              :height="252"
              empty-text="暂无预警数据"
            />
          </div>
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
            <!-- ⚠️ 这张图的口径改过三轮，前三轮都是"各柱之和 > 管辖学生数"：
                  ① 原先按**测评记录数**统计 —— main_tag 是会话级标签
                     （一次会话 6~7 条记录都带同一个），于是某标签 20 人、
                     而该辅导员只管 9 个学生。
                  ② 改成 COUNT(DISTINCT user_id) 后仍不对 —— 学生的标签会变
                     （先"抑郁"、后"危机"），去重人数会把同一个人算进两个标签，
                     3 个学生算出 4 人。
                  ③ 换成 13 维度后第一次仍不对 —— 一次测评落成 6~8 条 record，
                     每行只带自己那几个维度，"每人取最新一行"只能拿到 2 个维度，
                     图上只剩两根柱子。
                  现在后端取**每个学生最近一次测评**（按 session_no + level 成批），
                  统计这一批里 13 个维度各自有多少人。一个人可以同时落在
                  「抑郁」和「孤独感」两根柱子上 —— 所以**各柱之和 ≥ 学生数**，
                  这与标签排行不同，不要拿它和学生数对账。 -->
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
/*
 * 深色面板。局部变量只在 .screen 内生效，不会污染布局的其他页面。
 */
.screen {
  --sc-accent: #7cc0b2;
  --sc-text: #e8f4f2;
  --sc-text-dim: rgba(178, 208, 214, 0.72);
  --sc-line: rgba(124, 192, 178, 0.18);
  --sc-crisis: #ff5c5c;
  --sc-high: #ff9a62;

  min-height: 100%;
  padding: 22px 24px 28px;
  background:
    radial-gradient(1100px 520px at 12% -10%, #14384a 0%, rgba(20, 56, 74, 0) 62%),
    radial-gradient(900px 480px at 92% 0%, #10323c 0%, rgba(16, 50, 60, 0) 58%),
    #08151c;
  color: var(--sc-text);
}

.screen__inner {
  max-width: 1680px;
  margin: 0 auto;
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

/* ── 顶栏 ── */
.screen__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20px;
  flex-wrap: wrap;
  padding-bottom: 16px;
  margin-bottom: 18px;
  border-bottom: 1px solid var(--sc-line);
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
  background: linear-gradient(180deg, var(--sc-accent), rgba(124, 192, 178, 0.1));
}

.screen__title h1 {
  font-size: 21px;
  font-weight: 700;
  letter-spacing: 1px;
  color: var(--sc-text);
  margin-bottom: 3px;
}

.screen__title p {
  font-size: 11.5px;
  color: var(--sc-text-dim);
}

.screen__head-right {  display: flex;
  align-items: center;
  gap: 14px;
  flex-wrap: wrap;
}

.screen__drill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 5px 12px;
  border-radius: 999px;
  border: 1px solid rgba(255, 154, 98, 0.45);
  background: rgba(255, 154, 98, 0.12);
  color: #ffb98a;
  font-size: 12px;
  cursor: pointer;
  transition: all 0.16s ease;
}

.screen__drill:hover {
  background: rgba(255, 154, 98, 0.22);
}

.screen__drill-x {
  font-size: 14px;
  line-height: 1;
}

.screen__clock {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  line-height: 1.3;
}

.screen__clock-time {
  font-size: 17px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  letter-spacing: 0.5px;
}

.screen__clock-day {
  font-size: 11px;
  color: var(--sc-text-dim);
}

.screen__fs {
  padding: 6px 14px;
  border-radius: 6px;
  border: 1px solid rgba(124, 192, 178, 0.42);
  background: rgba(124, 192, 178, 0.12);
  color: var(--sc-accent);
  font-size: 12px;
  cursor: pointer;
  transition: all 0.16s ease;
}

.screen__fs:hover {
  background: rgba(124, 192, 178, 0.24);
}

/* ── 指标卡 ── */
.screen__stats {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(150px, 1fr));
  gap: 12px;
  margin-bottom: 16px;
}

/*
 * 大屏进场：统计卡与图表卡逐个淡入上浮。
 *
 * 大屏是"挂在墙上一直亮着"的东西，正常情况下用户很少盯着它刷新，
 * 所以进场动画的意义不是好看，而是**让刚进页面的人知道数据在哪几块**——
 * 一次浮现把视线引过去，比静态的六块深色面板好认得多。
 *
 * 用 --i 计算延迟而不是 nth-child：卡片数量会随数据/权限变化，
 * 写死序号会错位。延迟封顶在 8 档（统计卡 5 张 + 图表卡 4 张），
 * 再加会让人明显觉得"在等"。用局部变量名 --i，别跟 --sc-* 这套主题变量混。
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
  position: relative;
  padding: 14px 18px;
  border-radius: 8px;
  border: 1px solid var(--sc-line);
  background: linear-gradient(180deg, rgba(124, 192, 178, 0.1), rgba(255, 255, 255, 0.015));
  overflow: hidden;
}

/* 顶部一条细亮线：比整块发光更克制，也不干扰读数 */
.screen__stat::before {
  content: '';
  position: absolute;
  inset: 0 0 auto;
  height: 2px;
  background: linear-gradient(90deg, transparent, var(--sc-accent), transparent);
  opacity: 0.55;
}

.screen__stat.is-crisis::before {
  background: linear-gradient(90deg, transparent, var(--sc-crisis), transparent);
  opacity: 1;
}

.screen__stat.is-high::before {
  background: linear-gradient(90deg, transparent, var(--sc-high), transparent);
}

.screen__stat-value {
  display: block;
  font-size: 28px;
  font-weight: 700;
  line-height: 1.15;
  font-variant-numeric: tabular-nums;
  color: var(--sc-text);
}

.screen__stat.is-crisis .screen__stat-value {
  color: var(--sc-crisis);
}

.screen__stat.is-high .screen__stat-value {
  color: var(--sc-high);
}

.screen__stat.is-closed .screen__stat-value {
  color: #7ec8a9;
}

.screen__stat-label {
  font-size: 11.5px;
  letter-spacing: 0.5px;
  color: var(--sc-text-dim);
}

/* ── 图表卡 ── */
.screen__grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 14px;
}

.screen__card {
  padding: 14px 16px 10px;
  border-radius: 8px;
  border: 1px solid var(--sc-line);
  background: linear-gradient(180deg, rgba(124, 192, 178, 0.055), rgba(255, 255, 255, 0.012));
}

.screen__card--wide {
  grid-column: 1 / -1;
}

.screen__card-title {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 10px;
  font-size: 13.5px;
  font-weight: 600;
  color: var(--sc-text);
  margin-bottom: 6px;
}

.screen__hint {
  font-size: 11px;
  font-weight: 400;
  color: rgba(178, 208, 214, 0.55);
}

/* 可下钻时给手型光标，否则点了没反应会让人以为图坏了 */
.screen__drillable :deep(.base-chart__canvas) {
  cursor: pointer;
}

.screen__risk-legend {
  display: flex;
  justify-content: center;
  gap: 14px;
  flex-wrap: wrap;
  padding: 2px 0 10px;
}

/* ── 缩放控制组 ──
   触屏用双指捏合，这里给不能捏合的场合（鼠标操作、投屏演示）留按钮。
   同时它让"当前缩放状态"可见 —— 缩小到适配时用户最容易以为
   "字怎么变小了 / 图怎么变小了"，有倍率显示就不会误解。 */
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
  border: 1px solid var(--sc-line);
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
  color: var(--sc-text);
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
  color: var(--sc-text-dim);
  font-size: 12px;
  font-variant-numeric: tabular-nums;
  cursor: pointer;
  transition: background 0.15s, color 0.15s;
}

.screen__zoomval:hover {
  background: rgba(124, 192, 178, 0.16);
  color: var(--sc-text);
}

/* 已适配整屏：用强调色标一下，这是"当前状态"而不是一个可点的动作 */
.screen__zoomval--fit {
  color: var(--sc-accent);
}

.screen__risk-item {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 11.5px;
  color: var(--sc-text-dim);
  font-variant-numeric: tabular-nums;
}

.screen__risk-item i {
  width: 7px;
  height: 7px;
  border-radius: 50%;
}

@media (max-width: 1180px) {
  .screen__grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

/**
 * ── 手机端：不压扁，改成横向平移 ──
 *
 * 大屏（驾驶舱）是一块**固定信息密度的看板**：6 个图表各自有坐标轴、
 * 图例与数据标签，最小可读宽度约 300px。在 390px 屏上把它们塞进单列，
 * 结果不是"适配了"，而是每个图被压到读不出来（实测标题与图例互相重叠）。
 *
 * 所以这里的选择是**保持版面、允许横向平移**，并给一个提示。
 * 这与普通页面的策略不同 —— 普通页面在手机上应该是纵向单列，
 * 而驾驶舱的语义是"一屏总览"，纵向堆叠会让它失去这个语义。
 *
 * 900px 是 3 列布局的最小可用宽度：3 × 300 + 间距。
 */
@media (max-width: 780px) {
  .screen__grid {
    /* 不再塌成单列：给一个最小宽度，让 3 列结构保留、由外层横向滚动 */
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
    /* ⚠️ 关键：显式允许浏览器处理单指平移手势。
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
