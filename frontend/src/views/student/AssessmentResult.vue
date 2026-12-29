<script setup>
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { getResult, getReport } from '@/api/assessment'
import RadarChart from '@/components/chart/RadarChart.vue'
import PlanCard from '@/components/plan/PlanCard.vue'
import RiskTag from '@/components/common/RiskTag.vue'
import CrisisBanner from '@/components/question/CrisisBanner.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import KnowledgePanel from '@/components/knowledge/KnowledgePanel.vue'
import {
  dimensionsOfRows,
  groupsOf,
  buildSummary,
  dimensionInsights,
  isUnfinished,
  bandsOfDimension,
  textOf,
} from '@/utils/report'
import { topicsFor } from '@/utils/faq'
import { getPlanRecommend } from '@/api/planAssistant'
import { RISK, RISK_RANK, RISK_TEXT, SCREEN_LEVEL } from '@/utils/constants'
import { formatDateTime } from '@/utils/format'

/**
 * 测评报告页。
 *
 * 这是整个流程的收口，也是唯一会被用户截图/打印的一页，所以：
 *
 * 1. **必须解释分数是怎么来的**。报告里展示每个维度的原始百分比 → 困扰度 → 分档，
 *    以及"含 N 道反向计分题"。答辩时被问"你怎么保证算对了"，这一屏就是答案。
 *
 * 2. **每个区间都要给出不同的评价**。"焦虑维度 66" 对读报告的人没有意义，
 *    "落在明显困扰区间、建议主动约一次面谈"才是。评语由 utils/report.js 按分档生成，
 *    是确定性的规则文本，不是模型写的 —— 判定口径必须可复现、可被追问到具体某一档。
 *
 * 3. **不做医学表述**。"抑郁倾向"而不是"抑郁症"，"筛查提示"而不是"诊断结果"。
 *
 * 4. **危机情况下先给渠道再给数据**。有危机标记时，CrisisBanner 放在所有图表之前。
 *
 * 5. **正向维度不能反着读**。自我效能感 92 分是资源，页面上一律用"困扰度"
 *    而不是原始百分比来描述轻重，口径见 utils/report.js 的 troublePercent。
 *
 * 6. **13 个维度要分组讲**。13 条明细一字排开没人读得下去，所以按
 *    情绪与压力 / 自我与联结 / 心理资源 / 风险与行动 四组折叠，默认只展开
 *    有困扰的分组（`worstGroups`）。
 */

const route = useRoute()
const router = useRouter()

const loading = ref(true)
const notFound = ref(false)
const result = ref(null)

/** 13 维结果：从题包行摊平而来，按固定轴序 */
const dims = computed(() => dimensionsOfRows(result.value?.paperResults))

/** 分组（空组已过滤） */
const groups = computed(() => groupsOf(dims.value))

/**
 * 默认展开哪些分组：有"明显困扰"及以上维度的组才展开。
 * 都不严重时展开第一组，避免页面一进来是五张折叠着的空白卡片。
 */
const expandedGroups = ref([])
function initExpanded() {
  const notable = groups.value
    .filter((g) => g.items.some((d) => d.level === 'MEDIUM' || d.level === 'HIGH' || d.level === 'CRISIS'))
    .map((g) => g.key)
  expandedGroups.value = notable.length ? notable : groups.value.slice(0, 1).map((g) => g.key)
}

/** 单个维度的区间清单（用于"全部区间、命中高亮"） */
function bandsFor(dimension) {
  return bandsOfDimension(dimension)
}

/** 命中哪一档：用 max 比较，和画高亮时同一个判据 */
function hitMax(d) {
  const band = bandsFor(d.dimension).find((b) => d.trouble <= b.max)
  return band ? band.max : null
}

/** 分组标题上的小标签取组内最重的一档 */
function worstOfGroup(group) {
  return group.items.reduce(
    (acc, d) => ((RISK_RANK[d.level] ?? 0) > (RISK_RANK[acc] ?? 0) ? d.level : acc),
    RISK.NONE,
  )
}

/**
 * 维度明细头部显示的那一档。
 *
 * 直接用区间名（`轻度困扰` / `明显困扰` / `需要关注`），而不是全局风险等级词
 * （`低风险` / `中风险` / `高风险`）—— 单个维度说"中风险"听起来像给这个维度下了诊断，
 * 说"明显困扰"才是筛查口径的描述。
 */
function stateText(d) {
  return d.state || RISK_TEXT[d.level] || d.level
}

