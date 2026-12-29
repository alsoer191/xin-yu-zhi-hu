<script setup>
import { nextTick, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import echarts from '@/utils/echarts'

/**
 * 图表基座。
 *
 * 全站所有 echarts 都必须走这个组件，原因只有一个：**销毁与重绘**。
 * 直接在每个页面里写 echarts.init 的典型后果是切路由后实例没 dispose，
 * ResizeObserver 和 canvas 一直挂在内存里——大屏页面反复进出时特别明显。
 *
 * 三件事在这里做掉，页面不用管：
 *   1. ResizeObserver 跟随容器尺寸（窗口缩放、侧边栏收起都能自适应）
 *   2. onBeforeUnmount 里 dispose，并断开 observer
 *   3. 容器尺寸为 0 时不 init（隐藏的 tab 里 init 会得到 0×0 的画布，之后再显示是空白）
 */

const props = defineProps({
  /** echarts option；用 shallowRef 存实例，避免 Vue 深度代理整个 echarts 对象 */
  option: { type: Object, required: true },
  height: { type: [String, Number], default: 280 },
  /** 数据变化时是否清空旧配置重绘（默认 true；增量更新时设为 false 更平滑） */
  notMerge: { type: Boolean, default: true },
  loading: { type: Boolean, default: false },
  /** 空数据时的占位文案，传空字符串则不显示 */
  emptyText: { type: String, default: '暂无数据' },
})

const wrapRef = ref(null)
const chartRef = shallowRef(null)
let observer = null

/**
 * 入场动画参数。
 *
 * 放在基座而不是每个图里各写一遍：全站十几张图（首页雷达/趋势、大屏饼图/柱状、
 * 报告页雷达…）如果各配各的，会出现"这张有动画那张没动画"的参差感，
 * 而学生/老师看到的第一眼就是这种不一致。
 *
 * 三个值都是刻意的：
 *   - 900ms：比默认 1000ms 略快。大屏一屏有六七张图同时入场，
 *     1000ms 会显得拖沓；900ms 既看得清扇形展开的过程，又不至于让人等。
 *   - cubicOut：先快后慢。线性展开看起来像机器在填色，
 *     cubicOut 收尾有个自然的减速，观感更接近"长出来"。
 *   - 不用 animationDelay 错开：谁先谁后取决于数据到达顺序，
 *     拿它做节拍会让同一页面每次刷新的节奏都不一样。
 */
const ANIMATION = {
  animation: true,
  animationDuration: 900,
  animationEasing: 'cubicOut',
  // 数据更新时也走一遍过渡，而不是"啪"地跳到新值 —— 趋势图按月更新时尤其明显
  animationDurationUpdate: 500,
  animationEasingUpdate: 'cubicOut',
}

const resolvedHeight = () =>
  typeof props.height === 'number' ? `${props.height}px` : props.height

/**
 * data 数组里的一个元素是不是"空的"。
 *
 * 只在能明确判定为空时返回 true —— 判定不出来一律当作**有**数据。
 * 这个方向是刻意的：把有数据的图误判成空态，是"图没了"这种一眼可见的故障；
 * 误判成有数据，最多是画一张空坐标系。两害相权取其轻。
 *
 * 三张图传进来的 data 形状不同，各有各的空法：
 *   - 折线/柱状：`number[]`（折线里**允许有 null**——某个月没有 SDS 分就是这样）
 *   - 雷达：`[{ value: number[], name }]`，外层数组恒为 1 个元素，
 *     **数据全在里层的 value 数组里** —— 这正是原先判空的漏洞所在
 *   - 饼图：`[{ value: number, name }]`
 */
function isEmptyDatum(el) {
  // 数字 / null 这类裸值：交给"判不出就不算空"
  if (!el || typeof el !== 'object') return false
  if (!Object.prototype.hasOwnProperty.call(el, 'value')) return false
  const v = el.value
  if (Array.isArray(v)) return v.length === 0
  return v === null || v === undefined || v === ''
}

function seriesHasData(s) {
  if (!s) return false
  if (!Array.isArray(s.data)) {
    // 非数组（例如 data 直接是个对象）保持原行为
    return s.data != null
  }
  if (s.data.length === 0) return false
  // 所有元素都是空值容器才算空：饼图里某一个扇区为 0 不等于整张图没数据
  return !s.data.every(isEmptyDatum)
}

function hasData() {
  const series = props.option?.series
  if (!series) return false
  const list = Array.isArray(series) ? series : [series]
  return list.some(seriesHasData)
}

/** 把统一的动画参数叠到页面传来的 option 上，页面的显式设置优先（便于个别图关掉动画） */
function withAnimation(option) {
  if (!option) return option
  return { ...ANIMATION, ...option }
}

function init() {
  if (!wrapRef.value) return
  const { clientWidth, clientHeight } = wrapRef.value
  // 容器还没尺寸（在隐藏的 el-tab 里）——等尺寸出来再说，硬 init 会得到空白画布
  if (clientWidth === 0 || clientHeight === 0) return

  /*
   * 有数据之前不建实例。
   *
   * 这是入场动画能不能播出来的关键：如果先拿空 series 建了实例、铺过一遍 option，
   * 等真数据到了 setOption，ECharts 会按"数据更新"处理 —— 扇形/柱子直接出现在
   * 终点位置，一点展开过程都没有。反过来，第一次 setOption 就带着真数据，
   * 它才认这是首次渲染，把动画从头播一遍。
   *
   * 代价是"先空后填"的图会晚一点建实例 —— 但那种图本来就没东西可看，
   * 真正要紧的是数据到达的那一刻看得出来它在动。
   */
  if (!chartRef.value) {
    if (!hasData()) return
    chartRef.value = echarts.init(wrapRef.value)
  }
  chartRef.value.setOption(withAnimation(props.option), props.notMerge)

  if (props.loading) {
    chartRef.value.showLoading({ text: '加载中', color: '#2e8b7a', textColor: '#7a8b91' })
  } else {
    chartRef.value.hideLoading()
  }
}

function resize() {
  chartRef.value?.resize()
}

onMounted(() => {
  init()
  // 监听容器而非 window：侧边栏收起时窗口尺寸没变，但容器变了，
  // 只监听 window 的话图表会被压扁
  if (wrapRef.value && typeof ResizeObserver !== 'undefined') {
    observer = new ResizeObserver(() => {
      if (!chartRef.value) init()
      else resize()
    })
    observer.observe(wrapRef.value)
  }
})

watch(
  () => props.option,
  () => init(),
  { deep: true },
)

/*
 * 数据从"没有"变成"有"时，容器的 v-show 会由隐藏切成可见。
 * ECharts 在 display:none 的容器里量到的尺寸是 0，切回来之后不会自己知道，
 * 表现就是画布停在 0×0、图一片空白。ResizeObserver 大多数时候能兜住，
 * 但它在部分浏览器里对 display 切换不触发 —— 这里显式补一次，不依赖运气。
 */
watch(
  () => hasData(),
  (has) => {
    if (!has) return
    nextTick(() => {
      if (!chartRef.value) {
        init()
      } else if (wrapRef.value) {
        const { clientWidth, clientHeight } = wrapRef.value
        if (clientWidth > 0 && clientHeight > 0) chartRef.value.resize()
      }
    })
  },
)

watch(
  () => props.loading,
  () => init(),
)

onBeforeUnmount(() => {
  observer?.disconnect()
  observer = null
  chartRef.value?.dispose()
  chartRef.value = null
})

// 供父组件调用（如全屏切换后手动触发一次 resize）
defineExpose({ resize, getInstance: () => chartRef.value })
</script>

<template>
  <div class="base-chart" :style="{ height: resolvedHeight() }">
    <div v-show="hasData()" ref="wrapRef" class="base-chart__canvas" />
    <div v-if="!hasData() && emptyText" class="base-chart__empty">
      <el-icon :size="26"><DataLine /></el-icon>
      <span>{{ emptyText }}</span>
    </div>
  </div>
</template>

<style scoped>
.base-chart {
  position: relative;
  width: 100%;
}

.base-chart__canvas {
  width: 100%;
  height: 100%;
}

.base-chart__empty {
  position: absolute;
  inset: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 8px;
  color: var(--xy-text-placeholder);
  font-size: 13px;
}
</style>
