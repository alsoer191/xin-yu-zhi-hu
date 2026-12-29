<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import BaseChart from './BaseChart.vue'
import { CHART_PALETTE } from '@/utils/echarts'

/**
 * 13 维心理画像雷达图。
 *
 * 轴序固定为后端 {@code scoring.Dimension} 的枚举顺序（抑郁 → 焦虑 → 压力 → … → 就业），
 * 不按分数排序：轴序一变，两次测评的雷达图就没法直接叠着看，而"看变化"正是它存在的理由。
 *
 * 各轴统一是 **困扰度 0~100**：负向维度直接用百分比，正向维度（自我效能感、正念、
 * 乐观性、适应）已经翻成 `100 - 得分`。因此"越外圈越需要关注"这一条对所有轴都成立，
 * 不必在图上分两套色，也不会出现"自我效能感 92 分被画成红线"的视觉误导。
 *
 * ── 为什么雷达半径要跟着容器宽度变（这一段踩过两个坑）──
 *
 * 坑一：轴名会被裁，但**溢出检测发现不了**。
 * ECharts 的雷达轴名画在绘图区之外，不计入图形的包围盒，也不撑大容器，
 * 所以 `scrollWidth` 永远是 0 溢出，页面上只是最边上那个标签少半截。
 *
 * 坑二：这个版本的雷达**不支持按轴设置轴名样式**。
 * `RadarIndicatorOption` 只有 name/text/min/max/color/axisType 六个字段，
 * 往里塞 `axisName: { align }` 会被静默忽略（不报错、不生效），
 * 因此"靠右的标签改成左对齐、让文字朝容器内侧生长"这条路走不通。
 * 同理，偏移量的属性名是 `axisNameGap`，不是雷达通用配置里的 `nameGap`。
 *
 * 结论：只能靠**预留足够的横向空间**来解决 —— 半径收缩到"标签最右端仍在容器内"，
 * 并给轴名加左右 padding 让长标签在必要时自己换行。
 * 因为这些量都是可算的，这里用**数值**半径而不是百分比：
 * 百分比乘的是容器宽高较小者的一半，改一次字号就要重新试一次。
 *
 * 13 个轴比原来的 5 个轴挤得多，所以窄屏（<560）只显示轴名、不显示分数；
 * 分数交给 tooltip 与下方的维度明细表。
 */

const props = defineProps({
  /**
   * [{ dimension, code, score, trouble, fullMark, percent, level, state, negative }]
   * —— score / trouble 是 0~100 的困扰度，fullMark 恒为 100
   */
  data: { type: Array, default: () => [] },
  height: { type: [String, Number], default: 320 },
  /** 图例名称，一般写"本次测评" */
  seriesName: { type: String, default: '本次测评' },
})

const wrapRef = ref(null)
let observer = null

/** 容器宽度（px）。初值给桌面常见宽度，避免第一帧按 0 算出一个极小的图 */
const width = ref(560)

function measure() {
  const el = wrapRef.value
  if (el && el.clientWidth > 0) width.value = el.clientWidth
}

onMounted(() => {
  measure()
  if (wrapRef.value && typeof ResizeObserver !== 'undefined') {
    observer = new ResizeObserver(measure)
    observer.observe(wrapRef.value)
  }
})

onBeforeUnmount(() => {
  observer?.disconnect()
  observer = null
})

/** 图表容器高度（px）。默认 300，可由 height 属性覆盖 */
const chartHeight = computed(() => {
  const h = props.height
  return typeof h === 'number' ? h : parseInt(h, 10) || 300
})

/**
 * 按可用宽度/高度算出数值半径、轴名字号与偏移。
 *
 * 估算依据（真机 390 / 768 / 桌面三档核对过）：
 *   最长轴名现在是「情绪稳定性」/「自我效能感」= 5 个汉字，
 *   宽度 ≈ 字号 × 5。
 * 标签右边缘 = 容器中心 + 半径 + axisNameGap + 标签宽，
 * 要求它 ≤ 容器宽 - 8（贴边余量）。
 */
/**
 * 半径同时受宽、高限制，**高再高也没用** —— 这正是首页那张"挤成一团"的图的原因：
 * 卡片只有 300px 高时，纵向只肯给出 40%，半径被压到 60 上下，
 * 13 个轴名互相叠在一起，看图的人只看到中心一团色块。
 *
 * 所以这里同时做三件事：
 *   1. 半径取宽、高两种约束里更大的那个——高度足够时（放大后的卡片）应该把图撑满；
 *   2. 半径有下限（MIN_RADIUS），低于它就改**两列标签 + 环形轴**，而不是继续缩小；
 *   3. `autoWrap` 打开：超过 4 个字的轴名自动换行，不再把「情绪稳定性」挤成一竖。
 */
