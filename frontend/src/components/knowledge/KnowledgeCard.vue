<script setup>
import { computed } from 'vue'

/**
 * 知识推荐卡片。
 *
 * ── 为什么做成独立组件而不是塞在 KnowledgePanel 里 ──
 * 首页和报告页要的是**两种排布**：首页是"推荐位"（与原来的方案卡同规格的
 * 一张张卡，占满一行），报告页是"内容区"（紧凑列表 + 分组小标题）。
 * 卡片的视觉规格（渐变封面、暗纹、时长、推荐理由）是共用的，
 * 但排布与间距不同 —— 所以拆出一个只管"一张卡长什么样"的组件，
 * 由两个页面各自决定怎么摆。
 *
 * ── 内容取舍 ──
 * 卡片上只留四样东西：封面（维度 + 标题 + 时长）、一句话摘要、推荐理由、
 * 以及进入详情的动作。刻意**不放**正文段落和解决方法 ——
 * 那些是抽屉里的内容。卡片列表的任务是让人决定点不点，
 * 把所有信息都摊在列表上，结果是谁都读不完。
 */

const props = defineProps({
  topic: { type: Object, required: true },
  /** full = 首页推荐位大卡；slim = 第二组"补一个方向"的小卡 */
  variant: { type: String, default: 'full' },
})

const emit = defineEmits(['open'])

/** 维度 → 封面配色。与详情抽屉的头部配色共用同一套渐变类名 */
const TONE = {
  抑郁: 'dep',
  焦虑: 'anx',
  学业: 'study',
  人际: 'social',
  适应: 'adjust',
  就业: 'career',
  睡眠: 'sleep',
  危机: 'crisis',
}

const gradientClass = computed(() => `kc__cover--${TONE[props.topic.dimension] || 'default'}`)

/** 服务端下发的暗纹字符；缺失时用"心"兜底，不留空白 */
const glyph = computed(() => props.topic.glyph || '心')
</script>

<template>
  <article
    class="kc"
    :class="`kc--${variant}`"
    role="button"
    tabindex="0"
    @click="emit('open', topic)"
    @keydown.enter.prevent="emit('open', topic)"
    @keydown.space.prevent="emit('open', topic)"
  >
    <div class="kc__cover" :class="gradientClass" :data-glyph="glyph">
      <div class="kc__cover-top">
        <span v-if="topic.dimension" class="kc__dim">{{ topic.dimension }}</span>
        <span v-if="topic.readMinutes" class="kc__read">{{ topic.readMinutes }} 分钟</span>
      </div>
      <h3 class="kc__title">{{ topic.title }}</h3>
    </div>

    <div class="kc__body">
      <p class="kc__summary">{{ topic.summary }}</p>

      <p v-if="topic.reason" class="kc__reason">
        <el-icon :size="12"><Aim /></el-icon>
        <span>{{ topic.reason }}</span>
      </p>

      <div class="kc__foot">
        <span class="kc__cta">
          查看详解与做法
          <el-icon :size="13"><ArrowRight /></el-icon>
        </span>
      </div>
    </div>
  </article>
</template>

<style scoped>
.kc {
  position: relative;
  display: flex;
  flex-direction: column;
  height: 100%;
  background: var(--xy-surface);
  border-radius: var(--xy-radius-lg);
  border: 1px solid transparent;
  overflow: hidden;
  cursor: pointer;
  box-shadow: var(--xy-shadow-sm);
  transition:
    transform 0.22s cubic-bezier(0.22, 0.8, 0.3, 1),
    box-shadow 0.22s,
    border-color 0.22s;
}

.kc:hover {
  transform: translateY(-3px);
  box-shadow: var(--xy-shadow-lg);
  border-color: var(--xy-border);
}

.kc:focus-visible {
  outline: 2px solid var(--xy-primary-light);
  outline-offset: 2px;
}

/* ── 封面 ────────────────────────────────────────────────────────────────── */
.kc__cover {
  position: relative;
  height: 118px;
  padding: 16px 18px;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  gap: 10px;
  color: #fff;
  overflow: hidden;
}

/*
 * 右下角的汉字暗纹。
 * 它只解决一个问题：纯渐变块在小尺寸下显得空。
 * 所以刻意压到 13% 不透明度并溢出裁掉 —— 它是纹理，不是内容，不能被读出来抢标题。
 */
