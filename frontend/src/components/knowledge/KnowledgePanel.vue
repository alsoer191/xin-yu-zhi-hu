<script setup>
import { computed, ref } from 'vue'
import KnowledgeDetail from './KnowledgeDetail.vue'

/**
 * 心理科普知识推荐面板。
 *
 * 数据由服务端按两条规则算好后下发（见后端 KnowledgeMatchService）：
 *   - grade 组：**按年级筛选**出来的常见焦虑成因。年级是过滤条件，不是排序权重，
 *     所以大二的学生不会看到大一的条目。
 *   - score 组：按本次评分差异补的另一个维度。
 *
 * 本组件刻意**不做任何匹配判断**，只负责渲染与交互。理由：推荐理由（`reason`）
 * 由服务端算好一起下发，前端若再判一次，就会出现"界面说因为焦虑分高、
 * 实际是按抑郁分推的"这种两边各自看都不算错、合起来无法自查的问题。
 *
 * 详情用抽屉而不是展开卡片：这些正文是分段的长文（详解 + 三到四条方法），
 * 摊在报告页里会把整页的节奏压垮，而报告页是要被截图和打印的。
 */

const props = defineProps({
  /** KnowledgeRecommendVO：{ gradeLabel, grade:[], score:[], basis, context } */
  knowledge: { type: Object, default: null },
  /** compact = 首页（少露出一点正文）；full = 报告页 */
  variant: { type: String, default: 'full' },
})

/** 两组都为空就没必要占版面 */
const groups = computed(() =>
  [props.knowledge?.grade, props.knowledge?.score]
    .filter((g) => Array.isArray(g))
    .flat()
    .filter((g) => g.topics?.length),
)

const hasContent = computed(() => groups.value.length > 0)

/**
 * 推荐依据里的量表分数。只展示服务端真实匹配过的那些量表 ——
 * 一级初筛只有 PHQ-2/GAD-2，二级才有另外四张，没做过的量表不该出现在这里。
 */
const context = computed(() => props.knowledge?.context || [])

/**
 * 详情抽屉由 KnowledgeDetail 负责渲染，这里只记"当前点开了哪一条"。
 *
 * 早先这个抽屉是写在本组件里的，首页改用卡片排布后它需要同一套抽屉 ——
 * 于是抽成共用组件。不抽的话渐变头部那二十行样式会存在两份，
 * 改配色时漏改一处，表现只是"两个页面的详情颜色不一样"，很难定位。
 */
const activeTopic = ref(null)

function openTopic(topic) {
  activeTopic.value = topic
}

/**
 * 维度的色调。只用于列表左侧色条，不参与语义判断 ——
 * 颜色在这里是"这几条属于同一类"的视觉分组，不是风险等级。
 *
 * 与 KnowledgeCard / KnowledgeDetail 的配色是同一套语义（同维度同色），
 * 但类名前缀不同（列表用 kn__item--，卡片用 kc__cover--），所以映射表各留一份。
 */
const DIMENSION_TONE = {
  抑郁: 'depress',
  焦虑: 'anxiety',
  学业: 'study',
  人际: 'social',
  适应: 'adjust',
  就业: 'career',
  睡眠: 'sleep',
  危机: 'crisis',
}

function toneOf(dimension) {
  return DIMENSION_TONE[dimension] || 'default'
}

/** 维度分是否达到需要关注的水平，决定分数标签的样式 */
function scoreTone(item) {
  if (item.high) return 'is-high'
  if (item.elevated) return 'is-elevated'
  return ''
}
</script>

<template>
  <div v-if="hasContent" class="kn" :class="`kn--${variant}`">
    <!-- 推荐依据：把"凭什么推这些"写在最前面。推荐模块最容易被质疑的就是这一点 -->
    <p v-if="knowledge?.basis" class="kn__basis">{{ knowledge.basis }}</p>

    <div v-if="context.length" class="kn__context">
      <span class="kn__context-label">本次评分依据</span>
      <span
        v-for="item in context"
        :key="item.scaleCode"
        class="kn__score"
        :class="scoreTone(item)"
        :title="`该维度原始得分折算 ${item.percent}%${item.high ? '，已达到需要关注的水平' : item.elevated ? '，落在明显困扰区间' : ''}`"
      >
        {{ item.scaleName }} <em>{{ item.percent }}%</em>
      </span>
    </div>

    <section v-for="group in groups" :key="group.key" class="kn__group">
      <header class="kn__group-head">
        <h3 class="kn__group-title">
          <el-icon><Reading /></el-icon>{{ group.title }}
        </h3>
        <span class="kn__group-sub">{{ group.subtitle }}</span>
      </header>

      <ul class="kn__list">
        <li
          v-for="topic in group.topics"
          :key="topic.topicCode"
          class="kn__item"
          :class="`kn__item--${toneOf(topic.dimension)}`"
          @click="openTopic(topic)"
        >
          <div class="kn__item-main">
            <h4 class="kn__item-title">{{ topic.title }}</h4>
            <p class="kn__item-summary">{{ topic.summary }}</p>
            <p v-if="topic.reason" class="kn__item-reason">
              <el-icon :size="13"><Aim /></el-icon>{{ topic.reason }}
            </p>
          </div>
          <div class="kn__item-side">
            <el-tag v-if="topic.dimension" size="small" effect="plain" round>
              {{ topic.dimension }}
            </el-tag>
            <span class="kn__item-read">{{ topic.readMinutes }} 分钟</span>
            <el-icon class="kn__item-arrow"><ArrowRight /></el-icon>
          </div>
        </li>
      </ul>
    </section>

    <!-- 详情抽屉：与首页卡片共用同一个组件，配色与分节都只有一份实现 -->
    <KnowledgeDetail v-model:topic="activeTopic" />
  </div>
