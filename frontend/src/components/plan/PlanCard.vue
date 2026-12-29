<script setup>
import { computed, ref } from 'vue'

/**
 * 干预方案卡片。
 *
 * 封面图的降级策略：`coverImage` 指向 /img/plan/*.jpg，图不存在时**不显示破图标**，
 * 而是回落到方案自带的 coverGradient 渐变。这样即使答辩机器上没放图片素材，
 * 页面依然是完整、有设计感的——素材缺失不该让演示看起来像坏了。
 *
 * 渐变是每个方案自带的（写在后端 intervention_plan 的字段里），不是随机生成，
 * 所以同一个方案每次出现都是同一个颜色，不会给人"页面在闪"的错觉。
 */

const props = defineProps({
  plan: { type: Object, required: true },
  /** compact = 首页的横向小卡；full = 方案列表的纵向大卡 */
  variant: { type: String, default: 'full' },
  /** 是否显示"匹配原因"标记 */
  showMatch: { type: Boolean, default: true },
})

const emit = defineEmits(['click'])

const imageFailed = ref(false)

const showImage = computed(() => Boolean(props.plan.coverImage) && !imageFailed.value)

/** 匹配来源：命中本学院/本年级的方案给一个说明，让推荐看起来不是随机推的 */
const matchReason = computed(() => {
  const parts = []
  if (props.plan.targetCollege) parts.push(props.plan.targetCollege)
  if (props.plan.targetGrade) parts.push(`${props.plan.targetGrade} 级`)
  return parts.join(' · ')
})

/**
 * 无图时的封面底色。
 *
 * 用 CSS 变量把渐变交给样式层，而不是直接写 background —— 因为大卡还想在
 * 渐变上叠一层斜向的明暗（见 .plan-card--full 的 background-image），
 * 内联 style 的 background 会整个盖掉多层 background-image。
 */
const coverStyle = computed(() =>
  showImage.value ? {} : { '--plan-gradient': props.plan.coverGradient || 'var(--xy-bg-deep)' },
)
</script>

<template>
  <article class="plan-card" :class="`plan-card--${variant}`" @click="emit('click', plan)">
    <div
      class="plan-card__cover"
      :style="coverStyle"
    >
      <img
        v-if="showImage"
        :src="plan.coverImage"
        :alt="plan.title"
        loading="lazy"
        @error="imageFailed = true"
      />
      <!-- 无图时用标签文字占住封面的视觉重心，避免"大片纯色 + 小字"的空洞感 -->
      <span v-if="!showImage" class="plan-card__cover-tag">{{ plan.targetProblem }}</span>
      <span class="plan-card__read">{{ plan.readMinutes }} 分钟</span>
    </div>

    <div class="plan-card__body">
      <h3 class="plan-card__title">{{ plan.title }}</h3>
      <p class="plan-card__summary">{{ plan.summary }}</p>

      <div class="plan-card__foot">
        <!-- 用 light + round，跟全站 RiskTag 同一套观感。
             原来是 effect="plain"：透明底 + 一圈浅边框，放在浅灰卡片上等于
             "灰底上的灰框"，截图里那个看不清的方块就是它。 -->
        <el-tag size="small" effect="light" type="success" round>{{ plan.targetProblem }}</el-tag>
        <span
          v-if="showMatch && matchReason"
          class="plan-card__match"
          title="该方案针对此范围定向推送"
        >
          <el-icon :size="13"><Aim /></el-icon>{{ matchReason }}
        </span>
        <span v-else-if="showMatch" class="plan-card__match plan-card__match--general">
          通用方案
        </span>
      </div>
    </div>
  </article>
</template>

<style scoped>
.plan-card {
  display: flex;
  background: var(--xy-surface);
  border-radius: var(--xy-radius);
  overflow: hidden;
  box-shadow: var(--xy-shadow-sm);
  cursor: pointer;
  border: 1px solid transparent;
  transition:
    box-shadow 0.2s ease,
    transform 0.2s ease,
    border-color 0.2s ease;
}

.plan-card:hover {
  box-shadow: var(--xy-shadow-lg);
  transform: translateY(-2px);
  border-color: var(--xy-border);
}

/* ── 纵向大卡 ── */
.plan-card--full {
  flex-direction: column;
}

/*
 * 大卡的封面从 132px 收到 92px，并让渐变往右下倾斜。
 *
 * 原来 132px 高 + 满宽渐变 + 居中一行大字，在 680px 宽的抽屉里是一块
 * 又扁又空的色块（截图里那块"焦虑"就是）—— 高度和宽度比例失衡，
 * 文字被压在中间反而显得更空。收矮之后图片/色块回到"装饰条"的比例，
 * 视线会自然落到下面的标题上，而标题才是学生要读的东西。
 */
.plan-card--full .plan-card__cover {
  height: 92px;
  background-image:
    linear-gradient(115deg, rgba(0, 0, 0, 0.12), rgba(255, 255, 255, 0.06)),
    var(--plan-gradient, none);
  background-blend-mode: multiply, normal;
}

/* ── 横向小卡（首页推荐位）── */
.plan-card--compact {
  flex-direction: row;
}

.plan-card--compact .plan-card__cover {
  width: 96px;
  flex: none;
}

.plan-card--compact .plan-card__body {
  padding: 12px 14px;
}

.plan-card--compact .plan-card__title {
  font-size: 14px;
  /* 首页空间有限，标题最多两行，超出省略 */
  display: -webkit-box;
  -webkit-line-clamp: 2;
  line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.plan-card--compact .plan-card__summary {
  -webkit-line-clamp: 2;
  line-clamp: 2;
}

.plan-card__cover {
  position: relative;
  background: var(--xy-bg-deep);
  overflow: hidden;
}

.plan-card__cover img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.plan-card__cover-tag {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 20px;
  font-weight: 700;
  color: rgba(255, 255, 255, 0.92);
  letter-spacing: 4px;
  text-shadow: 0 1px 8px rgba(0, 0, 0, 0.16);
}

.plan-card__read {
  position: absolute;
  right: 8px;
  bottom: 8px;
  padding: 2px 8px;
  border-radius: 999px;
  background: rgba(0, 0, 0, 0.42);
  color: #fff;
  font-size: 11px;
  backdrop-filter: blur(2px);
}

.plan-card__body {
  flex: 1;
  min-width: 0;
  padding: 16px 18px 18px;
  display: flex;
  flex-direction: column;
}

.plan-card__title {
  font-size: 15px;
  font-weight: 600;
  line-height: 1.5;
  color: var(--xy-text);
  margin-bottom: 8px;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.plan-card__summary {
  flex: 1;
  font-size: 12.5px;
  line-height: 1.7;
  color: var(--xy-text-muted);
  display: -webkit-box;
  -webkit-line-clamp: 3;
  line-clamp: 3;
  -webkit-box-orient: vertical;
  overflow: hidden;
  margin-bottom: 12px;
}

.plan-card__foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.plan-card__match {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  font-size: 11px;
  color: var(--xy-primary);
}

.plan-card__match--general {
  color: var(--xy-text-placeholder);
}
</style>