const riskLevel = computed(() => result.value?.riskLevel || 'NONE')
const isCrisis = computed(() => Boolean(result.value?.crisis))

/** 真·未完成（一行计分题都没有）—— 13 维下一级阴性本身就是完整结论 */
const unfinished = computed(() => isUnfinished(result.value?.paperResults))

const summary = computed(() =>
  buildSummary(result.value?.paperResults, {
    riskLevel: riskLevel.value,
    crisis: isCrisis.value,
    level: result.value?.level,
  }),
)

const insights = computed(() =>
  dimensionInsights(result.value?.paperResults, {
    riskLevel: riskLevel.value,
    crisis: isCrisis.value,
    grade: result.value?.grade,
  }),
)

/** 报告生成时刻 */
const generatedAt = ref('')

/* ── AI 文字解读（ReportService）── */
const report = ref(null)
const reportLoading = ref(false)
const reportVisible = ref(false)

/* ── 适配方案智能体（任务5）：planCode → 推荐理由，以及开场那句话 ── */
const planReasons = ref({})
const planIntro = ref('')

async function loadReport(force = false) {
  if (reportLoading.value) return
  reportLoading.value = true
  try {
    report.value = await getReport(route.params.sessionId, force ? { force: true } : undefined)
    reportVisible.value = true
  } catch {
    // 后端 AI 不可用时 reportService 自己会退回模板报告，走到这里说明连接口都失败了
    ElMessage.warning('文字解读暂时没能生成，稍后可以再试一次')
  } finally {
    reportLoading.value = false
  }
}

const faqTopics = computed(() =>
  topicsFor(result.value?.paperResults, { riskLevel: riskLevel.value, crisis: isCrisis.value }),
)

function goFaq(topic) {
  router.push({ name: 'student-faq', query: { q: topic.id } })
}

async function load() {
  loading.value = true
  try {
    result.value = await getResult(route.params.sessionId)
    generatedAt.value = formatDateTime(new Date().toISOString())
    initExpanded()
  } catch {
    notFound.value = true
  } finally {
    loading.value = false
  }
  // 方案智能体单独一个请求：它要等模型，慢一点也不能让整页的白屏跟着等
  if (result.value) loadAgentPlans()
}

/**
 * 适配方案智能体（任务5）。
 *
 * <p>拿到结果就整块替换 `result.plans`，并记下每篇的理由；
 * 失败的路径不动 `result.plans`（那是后端 seed 结果里带的规则匹配，
 * 至少保证页面上有内容），只是没有理由可显示。
 */
async function loadAgentPlans() {
  if (unfinished.value) return
  try {
    const res = await getPlanRecommend(3)
    if (res?.items?.length) {
      const reasonMap = {}
      for (const it of res.items) {
        if (it?.plan?.planCode) reasonMap[it.plan.planCode] = it.reason || ''
      }
      planReasons.value = reasonMap
      planIntro.value = res.intro || ''
      // 保留原对象，只换列表，其它字段（如 paperResults）不受影响
      result.value = { ...result.value, plans: res.items.map((it) => it.plan) }
    }
  } catch {
    // 静默：这一块退回规则匹配结果，页面上不会出现红条
  }
}

onMounted(load)

const planVisible = ref(false)
const activePlan = ref(null)

function goPlan(plan) {
  activePlan.value = plan
  planVisible.value = true
}

const planParagraphs = computed(() =>
  (activePlan.value?.content || '').split(/\n{2,}/).filter(Boolean),
)

function goHome() {
  router.push({ name: 'student-home' })
}

function goAgain() {
  router.push({ name: 'student-assessment' })
}

/**
 * 打印 / 导出 PDF —— 直接调 `window.print()`（打印样式已写在本组件的 `@media print`
 * 与 assets/main.css 里，新窗口不会带上这些全局规则）。
 */
function printReport() {
  window.print()
}

function copyReport() {
  const lines = [
    '心语智护 · 心理筛查报告',
    `报告编号：${result.value.sessionId}`,
    `测评时间：${formatDateTime(result.value.createTime)}`,
    `筛查级别：${SCREEN_LEVEL[result.value.level] || result.value.level}`,
    `风险等级：${unfinished.value ? '未完成（没有有效计分记录）' : riskLevel.value}`,
    '',
    ...dims.value.map(
      (d) => `${d.label}：困扰度 ${d.trouble}（${stateText(d)}，原始 ${d.percent}%）`,
    ),
  ]

  if (summary.value) {
    lines.push('', '综合小结', summary.value.headline, ...summary.value.facts, '', summary.value.advice)
  }

  if (insights.value.length) {
    lines.push('', '维度联动解读')
    for (const it of insights.value) {
      lines.push(`【${it.title}】${it.text}`)
    }
  }

  const text = lines.join('\n')

  if (navigator.clipboard?.writeText) {
    navigator.clipboard.writeText(text).then(
      () => ElMessage.success('报告摘要已复制到剪贴板'),
      () => ElMessage.warning('复制失败，请手动选择文本'),
    )
  } else {
    ElMessage.warning('当前环境不支持自动复制，请手动选择文本')
  }
}
</script>

