<script setup>
import { computed } from 'vue'
import BaseChart from './BaseChart.vue'
import { CHART_PALETTE, RISK_COLORS } from '@/utils/echarts'

/**
 * 环形分布图（学院占比 / 风险等级分布 / 标签排行共用）。
 *
 * 用环形而不是实心饼：中间那块留白用来放"总计"，比在旁边再摆一个数字卡片更省空间，
 * 也让图在卡片里显得不那么大。
 *
 * 传入 riskColors 时按风险等级取语义色——风险分布的配色必须和其他页面一致，
 * 否则辅导员在大屏上看到的红和表格里的红不是一个红。
 */

const props = defineProps({
  /** [{ name, value }] */
  data: { type: Array, default: () => [] },
  height: { type: [String, Number], default: 280 },
  /** 中心文案，一般写总计 */
  centerLabel: { type: String, default: '' },
  /** 是否按风险等级语义色着色 */
  riskColors: { type: Boolean, default: false },
  /** 内径占比，0 则退化为实心饼 */
  innerRadius: { type: String, default: '52%' },
  emptyText: { type: String, default: '暂无数据' },
})

const total = computed(() => props.data.reduce((sum, d) => sum + (d.value || 0), 0))

const option = computed(() => ({
  color: props.riskColors
    ? props.data.map((d) => RISK_COLORS[d.name] || '#c7d2d0')
    : CHART_PALETTE,
  tooltip: {
    trigger: 'item',
    formatter: (p) => `${p.name}<br/><b>${p.value}</b> 例（${p.percent}%）`,
  },
  legend: {
    bottom: 0,
    icon: 'circle',
    itemWidth: 8,
    itemHeight: 8,
    textStyle: { color: '#44535a', fontSize: 12 },
  },
  series: [
    {
      type: 'pie',
      radius: [props.innerRadius, '72%'],
      center: ['50%', '46%'],
      avoidLabelOverlap: true,
      // 标签放在引导线上，扇区太小的时候不显示文字，只留色块
      label: {
        show: true,
        formatter: '{b}\n{d}%',
        color: '#44535a',
        fontSize: 11,
        lineHeight: 15,
      },
      labelLine: { length: 8, length2: 8, lineStyle: { color: '#cfdcda' } },
      itemStyle: { borderColor: '#fff', borderWidth: 2 },
      data: props.data,
    },
  ],
  graphic: props.centerLabel
    ? [
        {
          type: 'text',
          left: 'center',
          top: '40%',
          style: { text: props.centerLabel, fill: '#7a8b91', fontSize: 12, textAlign: 'center' },
        },
        {
          type: 'text',
          left: 'center',
          top: '46%',
          style: {
            text: String(total.value),
            fill: '#1f2a2e',
            fontSize: 22,
            fontWeight: 600,
            textAlign: 'center',
          },
        },
      ]
    : undefined,
}))
</script>

<template>
  <BaseChart :option="option" :height="height" :empty-text="emptyText" />
</template>
