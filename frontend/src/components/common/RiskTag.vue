<script setup>
import { computed } from 'vue'
import { RISK_TAG_TYPE, RISK_TEXT } from '@/utils/constants'

/**
 * 风险等级标签 —— 全站唯一渲染风险等级的地方。
 *
 * 不各页面自己写 <el-tag :type="...">：风险等级的配色一旦在某个页面写偏，
 * 辅导员在大屏和表格之间切换时就会对不上号。CRISIS 额外加脉冲动效，
 * 因为"危机"工单混在几十行表格里必须第一眼被捞出来。
 */

const props = defineProps({
  level: { type: String, default: '' },
  /** 尺寸：small / default / large */
  size: { type: String, default: 'default' },
  /** 是否对危机等级加脉冲提示 */
  pulse: { type: Boolean, default: true },
})

const text = computed(() => RISK_TEXT[props.level] || props.level || '—')
const type = computed(() => RISK_TAG_TYPE[props.level] || 'info')
const isCrisis = computed(() => props.level === 'CRISIS')
</script>

<template>
  <el-tag
    :type="type"
    :size="size"
    :effect="isCrisis ? 'dark' : 'light'"
    :class="{ 'xy-pulse': isCrisis && pulse }"
    round
  >
    {{ text }}
  </el-tag>
</template>