.kc__cover::after {
  content: attr(data-glyph);
  position: absolute;
  right: -8px;
  bottom: -34px;
  font-size: 104px;
  font-weight: 800;
  line-height: 1;
  letter-spacing: -8px;
  color: rgba(255, 255, 255, 0.13);
  pointer-events: none;
  user-select: none;
}

.kc__cover-top {
  position: relative;
  z-index: 1;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.kc__dim {
  display: inline-flex;
  align-items: center;
  padding: 3px 10px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.22);
  border: 1px solid rgba(255, 255, 255, 0.36);
  font-size: 11.5px;
  font-weight: 600;
  letter-spacing: 0.5px;
}

.kc__read {
  font-size: 11.5px;
  color: rgba(255, 255, 255, 0.86);
}

.kc__title {
  position: relative;
  z-index: 1;
  margin: 0;
  font-size: 16px;
  font-weight: 700;
  line-height: 1.45;
  text-shadow: 0 1px 10px rgba(0, 0, 0, 0.14);
  display: -webkit-box;
  -webkit-line-clamp: 2;
  line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

/* ── 正文 ────────────────────────────────────────────────────────────────── */
.kc__body {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 11px;
  padding: 14px 18px 16px;
}

.kc__summary {
  margin: 0;
  font-size: 13px;
  line-height: 1.72;
  color: var(--xy-text-regular);
  display: -webkit-box;
  -webkit-line-clamp: 3;
  line-clamp: 3;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

/*
 * 推荐理由。
 *
 * ⚠️ 必须限制行数：理由文案的长度各不相同（"就业方向"那一类明显更长），
 * 不限制的话同一行卡片里有的占一行、有的占两行，底部动作条就参差不齐。
 * 真机截图里出现过这个问题，所以这里锁死 2 行 —— 它是说明，不是正文，
 * 被截断也读得懂。
 */
.kc__reason {
  display: flex;
  align-items: flex-start;
  gap: 5px;
  margin: 0;
  padding: 7px 10px;
  border-radius: var(--xy-radius-sm);
  background: var(--xy-primary-lighter);
  color: var(--xy-primary-dark);
  font-size: 11.5px;
  line-height: 1.6;
}

.kc__reason .el-icon {
  flex: none;
  margin-top: 2px;
}

.kc__reason span {
  display: -webkit-box;
  -webkit-line-clamp: 2;
  line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

/* margin-top:auto 把动作条压到底部：同一行的卡片高度不同时，动作条仍然对齐 */
.kc__foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: auto;
  padding-top: 11px;
  border-top: 1px solid var(--xy-border);
}

.kc__cta {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 12.5px;
  font-weight: 600;
  color: var(--xy-primary);
}

/* ── slim：第二组的小卡 ──────────────────────────────────────────────────── */
.kc--slim .kc__cover {
  height: 78px;
  padding: 13px 16px;
  gap: 6px;
}

.kc--slim .kc__cover::after {
  font-size: 72px;
  bottom: -24px;
  right: -6px;
}

.kc--slim .kc__title {
  font-size: 14.5px;
  -webkit-line-clamp: 1;
  line-clamp: 1;
}

.kc--slim .kc__body {
  padding: 12px 16px 14px;
  gap: 9px;
}

.kc--slim .kc__summary {
  font-size: 12.5px;
  -webkit-line-clamp: 2;
  line-clamp: 2;
}

/* ── 维度配色 ────────────────────────────────────────────────────────────── */
.kc__cover--default {
  background: linear-gradient(135deg, #3a5f8a 0%, #6f9ac4 100%);
}
.kc__cover--dep {
  background: linear-gradient(135deg, #4a5480 0%, #7a86b8 100%);
}
.kc__cover--anx {
  background: linear-gradient(135deg, #2f5f9f 0%, #5b8ff9 100%);
}
.kc__cover--study {
  background: linear-gradient(135deg, #2f7a63 0%, #4aa896 58%, #86cfbc 100%);
}
.kc__cover--social {
  background: linear-gradient(135deg, #a9743d 0%, #d9a96b 100%);
}
.kc__cover--adjust {
  background: linear-gradient(135deg, #5f4d8e 0%, #9a8ac9 100%);
}
.kc__cover--career {
  background: linear-gradient(135deg, #2f6f9f 0%, #4fa3c7 58%, #7fd1d9 100%);
}
.kc__cover--sleep {
  background: linear-gradient(135deg, #47678f 0%, #7fa3c4 100%);
}
.kc__cover--crisis {
  background: linear-gradient(135deg, #9b3b3b 0%, #cf6b6b 100%);
}
</style>