<template>
  <div class="xy-page">
    <el-skeleton v-if="loading" :rows="10" animated class="xy-card" />

    <div v-else-if="notFound" class="xy-card">
      <EmptyState
        title="找不到这份测评报告"
        description="报告链接可能已失效，或者该记录不属于当前账号。"
        action-text="返回首页"
        @action="goHome"
      />
    </div>

    <template v-else-if="result">
      <!-- ① 危机提示优先于一切数据 -->
      <CrisisBanner
        v-if="isCrisis"
        variant="block"
        :reason="result.crisisReason || '作答中检出危机相关条目阳性'"
        :dismissible="false"
        class="result__crisis"
      />

      <!-- ② 结论卡 -->
      <div
        class="result__head xy-card xy-fade-up"
        :class="unfinished ? 'result__head--pending' : `result__head--${riskLevel}`"
      >
        <div class="result__head-top">
          <div>
            <h1 class="result__title">心理筛查报告</h1>
            <p class="result__meta">
              {{ formatDateTime(result.createTime) }} ·
              {{ SCREEN_LEVEL[result.level] || `第 ${result.level} 级` }} ·
              {{ unfinished ? '本次未完成' : `主要标签「${result.mainTag || '—'}」` }}
            </p>
            <p class="result__meta">
              报告编号 {{ result.sessionId }} · 报告生成于 {{ generatedAt }}
            </p>
          </div>
          <RiskTag v-if="!unfinished" :level="riskLevel" size="large" :pulse="true" />
          <el-tag v-else type="warning" effect="plain" round size="large">本次未完成</el-tag>
        </div>

        <p class="result__conclusion">{{ summary?.headline }}</p>

        <div v-if="unfinished" class="result__pending">
          <p>
            这次没有产生有效的计分记录，所以这份报告没有风险等级、雷达图与推荐方案。
            重新完成本级别即可 —— 已经做完的更高级别不会作废。
          </p>
          <div class="result__pending-actions">
            <el-button type="primary" @click="goAgain">
              <el-icon><RefreshRight /></el-icon>回到测评中心
            </el-button>
          </div>
        </div>
      </div>

      <!-- ③ 图表：13 维雷达 + AI 文字解读 -->
      <div class="result__charts">
        <div class="xy-card">
          <div class="xy-card-title">
            13 维心理画像
            <el-tooltip
              content="每个维度都换算成 0~100 的困扰度：越高越值得留意。正向维度（自我效能感、正念/觉察、乐观性、适应）已经翻过来算，所以这张图对所有维度都是&quot;越大越需要注意&quot;。"
              placement="top"
            >
              <el-icon class="result__help"><QuestionFilled /></el-icon>
            </el-tooltip>
          </div>
          <RadarChart v-if="result.radar?.length" :data="result.radar" :height="360" />
          <p v-else class="result__empty-note">
            {{ unfinished ? '这一轮没有可用的计分数据，所以画不出画像。' : '本次没有可用于绘图的维度数据。' }}
          </p>
        </div>

        <div class="xy-card result__ai">
          <div class="xy-card-title">
            文字解读
            <span class="result__hint">规则结论不变，AI 只负责怎么讲</span>
          </div>

          <template v-if="!report">
            <p class="result__ai-intro">
              按你的 13 个维度分数，用一段更容易读懂的话把结论讲一遍——
              包括这个阶段你可能会遇到的事，以及几篇建议看看的内容。
              风险等级与分档由系统规则判定，AI 不会改动它。
            </p>
            <el-button type="primary" plain :loading="reportLoading" @click="loadReport()">
              <el-icon><MagicStick /></el-icon>生成我的解读
            </el-button>
          </template>

          <template v-else>
            <h3 class="result__ai-title">{{ report.title }}</h3>
            <p class="result__ai-state">{{ report.state }}</p>
            <div v-for="(s, i) in report.sections" :key="i" class="result__ai-section">
              <div class="result__ai-heading">{{ s.heading }}</div>
              <p>{{ s.body }}</p>
            </div>

            <div v-if="report.encounters?.length" class="result__ai-list">
              <div class="result__ai-heading">这个阶段你可能会遇到的事</div>
              <ul>
                <li v-for="(e, i) in report.encounters" :key="i">{{ e }}</li>
              </ul>
            </div>

            <div v-if="report.readings?.length" class="result__ai-list">
              <div class="result__ai-heading">建议看看</div>
              <ul>
                <li v-for="(r, i) in report.readings" :key="i">{{ r }}</li>
              </ul>
            </div>

            <p v-if="report.notice" class="result__ai-notice">{{ report.notice }}</p>
            <p class="result__ai-foot">
              生成于 {{ report.generatedAt }}
              <el-link
                v-if="report.source === 'FALLBACK'"
                type="primary"
                :underline="false"
                :disabled="reportLoading"
                @click="loadReport(true)"
              >
                重新生成
              </el-link>
            </p>
          </template>
        </div>
      </div>

      <!-- ④ 各维度明细：按四组折叠，默认只展开有困扰的组 -->
      <div class="xy-card result__detail">
        <div class="xy-card-title">
          各维度明细
          <el-tooltip
            content="原始百分比 = 该维度所有题的最终得分 ÷ 满分；困扰度对正向维度取 100 − 原始百分比。反向计分题按 (分值域上限 + 1) − 原始分 换算。"
            placement="top"
          >
            <el-icon class="result__help"><QuestionFilled /></el-icon>
          </el-tooltip>
        </div>

        <el-collapse v-model="expandedGroups" class="result__groups">
          <el-collapse-item v-for="g in groups" :key="g.key" :name="g.key">
            <template #title>
              <span class="result__group-title">{{ g.title }}</span>
              <RiskTag :level="worstOfGroup(g)" size="small" :pulse="false" />
              <span class="result__group-count">{{ g.items.length }} 个维度</span>
            </template>

            <div v-for="d in g.items" :key="d.dimension" class="result__dim">
              <div class="result__dim-head">
                <span class="result__dim-name">{{ d.label }}</span>
                <span class="result__dim-tag" :class="d.negative ? 'is-negative' : 'is-positive'">
                  {{ d.negative ? '困扰越少越好' : '越高越好' }}
                </span>
                <span class="result__dim-level">{{ stateText(d) }}</span>
              </div>

              <div class="result__dim-scores">
                <div class="result__score">
                  <span class="result__score-label">原始</span>
                  <b>{{ d.percent }}<i>%</i></b>
                </div>
                <el-icon class="result__score-arrow"><ArrowRight /></el-icon>
                <div class="result__score result__score--std">
                  <span class="result__score-label">困扰度</span>
                  <b>{{ d.trouble }}</b>
                </div>
                <div class="result__dim-bar">
                  <span class="result__dim-bar-fill" :style="{ width: `${d.trouble}%` }" />
                </div>
              </div>

              <ul class="result__paper-meta">
                <li>来自{{ SCREEN_LEVEL[d.sourceLevel] }}的 {{ d.questionCount }} 题</li>
                <li v-if="d.reverseCount > 0" class="result__paper-reverse">
                  含 {{ d.reverseCount }} 道反向计分题（已自动换算）
                </li>
                <li v-if="d.crisisHit" class="result__paper-crisis">检出危急条目阳性</li>
              </ul>

              <!-- 全部区间，命中的那一档高亮 -->
              <div class="result__paper-thresholds">
                <span
                  v-for="b in bandsFor(d.dimension)"
                  :key="b.max"
                  class="result__threshold"
                  :class="{ 'result__threshold--hit': b.max === hitMax(d) }"
                >{{ b.label }}：{{ b.name }}</span>
              </div>

              <div class="result__paper-comment">
                <span class="result__paper-band">困扰度 {{ d.trouble }} · {{ stateText(d) }}</span>
                <p>{{ textOf(d.dimension, d.level) }}</p>
              </div>
            </div>
          </el-collapse-item>
        </el-collapse>
      </div>

      <!-- ⑤ 维度联动解读 -->
      <section v-if="insights.length" class="xy-card result__insights">
        <div class="xy-card-title">
          维度联动解读
          <span class="result__hint">把几个维度放在一起看</span>
        </div>
        <div
          v-for="item in insights"
          :key="item.key"
          class="result__insight"
          :class="`result__insight--${item.tone}`"
        >
          <div class="result__insight-title">{{ item.title }}</div>
          <p>{{ item.text }}</p>
        </div>
      </section>

      <!-- ⑥ 推荐方案（由适配方案智能体在规则候选池里挑，并逐篇写理由） -->
      <h3 class="result__section-title">为你推荐的调适方案</h3>
      <p v-if="planIntro" class="result__plan-intro">{{ planIntro }}</p>
      <div v-if="result.plans?.length" class="result__plans">
        <div v-for="plan in result.plans" :key="plan.planCode" class="result__plan-item">
          <PlanCard
            :plan="plan"
            variant="full"
            @click="goPlan"
          />
          <!-- 推荐理由：这是"智能体挑的"与"规则匹配的"在页面上唯一可见的区别，
               所以必须逐篇显示，而不是汇总成一句"为你精心挑选" -->
          <p v-if="planReasons[plan.planCode]" class="result__plan-reason">
            {{ planReasons[plan.planCode] }}
          </p>
        </div>
      </div>
      <EmptyState
        v-else
        compact
        :title="unfinished ? '完成本轮筛查后才会给出推荐方案' : '本次没有匹配到专项方案'"
        :description="
          unfinished
            ? '方案按主标签匹配，没有有效计分记录时不产生标签。'
            : '保持规律作息与适度运动即可。'
        "
      />

      <!-- ⑦ 心理科普知识推荐 -->
      <template v-if="result.knowledge">
        <h3 class="result__section-title">这些困扰是什么，可以怎么想</h3>
        <KnowledgePanel :knowledge="result.knowledge" variant="full" />
      </template>

      <!-- ⑧ 综合小结 -->
      <section v-if="summary" class="xy-card result__summary">
        <div class="xy-card-title">综合小结</div>
        <p class="result__summary-headline">{{ summary.headline }}</p>
        <ul class="result__summary-facts">
          <li v-for="(fact, i) in summary.facts" :key="i">{{ fact }}</li>
        </ul>
        <p class="result__summary-advice">{{ summary.advice }}</p>
      </section>

      <!-- ⑨ 常见问题 -->
      <section class="xy-card result__faq">
        <div class="xy-card-title">
          常见问题
          <span class="result__hint">点开一条查看解答</span>
        </div>
        <div class="result__faq-topics">
          <button
            v-for="topic in faqTopics"
            :key="topic.id"
            type="button"
            class="result__faq-topic"
            @click="goFaq(topic)"
          >
            <span>{{ topic.q }}</span>
            <el-icon><ArrowRight /></el-icon>
          </button>
        </div>
        <el-link
          type="primary"
          :underline="false"
          class="result__faq-all"
          @click="router.push({ name: 'student-faq' })"
        >
          查看全部常见问题
        </el-link>
      </section>

      <!-- ⑩ 页脚 -->
      <div class="result__footer">
        <p class="result__disclaimer">
          本报告基于自评题目生成，<strong>不构成医学诊断</strong>。结果仅反映最近一段时间的主观感受，
          可能受当时状态影响。如需进一步了解，可联系学校心理健康教育中心预约面谈。
        </p>

        <div class="result__actions">
          <el-button @click="printReport">
            <el-icon><Download /></el-icon>打印 / 导出 PDF
          </el-button>
          <el-button @click="copyReport">
            <el-icon><Notebook /></el-icon>复制报告摘要
          </el-button>
          <el-button @click="goHome">返回首页</el-button>
          <el-button type="primary" @click="goAgain">再次测评</el-button>
        </div>
      </div>

      <div class="result__print-sign">
        <p>心语智护 · 心理筛查平台</p>
        <p>本报告由系统按 13 维分档规则自动生成，未经人工修改，不构成医学诊断。</p>
        <p>报告编号 {{ result.sessionId }} · 测评时间 {{ formatDateTime(result.createTime) }} · 生成时间 {{ generatedAt }}</p>
      </div>
    </template>

    <!-- 方案详情抽屉 -->
    <el-drawer v-model="planVisible" size="620px" :with-header="false">
      <div v-if="activePlan" class="plan-detail">
        <div class="plan-detail__cover" :style="{ background: activePlan.coverGradient }">
          <h2>{{ activePlan.title }}</h2>
        </div>
        <div class="plan-detail__body">
          <div class="plan-detail__meta">
            <el-tag size="small" effect="plain" round>{{ activePlan.targetProblem }}</el-tag>
            <span class="xy-text-muted xy-text-sm">阅读约 {{ activePlan.readMinutes }} 分钟</span>
          </div>
          <p
            v-for="(para, i) in planParagraphs"
            :key="i"
            class="plan-detail__para"
            :class="{ 'plan-detail__para--head': para.length < 26 && !para.endsWith('。') }"
          >
            {{ para }}
          </p>
        </div>
      </div>
    </el-drawer>
  </div>
