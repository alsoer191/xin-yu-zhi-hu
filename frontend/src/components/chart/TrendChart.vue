<script setup>
import { computed } from 'vue'
import BaseChart from './BaseChart.vue'
import { DIMENSION_ORDER } from '@/utils/constants'

/**
 * 心理状态趋势折线（13 维体系）。
 *
 * ── 与旧版的区别 ──
 * 旧版是"两条 Y 轴 + 四张量表"：PHQ-9/GAD-7 走左轴、SDS/SAS 标准分走右轴，
 * 还要在 SDS 上画 53/73 两条常模线。那套东西的前提是"量表就是判定主体"，
 * 13 维体系下这个前提不存在了，硬套会出现三个问题：轴名对不上、
 * 量纲（0~27 vs 0~100）没有意义、常模线属于已经下线的 SDS。
 *
 * 现在只有一根 Y 轴：**困扰度 0~100**。每个维度一条线，正向维度已在后端翻成
 * `100 - 得分`，所以"线往上走 = 更需要注意"对所有维度都成立。
 *
 * ── 13 条线没法一起看，所以默认只画 5 条 ──
 * 默认取任务书点名的"五维画像"（焦虑/抑郁/压力/自卑/情绪稳定性），
 * 其余维度在 legend 里可点选（ECharts 的 legend 点击就是开关系列）。
 * 不默认全开的原因很直白：13 条彩色线叠在一张 300px 高的图上，谁也读不出趋势。
 */

const props = defineProps({
  /**
   * [{ date, dims: { 抑郁: 42, 焦虑: 38, ... } }]
   * —— 某次测评没覆盖某个维度时，dims 里没有这个 key，折线自动断点
   */
  data: { type: Array, default: () => [] },
  height: { type: [String, Number], default: 320 },
})

/** 五维画像：任务书任务四点名的雷达轴，也是默认展开的五条线 */
const DEFAULT_DIMENSIONS = ['焦虑', '抑郁', '压力', '自卑', '情绪稳定性']

const COLORS = {
  抑郁: '#2e8b7a',
  焦虑: '#5b8ff9',
  压力: '#e8a55c',
  自卑: '#8e7cc3',
  情绪稳定性: '#e86a5c',
  自我效能感: '#3aa675',
  孤独感: '#4fa8c7',
  '正念/觉察': '#9c8a6f',
  乐观性: '#c2a83e',
  冲动性: '#b4693d',
  危机评定: '#d03b3b',
  适应: '#5f9ea0',
  就业: '#7b7fc2',
}

/** 只画本次数据里真正出现过的维度，并按固定轴序排列 */
const activeKeys = computed(() => {
  const seen = new Set()
  for (const row of props.data) {
    Object.keys(row.dims || {}).forEach((k) => seen.add(k))
  }
  return DIMENSION_ORDER.filter((d) => seen.has(d))
})

const option = computed(() => ({
  color: activeKeys.value.map((k) => COLORS[k] || '#94a3b8'),
  grid: { left: 44, right: 24, top: 22, bottom: 44, containLabel: false },
  tooltip: { trigger: 'axis' },
  legend: {
    // 图例固定在底部可横向滚动：13 个维度在窄卡片里排成两行会把绘图区挤掉一半，
    // 之前图例被截成"1/2"就是排不下又不给滚动导致的
    top: null,
    bottom: 0,
    type: 'scroll',
    pageIconSize: 10,
    pageTextStyle: { color: '#7a8b91', fontSize: 11 },
    icon: 'roundRect',
    itemWidth: 10,
    itemHeight: 10,
    textStyle: { color: '#44535a', fontSize: 12 },
    // 默认只选中五维，其余在图例里可点开
    selected: Object.fromEntries(
      activeKeys.value.map((k) => [k, DEFAULT_DIMENSIONS.includes(k)]),
    ),
  },
  xAxis: {
    type: 'category',
    boundaryGap: false,
    data: props.data.map((d) => d.date),
    axisLine: { lineStyle: { color: '#e2eae8' } },
    axisLabel: { color: '#7a8b91', fontSize: 11 },
  },
  yAxis: {
    type: 'value',
    min: 0,
    max: 100,
    name: '困扰度',
    nameTextStyle: { color: '#a8b6ba', fontSize: 11 },
    axisLabel: { color: '#7a8b91', fontSize: 11 },
    splitLine: { lineStyle: { color: '#f0f5f4' } },
  },
  series: activeKeys.value.map((key) => ({
    name: key,
    type: 'line',
    smooth: true,
    connectNulls: false,
    symbolSize: 6,
    data: props.data.map((d) => (d.dims && d.dims[key] != null ? d.dims[key] : null)),
    lineStyle: { width: 2 },
  })),
}))
</script>

<template>
  <BaseChart
    :option="option"
    :height="height"
    empty-text="完成两次以上测评后这里会显示各维度的变化趋势"
  />
</template>