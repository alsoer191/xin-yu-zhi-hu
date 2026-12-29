/**
 * echarts 按需注册（全站唯一注册点）。
 *
 * 不做 `import * as echarts from 'echarts'` 全量引入：全量包约 1MB，
 * 而本项目实际只用到雷达/折线/饼/柱四种图。集中在这里注册还有个好处——
 * 新增图表类型时只改这一个文件，不会出现"某组件自己 use 了一遍"的重复注册。
 *
 * 注意雷达图需要额外注册 RadarComponent（坐标系），只引 RadarChart 是不够的，
 * 少引的报错是运行时的 "Component radar is used but not imported"。
 */

import * as echarts from 'echarts/core'
import { BarChart, LineChart, PieChart, RadarChart } from 'echarts/charts'
import {
  GraphicComponent,
  GridComponent,
  LegendComponent,
  MarkLineComponent,
  RadarComponent,
  TitleComponent,
  TooltipComponent,
} from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'

echarts.use([
  BarChart,
  LineChart,
  PieChart,
  RadarChart,
  GraphicComponent,
  GridComponent,
  LegendComponent,
  MarkLineComponent,
  RadarComponent,
  TitleComponent,
  TooltipComponent,
  CanvasRenderer,
])

/** 图表统一色板：与设计令牌同源，保证图表和页面的绿是同一个绿 */
export const CHART_PALETTE = ['#2e8b7a', '#e8a55c', '#5b8ff9', '#e07a5f', '#8e7cc3', '#52b788']

/** 风险等级 → 图表色（语义色，与 CSS 变量保持一致） */
export const RISK_COLORS = {
  NONE: '#52b788',
  LOW: '#52b788',
  MEDIUM: '#e9b44c',
  HIGH: '#e07a5f',
  CRISIS: '#c1121f',
}

export default echarts