</template>

<style scoped>
.result__crisis {
  margin-bottom: 20px;
}

.result__head {
  margin-bottom: 20px;
  border-top: 3px solid var(--xy-risk-low);
}

.result__head--MEDIUM {
  border-top-color: var(--xy-risk-medium);
}

.result__head--HIGH {
  border-top-color: var(--xy-risk-high);
}

.result__head--CRISIS {
  border-top-color: var(--xy-risk-crisis);
}

/* 未完成：用暖色而不是风险色——"还没做完"不是一种风险等级 */
.result__head--pending {
  border-top-color: var(--xy-accent);
}

.result__head-top {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 14px;
}

.result__title {
  font-size: 20px;
  font-weight: 700;
  color: var(--xy-text);
  margin-bottom: 6px;
}

.result__meta {
  font-size: 12.5px;
  color: var(--xy-text-muted);
}

.result__meta + .result__meta {
  margin-top: 3px;
  color: var(--xy-text-placeholder);
  font-variant-numeric: tabular-nums;
}

.result__conclusion {
  font-size: 13.5px;
  line-height: 1.9;
  color: var(--xy-text-regular);
  padding-top: 14px;
  border-top: 1px dashed var(--xy-border);
}

/* ── 未完成提示 ── */
.result__pending {
  margin-top: 14px;
  padding: 12px 14px;
  border-radius: var(--xy-radius);
  background: var(--xy-accent-light);
  border: 1px dashed var(--xy-accent);
}

