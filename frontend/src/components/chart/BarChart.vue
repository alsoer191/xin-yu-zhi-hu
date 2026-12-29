<script setup>
import { computed } from 'vue'
import BaseChart from './BaseChart.vue'
import { CHART_PALETTE } from '@/utils/echarts'

/**
 * 横向柱状图，用于问题标签排行。
 *
 * 用横向而不是纵向：标签是中文，纵向柱的 x 轴标签会挤在一起要么旋转 45° 要么截断，
 * 横向柱的标签有整行空间，读起来不费劲。
 *
 * 排序在数据层做（后端 ORDER BY 或调用方 sort），组件不重排——
 * "图上看到的顺序"和"接口返回的顺序"不一致是会让人怀疑数据的。
 */

const props = defineProps({
  /** [{ name, value }] */
  data: { type: Array, default: () => [] },
  height: { type: [String, Number], default: 280 },
  /** 数值单位后缀 */
  unit: { type: String, default: '' },
  emptyText: { type: String, default: '暂无数据' },
})

/** Y 轴类目要倒序：echarts 的类目轴从下往上排，不倒序的话第一名会沉到最底下 */
const categories = computed(() => props.data.map((d) => d.name).reverse())
const values = computed(() => props.data.map((d) => d.value).reverse())

const option = computed(() => ({
  color: CHART_PALETTE,
  grid: { left: 8, right: 40, top: 12, bottom: 8, containLabel: true },
  tooltip: {
    trigger: 'axis',
    axisPointer: { type: 'shadow' },
    formatter: (params) => `${params[0].name}<br/><b>${params[0].value}</b>${props.unit}`,
  },
  xAxis: {
    type: 'value',
    axisLabel: { color: '#7a8b91', fontSize: 11 },
    splitLine: { lineStyle: { color: '#f0f5f4' } },
  },
  yAxis: {
    type: 'category',
    data: categories.value,
    axisLine: { lineStyle: { color: '#e2eae8' } },
    axisTick: { show: false },
    axisLabel: { color: '#44535a', fontSize: 12 },
  },
  series: [
    {
      type: 'bar',
      barWidth: 14,
      data: values.value,
      itemStyle: { borderRadius: [0, 7, 7, 0], color: '#2e8b7a' },
      label: { show: true, position: 'right', color: '#7a8b91', fontSize: 11 },
    },
  ],
}))
</script>

<template>
  <BaseChart :option="option" :height="height" :empty-text="emptyText" />
</template>