</template>

<style scoped>
.kn {
  display: flex;
  flex-direction: column;
  gap: var(--xy-gap);
}

.kn__basis {
  margin: 0;
  padding: 12px 14px;
  border-radius: var(--xy-radius);
  background: var(--xy-surface-2);
  border-left: 3px solid var(--xy-primary);
  color: var(--xy-text-regular);
  font-size: 13px;
  line-height: 1.75;
}

/* ── 评分依据 ────────────────────────────────────────────────────────────── */
.kn__context {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.kn__context-label {
  color: var(--xy-text-muted);
  font-size: 12px;
}

.kn__score {
  display: inline-flex;
  align-items: baseline;
  gap: 4px;
  padding: 3px 10px;
  border-radius: 999px;
  background: var(--xy-surface-2);
  border: 1px solid var(--xy-border);
  color: var(--xy-text-regular);
  font-size: 12px;
}

.kn__score em {
  font-style: normal;
  color: var(--xy-text-muted);
}

/* 达到量表阈值的分数才着色：颜色在这里是"这一维有信号"，不是装饰 */
.kn__score.is-elevated {
  border-color: var(--xy-risk-medium);
  color: var(--xy-risk-medium);
}

.kn__score.is-elevated em {
  color: var(--xy-risk-medium);
}

.kn__score.is-high {
  border-color: var(--xy-risk-high);
  color: var(--xy-risk-high);
}

.kn__score.is-high em {
  color: var(--xy-risk-high);
}

/* ── 分组 ────────────────────────────────────────────────────────────────── */
.kn__group {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.kn__group-head {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 10px;
}

.kn__group-title {
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 0;
  font-size: 15px;
  font-weight: 600;
  color: var(--xy-text);
}

.kn__group-sub {
  color: var(--xy-text-muted);
  font-size: 12px;
}

/* ── 条目 ────────────────────────────────────────────────────────────────── */
.kn__list {
  display: grid;
  gap: 10px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.kn--full .kn__list {
  grid-template-columns: repeat(auto-fill, minmax(280px, 1fr));
}

.kn__item {
  display: flex;
  justify-content: space-between;
  gap: 12px;
  padding: 14px 16px;
  border-radius: var(--xy-radius);
  border: 1px solid var(--xy-border);
  border-left: 3px solid var(--xy-border-strong);
  background: var(--xy-surface);
  cursor: pointer;
  transition: box-shadow 0.18s, transform 0.18s, border-color 0.18s;
}

.kn__item:hover {
  transform: translateY(-1px);
  box-shadow: var(--xy-shadow-sm);
  border-color: var(--xy-primary-light);
}

.kn__item--depress {
  border-left-color: #7a86b8;
}

.kn__item--anxiety {
  border-left-color: #5b8ff9;
}

.kn__item--study {
  border-left-color: #5fa88a;
}

.kn__item--social {
  border-left-color: #d99a5b;
}

.kn__item--adjust {
  border-left-color: #8e7cc3;
}

.kn__item--career {
  border-left-color: #4fa3c7;
}

.kn__item--sleep {
  border-left-color: #6f8fb5;
}

.kn__item--crisis {
  border-left-color: var(--xy-risk-high);
}

.kn__item-main {
  min-width: 0;
  flex: 1;
}

.kn__item-title {
  margin: 0 0 6px;
  font-size: 14px;
  font-weight: 600;
  line-height: 1.5;
  color: var(--xy-text);
}

.kn__item-summary {
  margin: 0;
  color: var(--xy-text-regular);
  font-size: 13px;
  line-height: 1.7;
}

.kn__item-reason {
  display: flex;
  align-items: flex-start;
  gap: 5px;
  margin: 8px 0 0;
  color: var(--xy-text-muted);
  font-size: 12px;
  line-height: 1.6;
}

.kn__item-side {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 6px;
  flex-shrink: 0;
}

.kn__item-read {
  color: var(--xy-text-placeholder);
  font-size: 12px;
}

.kn__item-arrow {
  color: var(--xy-text-placeholder);
}

</style>