.result__pending p {
  font-size: 12.5px;
  line-height: 1.85;
  color: var(--xy-text-regular);
}

.result__pending-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
  margin-top: 12px;
}

.result__charts {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(380px, 1fr));
  gap: 16px;
  margin-bottom: 20px;
}

.result__help {
  color: var(--xy-text-placeholder);
  cursor: help;
}

/* ── AI 文字解读 ── */
.result__ai-intro {
  font-size: 12.5px;
  line-height: 1.9;
  color: var(--xy-text-muted);
  margin-bottom: 14px;
}

.result__ai-title {
  font-size: 15px;
  font-weight: 600;
  color: var(--xy-text);
  margin-bottom: 4px;
}

.result__ai-state {
  font-size: 12.5px;
  line-height: 1.85;
  color: var(--xy-primary-dark);
  margin-bottom: 14px;
}

.result__ai-section + .result__ai-section {
  margin-top: 12px;
}

.result__ai-heading {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--xy-text);
  margin-bottom: 4px;
}

.result__ai-section p,
.result__ai-list li {
  font-size: 12.5px;
  line-height: 1.9;
  color: var(--xy-text-regular);
}

.result__ai-list {
  margin-top: 14px;
}

.result__ai-list ul {
  display: flex;
  flex-direction: column;
  gap: 5px;
  padding-left: 16px;
  list-style: disc;
}

