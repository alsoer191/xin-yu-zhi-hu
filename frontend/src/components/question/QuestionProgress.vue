<script setup>
import { computed } from 'vue'

/**
 * 答题进度条 + 答题卡。
 *
 * 答题卡（那些小圆点）不是装饰：一份二级筛查有 56 道题，用户中途被打断后
 * 需要一个地方一眼看到"还剩哪几题没答"。点小圆点可以直接跳过去，
 * 而不是只能一题题往前翻。
 *
 * 量表之间的分隔也画在答题卡上——用一道竖线把 PHQ-9 / GAD-7 / SDS / SAS 分开，
 * 用户能感知到"这块答完了，下一块开始"。
 */

const props = defineProps({
  /** 扁平化的题目队列 */
  queue: { type: Array, default: () => [] },
  index: { type: Number, default: 0 },
  /** `${scaleId}:${questionNo}` → 分值 */
  answers: { type: Object, default: () => ({}) },
  /** 是否允许跳题（提交中不允许） */
  clickable: { type: Boolean, default: true },
})

const emit = defineEmits(['jump'])

const answeredCount = computed(() => Object.keys(props.answers).length)
const total = computed(() => props.queue.length)
const percent = computed(() => (total.value === 0 ? 0 : Math.round((answeredCount.value / total.value) * 100)))

function keyOf(q) {
  return `${q.scaleId}:${q.questionNo}`
}

/** 量表边界的位置：该位置之前插一条分隔线 */
const paperStarts = computed(() => {
  const set = new Set()
  props.queue.forEach((q, i) => {
    if (i > 0 && props.queue[i - 1].paperCode !== q.paperCode) set.add(i)
  })
  return set
})
</script>

<template>
  <div class="q-progress">
    <div class="q-progress__head">
      <span class="q-progress__text">
        已作答 <b>{{ answeredCount }}</b> / {{ total }} 题
      </span>
      <span class="q-progress__percent">{{ percent }}%</span>
    </div>

    <el-progress
      :percentage="percent"
      :stroke-width="6"
      :show-text="false"
      color="#2e8b7a"
      class="q-progress__bar"
    />

    <div class="q-progress__dots">
      <template v-for="(q, i) in queue" :key="keyOf(q)">
        <span v-if="paperStarts.has(i)" class="q-progress__divider" />
        <button
          type="button"
          class="q-progress__dot"
          :class="{
            'is-current': i === index,
            'is-answered': answers[keyOf(q)] !== undefined,
          }"
          :disabled="!clickable"
          :title="`第 ${i + 1} 题${answers[keyOf(q)] !== undefined ? ' · 已作答' : ' · 未作答'}`"
          @click="emit('jump', i)"
        >
          {{ i + 1 }}
        </button>
      </template>
    </div>
  </div>
</template>

<style scoped>
.q-progress {
  background: var(--xy-surface);
  border-radius: var(--xy-radius);
  padding: 16px 18px;
  box-shadow: var(--xy-shadow-sm);
}

.q-progress__head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  font-size: 13px;
  color: var(--xy-text-muted);
  margin-bottom: 8px;
}

.q-progress__text b {
  color: var(--xy-primary);
  font-size: 15px;
}

.q-progress__percent {
  font-variant-numeric: tabular-nums;
  color: var(--xy-primary);
  font-weight: 600;
}

.q-progress__bar {
  margin-bottom: 14px;
}

.q-progress__dots {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 5px;
  max-height: 112px;
  overflow-y: auto;
}

.q-progress__divider {
  width: 1px;
  height: 16px;
  background: var(--xy-border-strong);
  margin: 0 4px;
}

.q-progress__dot {
  width: 23px;
  height: 23px;
  padding: 0;
  border: 1px solid var(--xy-border);
  border-radius: 5px;
  background: var(--xy-surface);
  color: var(--xy-text-placeholder);
  font-size: 11px;
  font-variant-numeric: tabular-nums;
  cursor: pointer;
  transition: all 0.15s ease;
}

.q-progress__dot:hover:not(:disabled) {
  border-color: var(--xy-primary-light);
  color: var(--xy-primary);
}

.q-progress__dot:disabled {
  cursor: default;
}

.q-progress__dot.is-answered {
  background: var(--xy-primary-lighter);
  border-color: var(--xy-primary-lighter);
  color: var(--xy-primary-dark);
  font-weight: 600;
}

.q-progress__dot.is-current {
  background: var(--xy-primary);
  border-color: var(--xy-primary);
  color: #fff;
  font-weight: 600;
  box-shadow: 0 0 0 3px rgba(46, 139, 122, 0.18);
}
</style>
