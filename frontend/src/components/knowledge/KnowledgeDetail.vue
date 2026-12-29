<script setup>
import { computed, ref, watch } from 'vue'

/**
 * 知识条目的详情抽屉（共用组件）。
 *
 * ── 为什么单独抽出来 ──
 * 报告页用列表、首页用卡片，两种排布都要"点开看详解"。
 * 抽屉里有渐变头部、两个分节、免责声明，还带着一套自己的配色 ——
 * 抄成两份意味着改一次配色要改两处，而漏改一处只是一条内容颜色不同，
 * 在页面上看起来像是"设计不一致"，很难定位到是漏改了。
 *
 * ── 用 v-model 而不是父组件自己管状态 ──
 * 父组件只需要知道"现在要点开哪一条"。把 open/close 的时序留在组件内部，
 * 父级不必写 `visible = true; active = topic` 这种两行一组的样板。
 */

const props = defineProps({
  /** 要展开的条目；为 null 时抽屉关闭 */
  topic: { type: Object, default: null },
})

const emit = defineEmits(['update:topic'])

const visible = ref(false)

// 父组件把 topic 设成 null 时关抽屉；反之打开
watch(
  () => props.topic,
  (t) => {
    visible.value = Boolean(t)
  },
)

function close(next) {
  if (!next) emit('update:topic', null)
}

/** 维度 → 头部配色，与卡片的封面配色是同一套词表 */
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

const toneClass = computed(
  () => `kn-detail__head--${TONE[props.topic?.dimension] || 'default'}`,
)

/** 详解正文：库里用真实换行分段，这里直接按行切成段落 */
const paragraphs = computed(() =>
  (props.topic?.detail || '')
    .split('\n')
    .map((s) => s.trim())
    .filter(Boolean),
)

const solutions = computed(() => props.topic?.solutions || [])
</script>

<template>
  <el-drawer
    v-model="visible"
    size="640px"
    :with-header="false"
    @update:model-value="close"
  >
    <article v-if="topic" class="kn-detail">
      <header class="kn-detail__head" :class="toneClass" :data-glyph="topic.glyph || '心'">
        <el-tag v-if="topic.dimension" size="small" effect="dark" round class="kn-detail__tag">
          {{ topic.dimension }}
        </el-tag>
        <h2>{{ topic.title }}</h2>
        <p>{{ topic.summary }}</p>
      </header>

      <div class="kn-detail__body">
        <p v-if="topic.reason" class="kn-detail__reason">
          <el-icon :size="14"><Aim /></el-icon>
          <span>{{ topic.reason }}</span>
        </p>

        <section v-if="paragraphs.length" class="kn-detail__section">
          <h3>这是怎么回事</h3>
          <p v-for="(para, i) in paragraphs" :key="i">{{ para }}</p>
        </section>

        <section v-if="solutions.length" class="kn-detail__section">
          <h3>可以怎么做</h3>
          <ol class="kn-detail__steps">
            <li v-for="(item, i) in solutions" :key="i">{{ item }}</li>
          </ol>
        </section>

        <p class="kn-detail__disclaimer">
          以上内容为心理科普，不构成医学诊断。如果这些困扰已经持续两周以上、
          影响到睡眠、进食或日常功能，请联系学校心理健康教育中心预约一次面谈。
        </p>
      </div>
    </article>
  </el-drawer>
</template>

<style scoped>
.kn-detail__head {
  position: relative;
  overflow: hidden;
  padding: 22px 24px;
  color: #fff;
}

/* 头部也带同一个汉字暗纹，和卡片的封面呼应，点开时不至于像换了个东西 */
.kn-detail__head::after {
  content: attr(data-glyph);
  position: absolute;
  right: -12px;
  bottom: -46px;
  font-size: 150px;
  font-weight: 800;
  line-height: 1;
  color: rgba(255, 255, 255, 0.12);
  pointer-events: none;
  user-select: none;
}

.kn-detail__tag {
  position: relative;
  z-index: 1;
}

.kn-detail__head h2 {
  position: relative;
  z-index: 1;
  margin: 10px 0 8px;
  font-size: 19px;
  line-height: 1.45;
}

.kn-detail__head p {
  position: relative;
  z-index: 1;
  margin: 0;
  font-size: 13px;
  line-height: 1.7;
  opacity: 0.92;
}

.kn-detail__head--default {
  background: linear-gradient(135deg, #3a5f8a 0%, #6f9ac4 100%);
}
.kn-detail__head--dep {
  background: linear-gradient(135deg, #4a5480 0%, #7a86b8 100%);
}
.kn-detail__head--anx {
  background: linear-gradient(135deg, #2f5f9f 0%, #5b8ff9 100%);
}
.kn-detail__head--study {
  background: linear-gradient(135deg, #2f7a63 0%, #4aa896 58%, #86cfbc 100%);
}
.kn-detail__head--social {
  background: linear-gradient(135deg, #a9743d 0%, #d9a96b 100%);
}
.kn-detail__head--adjust {
  background: linear-gradient(135deg, #5f4d8e 0%, #9a8ac9 100%);
}
.kn-detail__head--career {
  background: linear-gradient(135deg, #2f6f9f 0%, #4fa3c7 58%, #7fd1d9 100%);
}
.kn-detail__head--sleep {
  background: linear-gradient(135deg, #47678f 0%, #7fa3c4 100%);
}
.kn-detail__head--crisis {
  background: linear-gradient(135deg, #9b3b3b 0%, #cf6b6b 100%);
}

.kn-detail__body {
  padding: 20px 24px 32px;
}

.kn-detail__reason {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  margin: 0 0 18px;
  padding: 10px 12px;
  border-radius: var(--xy-radius-sm);
  background: var(--xy-primary-lighter);
  color: var(--xy-primary-dark);
  font-size: 12.5px;
  line-height: 1.7;
}

.kn-detail__reason .el-icon {
  flex: none;
  margin-top: 3px;
}

.kn-detail__section {
  margin-bottom: 22px;
}

.kn-detail__section h3 {
  margin: 0 0 10px;
  padding-left: 9px;
  border-left: 3px solid var(--xy-primary);
  font-size: 14px;
  font-weight: 600;
  color: var(--xy-text);
}

.kn-detail__section p {
  margin: 0 0 10px;
  color: var(--xy-text-regular);
  font-size: 13.5px;
  line-height: 1.9;
}

.kn-detail__steps {
  display: flex;
  flex-direction: column;
  gap: 10px;
  margin: 0;
  padding-left: 20px;
}

.kn-detail__steps li {
  color: var(--xy-text-regular);
  font-size: 13.5px;
  line-height: 1.85;
}

.kn-detail__disclaimer {
  margin: 0;
  padding-top: 14px;
  border-top: 1px dashed var(--xy-border);
  color: var(--xy-text-muted);
  font-size: 12px;
  line-height: 1.75;
}
</style>