.result__ai-notice {
  margin-top: 12px;
  padding: 8px 10px;
  border-radius: 4px;
  background: var(--xy-accent-light);
  font-size: 11.5px;
  color: var(--xy-text-muted);
}

.result__ai-foot {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-top: 14px;
  padding-top: 10px;
  border-top: 1px dashed var(--xy-border);
  font-size: 11.5px;
  color: var(--xy-text-placeholder);
}

/* ── 维度明细 ── */
.result__detail {
  margin-bottom: 20px;
}

.result__groups {
  border-top: none;
}

.result__group-title {
  font-size: 13.5px;
  font-weight: 600;
  color: var(--xy-text);
  margin-right: 10px;
}

.result__group-count {
  margin-left: 10px;
  font-size: 11.5px;
  color: var(--xy-text-placeholder);
}

.result__dim {
  padding: 14px 16px;
  border-radius: var(--xy-radius);
  background: var(--xy-surface-2);
  border: 1px solid var(--xy-border);
}

.result__dim + .result__dim {
  margin-top: 12px;
}

.result__dim-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 10px;
}

.result__dim-name {
  font-size: 14px;
  font-weight: 600;
  color: var(--xy-text);
}

/* 正向 / 负向的口径提示：这一条是"自我效能感 92 分不是问题"的保障 */
.result__dim-tag {
  padding: 1px 7px;
  border-radius: 999px;
  font-size: 11px;
}