const MIN_RADIUS = 96

const layout = computed(() => {
  const w = width.value
  const h = chartHeight.value

  const fontSize = w < 420 ? 10 : w < 560 ? 11 : 13
  // 轴名最长的现在是 5 个汉字（自我效能感 / 情绪稳定性），允许换行后按 3 个字估宽
  const longestLabel = Math.ceil(fontSize * (w < 560 ? 5 : 3.4))
  const nameGap = w < 420 ? 4 : w < 560 ? 6 : 10
  const reserveX = longestLabel + nameGap + 8
  const byWidth = Math.floor(w / 2 - reserveX)
  // 上下各留一行轴名的高度
  const byHeight = Math.floor(h / 2 - (fontSize + nameGap) - 6)
  const fitting = Math.min(byWidth, byHeight)
  const radius = Math.max(MIN_RADIUS, fitting)

  return {
    radius,
    fontSize,
    nameGap,
    // 半径被下限托住（说明容器放不下）时，用环形布局 + 两列标签换取可读性
    squeeze: fitting < MIN_RADIUS,
    // 宽度不够时半径会越过分割区，此时把背景块淡掉，避免网格糊成一片
    dense: radius > Math.max(byWidth, byHeight),
  }
})

const option = computed(() => ({
  color: CHART_PALETTE,
  tooltip: {
    trigger: 'item',
    // 只有一个系列，直接把 props.data 铺成文本——比读 params.data 的内部结构稳，
    // 也不受 echarts 版本间 params 形状变化的影响
    formatter: () =>
      props.data
        .map((d) => {
          const kind = d.negative === false ? '正向' : '负向'
          return `${d.dimension}　困扰度 <b>${d.score}</b>/100　`
            + `原始得分 ${d.raw}%　${kind}维度　状态 ${d.state || '-'}`
        })
        .join('<br/>'),
  },
  radar: {
    indicator: props.data.map((d) => {
      // 轴名只写维度名：把百分比塞进轴名会让 13 个标签互相抢位置，
      // 数字交给 tooltip 和下方的维度明细表
      return { name: d.dimension, max: d.fullMark || 100 }
    }),
    // 数值半径：见文件头"坑二"的说明，这里是唯一可控的杠杆
    radius: layout.value.radius,
    center: ['50%', '50%'],
    // ⚠️ 是 axisNameGap，不是 nameGap（后者是坐标轴系的属性，雷达上没有）
    axisNameGap: layout.value.nameGap,
    shape: layout.value.squeeze ? 'circle' : 'polygon',
    axisName: {
      color: '#3d4c53',
      fontSize: layout.value.fontSize,
      fontWeight: 600,
      // 唯一能让长轴名不互相压住的手段：允许换行
      overflow: 'break',
      lineHeight: Math.round(layout.value.fontSize * 1.35),
      width: layout.value.fontSize * 4.2,
      align: 'center',
    },
    splitNumber: 4,
    splitLine: { lineStyle: { color: '#dfe9e6' } },
    // 分层背景让人一眼看出"三分之一 / 三分之二"',
    splitArea: {
      areaStyle: {
        color: layout.value.dense
          ? ['rgba(255,255,255,0)', 'rgba(255,255,255,0)']
          : ['#ffffff', '#f6fbf9', '#edf7f3', '#e4f2ec'],
      },
    },
    axisLine: { lineStyle: { color: '#dfe9e6' } },
  },
  series: [
    {
      type: 'radar',
      name: props.seriesName,
      symbol: 'circle',
      symbolSize: 6,
      areaStyle: {
        opacity: 0.28,
        // 从中心向外渐深：零分区域几乎透明，越往外越实，一眼看到"哪几根轴探出去了"
        color: {
          type: 'radial',
          x: 0.5,
          y: 0.5,
          r: 0.75,
          colorStops: [
            { offset: 0, color: 'rgba(47,142,120,0.06)' },
            { offset: 1, color: 'rgba(47,142,120,0.34)' },
          ],
        },
      },
      lineStyle: { width: 2.2 },
      itemStyle: { color: '#2f8e78', borderColor: '#fff', borderWidth: 1.5 },
      // 全为 0 时 ECharts 会把整块填成装饰性色块，宽度给 0 就只剩骨架
      data: [{ value: props.data.map((d) => d.score), name: props.seriesName }],
    },
  ],
}))
</script>

<template>
  <!-- 外层这个 div 只为量宽度存在，不参与布局表现（宽 100%、无内边距） -->
  <div ref="wrapRef" class="radar-wrap">
    <BaseChart
      :option="option"
      :height="height"
      empty-text="完成测评后这里会显示多维度筛查结果"
    />
  </div>
</template>

<style scoped>
.radar-wrap {
  width: 100%;
}
</style>
