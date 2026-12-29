<script setup>
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import OptionItem from './OptionItem.vue'

/**
 * 单题作答卡片。
 *
 * ── 两个关键交互决策 ──
 *
 * 1. **选中后延迟 280ms 再跳下一题**。立即跳会让用户来不及确认自己点的是哪个选项，
 *    尤其在 60+ 题的连续作答里，"我刚才点的是第二项还是第三项"这种不确定感很折磨人。
 *    280ms 刚好够看清高亮，又不至于让节奏变慢。
 *
 * 2. **在延迟窗口内改选会取消上一次的跳转**。否则用户手快点了两项，
 *    会先跳到下一题再莫名其妙往前跳一格。
 */

const props = defineProps({
  /** 服务端下发的题目对象 */
  question: { type: Object, required: true },
  /** 已选分值；undefined 表示未作答 */
  modelValue: { type: Number, default: undefined },
  /** 本题在当前量表内的序号（从 1 开始） */
  indexInPaper: { type: Number, default: 1 },
  paperTotal: { type: Number, default: 0 },
  /** 全局序号，用于"第 n / N 题" */
  serial: { type: Number, default: 1 },
  total: { type: Number, default: 0 },
  paperName: { type: String, default: '' },
  /** 是否禁用交互（提交中） */
  disabled: { type: Boolean, default: false },
})

const emit = defineEmits(['select'])

const ADVANCE_DELAY = 280

/** 本地选中态：先于 modelValue 更新，让高亮不带网络/状态延迟 */
const pending = ref(props.modelValue)
let timer = null

watch(
  () => props.modelValue,
  (v) => {
    pending.value = v
  },
)

watch(
  () => props.question?.questionNo,
  () => {
    clearTimer()
    pending.value = props.modelValue
  },
)

function clearTimer() {
  if (timer) {
    clearTimeout(timer)
    timer = null
  }
}

function choose(option, idx) {
  if (props.disabled) return
  clearTimer()
  pending.value = option.score

  // 用分值定位选中项，而不是用下标：效度题（常识判断）的选项是"是/否"两档，
  // 分值也不是递增的 0、1 → 2、3
  timer = setTimeout(() => {
    timer = null
    emit('select', { option, optionIndex: idx })
  }, ADVANCE_DELAY)
}

/**
 * 选项的字段名是 **score**（`{ label, score }`），不是 `value`。
 * 这个形状同时是 scale_question.options_json 的入库格式与服务端下发格式，
 * 也是服务端 ScoreResult.of 取值的地方 —— 三处必须一致。
 * （曾误用 opt.value：undefined === undefined 会让四个选项全部高亮，
 *   且 rawScore 变成 undefined，服务端算出 NaN。改动前先确认这一行。）
 */
const options = computed(() => props.question?.options || [])

const markers = ['A', 'B', 'C', 'D', 'E', 'F']

/**
 * 卸载时清掉待触发的跳转。
 * 少了这一步，答题中途退出（或提交失败切走）时，那个 280ms 的定时器还会再跑一次，
 * 往一个已经卸载的组件上 emit——表现是"退出后偶尔又跳了一下"。
 */
onBeforeUnmount(clearTimer)
</script>

<template>
  <div class="q-card">
    <!-- 题包与题号：让用户知道"现在在第几题、还剩几题"，长问卷里这点很重要。
         题目按卷面顺序混排后不再"一包连着一包"，所以只说总进度，不再报"本包第几题"。 -->
    <div class="q-card__meta">
      <span class="q-card__paper">{{ paperName }}</span>
      <span class="q-card__serial">
        第 {{ serial }} / {{ total }} 题
      </span>
    </div>

    <h2 class="q-card__content">
      <!-- 反向题、常识题、同源题都不贴"反"标记：贴了等于告诉学生"这题算分方式不一样"，
           也会让同源题连成一组被一眼认出。计分方向由服务端按题库里的 is_reverse 处理，
           学生只需要按自己的真实情况选。 -->
      {{ question.content }}
    </h2>

    <p v-if="question.hint" class="q-card__hint">{{ question.hint }}</p>

    <div class="q-card__options" role="radiogroup">
      <OptionItem
        v-for="(opt, idx) in options"
        :key="opt.score ?? idx"
        :marker="markers[idx] || String(idx + 1)"
        :text="opt.label"
        :selected="pending === opt.score"
        :disabled="disabled"
        @select="choose(opt, idx)"
      />
    </div>
  </div>
</template>

<style scoped>
.q-card {
  background: var(--xy-surface);
  border-radius: var(--xy-radius-lg);
  padding: 28px 32px 32px;
  box-shadow: var(--xy-shadow);
}

.q-card__meta {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 18px;
  font-size: 12px;
}

.q-card__paper {
  padding: 3px 10px;
  border-radius: 999px;
  background: var(--xy-primary-lighter);
  color: var(--xy-primary-dark);
  font-weight: 500;
}

.q-card__serial {
  color: var(--xy-text-muted);
}


.q-card__content {
  font-size: 17px;
  font-weight: 600;
  line-height: 1.65;
  color: var(--xy-text);
  margin-bottom: 22px;
  display: flex;
  align-items: flex-start;
  gap: 8px;
}


.q-card__hint {
  font-size: 12px;
  color: var(--xy-text-muted);
  margin: -14px 0 18px;
}

.q-card__options {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

@media (max-width: 640px) {
  .q-card {
    padding: 20px 18px 24px;
  }

  .q-card__content {
    font-size: 16px;
  }
}
</style>