.result__dim-tag.is-negative {
  background: var(--xy-surface);
  border: 1px solid var(--xy-border);
  color: var(--xy-text-muted);
}

.result__dim-tag.is-positive {
  background: var(--xy-primary-lighter);
  border: 1px solid var(--xy-primary-light);
  color: var(--xy-primary-dark);
}

.result__dim-level {
  margin-left: auto;
  font-size: 12.5px;
  font-weight: 600;
  color: var(--xy-text-regular);
}

.result__dim-scores {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 10px;
}

.result__score {
  display: flex;
  align-items: baseline;
  gap: 6px;
}

.result__score-label {
  font-size: 11.5px;
  color: var(--xy-text-placeholder);
}

.result__score b {
  font-size: 20px;
  font-weight: 700;
  color: var(--xy-text);
  font-variant-numeric: tabular-nums;
  line-height: 1;
}

.result__score b i {
  font-size: 12px;
  font-style: normal;
  font-weight: 500;
  margin-left: 1px;
}

.result__score--std b {
  color: var(--xy-primary);
}

.result__score-arrow {
  color: var(--xy-text-placeholder);
}

/* 困扰度进度条：一眼看出"离分界线还有多远" */
.result__dim-bar {
  flex: 1;
  min-width: 60px;
  height: 6px;
  border-radius: 999px;
  background: var(--xy-border);
  overflow: hidden;
}

.result__dim-bar-fill {
  display: block;
  height: 100%;
  border-radius: 999px;
  background: var(--xy-primary-light);
  transition: width 0.4s ease;
}

.result__paper-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  font-size: 12px;
  color: var(--xy-text-muted);
  margin-bottom: 10px;
}

.result__paper-reverse {
  color: var(--xy-accent);
}

.result__paper-crisis {
  color: var(--xy-risk-crisis);
  font-weight: 600;
}

.result__paper-thresholds {
  display: flex;
  flex-wrap: wrap;
  gap: 5px;
}

.result__threshold {
  padding: 2px 8px;
  border-radius: 4px;
  background: var(--xy-surface);
  border: 1px solid var(--xy-border);
  font-size: 11px;
  color: var(--xy-text-muted);
}

/* 命中的那一档：其余区间是"说明"，这一档才是"你的结果" */
.result__threshold--hit {
  background: var(--xy-primary-lighter);
  border-color: var(--xy-primary-light);
  color: var(--xy-primary-dark);
  font-weight: 600;
}

.result__paper-comment {
  margin-top: 12px;
  padding: 10px 12px;
  border-left: 3px solid var(--xy-primary-light);
  border-radius: 0 var(--xy-radius) var(--xy-radius) 0;
  background: var(--xy-surface);
}

.result__paper-band {
  display: inline-block;
  margin-bottom: 6px;
  font-size: 11.5px;
  font-weight: 600;
  color: var(--xy-primary-dark);
  font-variant-numeric: tabular-nums;
}

.result__paper-comment p {
  font-size: 12.5px;
  line-height: 1.85;
  color: var(--xy-text-regular);
}

/* ── 综合小结 ── */
.result__summary {
  margin-bottom: 16px;
}

.result__summary-headline {
  font-size: 13.5px;
  line-height: 1.9;
  color: var(--xy-text);
  font-weight: 600;
  margin-bottom: 10px;
}

.result__summary-facts {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-bottom: 12px;
}

.result__summary-facts li {
  position: relative;
  padding-left: 16px;
  font-size: 12.5px;
  line-height: 1.85;
  color: var(--xy-text-regular);
}

.result__summary-facts li::before {
  content: '';
  position: absolute;
  left: 2px;
  top: 9px;
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: var(--xy-primary-light);
}

.result__summary-advice {
  padding-top: 12px;
  border-top: 1px dashed var(--xy-border);
  font-size: 13px;
  line-height: 1.9;
  color: var(--xy-text-regular);
}

/* ── 常见问题 ── */
.result__faq {
  margin-bottom: 20px;
}

.result__hint {
  margin-left: 8px;
  font-size: 11.5px;
  font-weight: 400;
  color: var(--xy-text-placeholder);
}

.result__faq-topics {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 12px;
}

.result__faq-topic {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 7px 12px;
  border-radius: 999px;
  border: 1px solid var(--xy-border);
  background: var(--xy-surface-2);
  font-size: 12.5px;
  color: var(--xy-text-regular);
  cursor: pointer;
  transition: all 0.15s ease;
}

.result__faq-topic:hover {
  border-color: var(--xy-primary-light);
  background: var(--xy-primary-lighter);
  color: var(--xy-primary-dark);
}

.result__faq-topic .el-icon {
  font-size: 12px;
  color: var(--xy-text-placeholder);
}

.result__faq-topic:hover .el-icon {
  color: var(--xy-primary-dark);
}

.result__faq-all {
  font-size: 12.5px;
}

/* ── 方案 ── */
.result__section-title {
  font-size: 15px;
  font-weight: 600;
  color: var(--xy-text);
  margin-bottom: 14px;
}

.result__plans {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(280px, 1fr));
  gap: 16px;
  margin-bottom: 28px;
}

/* ── 适配方案智能体（任务5）──
   开场那句话和每篇的理由都按"人在说话"的排版走：
   正常行高、不加边框、不用告警色。 */
.result__plan-intro {
  margin: 0 0 14px;
  font-size: 14px;
  line-height: 1.8;
  color: var(--xy-text);
}

.result__plan-item {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
}

.result__plan-reason {
  margin: 0;
  padding-left: 10px;
  border-left: 2px solid var(--xy-primary-soft, #d9e7ff);
  font-size: 12.5px;
  line-height: 1.7;
  color: var(--xy-text-muted);
}

/* ── 页脚 ── */
.result__footer {
  background: var(--xy-surface);
  border-radius: var(--xy-radius);
  padding: 20px 24px;
  box-shadow: var(--xy-shadow-sm);
}

.result__disclaimer {
  font-size: 12.5px;
  line-height: 1.85;
  color: var(--xy-text-muted);
  margin-bottom: 16px;
}

.result__disclaimer strong {
  color: var(--xy-text-regular);
}

.result__actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  justify-content: flex-end;
}

/* ── 方案详情（与首页一致的抽屉形态）── */
.plan-detail__cover {
  padding: 40px 32px 32px;
  color: #fff;
}

.plan-detail__cover h2 {
  font-size: 20px;
  font-weight: 700;
  line-height: 1.5;
  text-shadow: 0 1px 10px rgba(0, 0, 0, 0.18);
}

.plan-detail__body {
  padding: 24px 32px 40px;
}

.plan-detail__meta {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 20px;
}

.plan-detail__para {
  font-size: 14px;
  line-height: 1.95;
  color: var(--xy-text-regular);
  margin-bottom: 14px;
}

.plan-detail__para--head {
  font-size: 14.5px;
  font-weight: 600;
  color: var(--xy-primary-dark);
  margin-top: 22px;
  margin-bottom: 8px;
}

/* ── 图表区的空态说明 ── */
.result__empty-note {
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 260px;
  padding: 0 16px;
  text-align: center;
  font-size: 12.5px;
  line-height: 1.9;
  color: var(--xy-text-muted);
}

/* ── 维度联动解读 ── */
.result__insights {
  margin-bottom: 28px;
}

.result__insight {
  padding: 12px 14px;
  border-left: 3px solid var(--xy-primary-light);
  border-radius: 0 var(--xy-radius) var(--xy-radius) 0;
  background: var(--xy-surface-2);
}

.result__insight + .result__insight {
  margin-top: 10px;
}

.result__insight--attention {
  border-left-color: var(--xy-risk-medium);
  background: var(--xy-risk-medium-bg);
}

.result__insight--pending {
  border-left-color: var(--xy-accent);
  background: var(--xy-accent-light);
}

.result__insight-title {
  margin-bottom: 6px;
  font-size: 13px;
  font-weight: 600;
  color: var(--xy-text);
}

.result__insight p {
  font-size: 12.5px;
  line-height: 1.85;
  color: var(--xy-text-regular);
}

/* ── 打印 / 导出 PDF ── */
.result__print-sign {
  display: none;
}

@media print {
  .result__actions,
  .result__faq,
  .result__ai {
    display: none;
  }

  .result__head,
  .result__dim,
  .result__insight,
  .result__footer {
    box-shadow: none;
  }

  .result__print-sign {
    display: block;
    margin-top: 18px;
    padding-top: 12px;
    border-top: 1px solid var(--xy-border);
    font-size: 11.5px;
    line-height: 1.8;
    color: var(--xy-text-muted);
  }

  .result__print-sign p:first-child {
    font-weight: 600;
    color: var(--xy-text-regular);
  }

  .result__dim,
  .result__insight {
    break-inside: avoid;
    page-break-inside: avoid;
  }
}

@media (max-width: 720px) {
  .result__charts {
    grid-template-columns: 1fr;
  }
}
</style>