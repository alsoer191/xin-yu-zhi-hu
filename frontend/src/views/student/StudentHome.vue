<script setup>
import { computed, inject, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { getDashboard } from '@/api/student'
import { getEligibility } from '@/api/assessment'
import { getKnowledgeLatest, getStageKnowledge, getStageKnowledgeMore } from '@/api/knowledge'
import { getRecommendPlans } from '@/api/student'
import { getPlanRecommend } from '@/api/planAssistant'
import { useUserStore } from '@/stores/user'
import RadarChart from '@/components/chart/RadarChart.vue'
import TrendChart from '@/components/chart/TrendChart.vue'
import PlanCard from '@/components/plan/PlanCard.vue'
import KnowledgeCard from '@/components/knowledge/KnowledgeCard.vue'
import KnowledgeDetail from '@/components/knowledge/KnowledgeDetail.vue'
import RiskTag from '@/components/common/RiskTag.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import { formatDate, fromNow } from '@/utils/format'
import { ELEMENT_GLOW, SEASON } from '@/components/scene/seasons'

/**
 * 学生首页。
 *
 * 一次 `getDashboard` 渲染整页，不做 4 个并行请求：
 * 首页是演示的第一眼，逐块跳变会让页面看起来"一直在加载"。
 *
 * ── 未测评时不再是一整张空状态卡 ──
 * 早先未测评的同学看到的是"四个空卡片"被一张空状态遮住，整个图表区根本不渲染。
 * 现在改成都走**同一套布局**：欢迎区 + 一张引导卡 + 正常的图表位，
 * 图表位里写「还未测试哦！」。
 * 这样做的理由：仪表盘本身是产品的一部分（它长什么样、以后会有什么），
 * 把它整个藏起来，等于让新用户看不到自己要去的方向；而留一个空壳、
 * 里面写清楚"还没测试"，既说明了当前状态，也预告了完成测评后的样子。
 */

const router = useRouter()
const userStore = useUserStore()

/*
 * 当前季节，由 StudentLayout 通过 provide 下发。
 *
 * 这里**不是**为了再拉一份数据：季节只用来决定欢迎区叠哪一层暖色辉光。
 * 用 inject 而不是 useUiStore()，是因为季节是纯视觉状态（没有接口、不需要持久化），
 * 塞进 store 会让它变成一个谁都可能写、又没人负责的孤儿字段。
 * 拿不到时回落到春天——单独渲染这个组件（比如测试里）也不会报错。
 */
const season = inject('studentSeason', ref(SEASON.SPRING))

/** 当前季节的暖色辉光。取不到就退回春天，保证 --home-glow 永远有值 */
const seasonGlow = computed(() => ELEMENT_GLOW[season.value] || ELEMENT_GLOW[SEASON.SPRING])

const loading = ref(true)
const data = ref(null)

/** 复测冷却：{ canRetest, nextRetestDate, remainingDays, intervalDays } */
const eligibility = ref(null)

/** 方案详情抽屉 */
const planVisible = ref(false)
const activePlan = ref(null)

/** 心理科普推荐（按年级 + 本次评分）。拿不到时为 null，整块不渲染 */
const knowledge = ref(null)

/** 当前展开的科普条目；null 表示抽屉关闭 */
const activeTopic = ref(null)

function openTopic(topic) {
  activeTopic.value = topic
}

/*
 * 「各阶段你可能会遇到的事」—— 年级阶段推荐（智能体）。
 *
 * 与旧的 knowledge 两份数据的区别：老接口把推荐分成 grade / score 两组下发，
 * 首页只用 grade 那一组，于是"按评分"其实没真正参与；新接口合成一个排序
 * （年级硬约束 + 评分决定组内先后），每条都带自己的 reason。
 *
 * 这里同样**不做任何匹配判断** —— 排序与理由都由服务端算好。
 */
const stage = ref(null)
const stageLoading = ref(true)

/** 首页展示的 3 条 */
const stageItems = computed(() => stage.value?.items || [])

/** 「更多」里还剩几条，用来决定那个按钮要不要出现 */
const stageMoreCount = computed(() => (stage.value?.more || []).length)

const stageBasisText = computed(() => stage.value?.basis?.[0] || '')

const stageMoreVisible = ref(false)
const stageMoreLoading = ref(false)
const stageMoreItems = ref([])

async function openMoreStage() {
  stageMoreVisible.value = true
  // 首页已经拿到 more 了，直接铺开，避免点开先白一下再填
  if (stageMoreItems.value.length) return
  stageMoreLoading.value = true
  try {
    const res = await getStageKnowledgeMore()
    stageMoreItems.value = res?.more?.length ? res.more : res?.items || []
  } catch {
    stageMoreItems.value = []
  } finally {
    stageMoreLoading.value = false
  }
}

/*
 * 旧的按年级分组数据（knowledge）保留：报告页的历史回看仍用 KnowledgeDetail，
 * 这里只是首页不再渲染它。留着是因为 assessment 页和 mock 还在用同一个 API。
 */
const primaryGroup = computed(() => knowledge.value?.grade?.[0] || null)

const primaryTopics = computed(() => primaryGroup.value?.topics || [])


const greeting = computed(() => {
  const h = new Date().getHours()
  if (h < 6) return '夜深了'
  if (h < 11) return '早上好'
  if (h < 14) return '中午好'
  if (h < 18) return '下午好'
  return '晚上好'
})

const hasAssessment = computed(() => Boolean(data.value?.hasAssessment))
const latest = computed(() => data.value?.latest || null)

/**
 * 低风险判定，与后端 PlanService.isLowRisk 保持一致（NONE / LOW）。
 *
 * <p>⚠️ 这个标记决定「配套的调适方案」那行副标题的文案：
 *    低风险时后端**不按标签匹配**，而是从年级适配的方案池里随机取 2 条
 *    （低风险学生的各维度分数都正常，deriveMainTag 给出的标签本身没多少信息量，
 *    硬按标签配对反而会把仅有的一两条专属方案推给他）。
 *    此时若还写"按主要问题标签「适应」匹配"，学生看到的三张卡片标签各不相同，
 *    会以为系统推荐错了 —— 文案必须跟着口径走。
 */
const isLowRisk = computed(
  () => latest.value?.riskLevel === 'NONE' || latest.value?.riskLevel === 'LOW',
)

/** 图表位的未测评文案。两个卡片共用同一个字面量，免得一处改了另一处漏 */
const UNTESTED_TEXT = '还未测试哦！'

/** 最新结果的风险解读文案：把"分数"翻译成"这意味着什么" */
const interpretation = computed(() => {
  if (!latest.value) return ''
  if (latest.value.crisis) {
    return '本次作答中出现了需要立即关注的信息，已同步通知你所在学院的值班辅导员。请留意接听电话，你并不需要独自面对。'
  }
  switch (latest.value.riskLevel) {
    case 'NONE':
      return '本次筛查各量表得分均在正常范围内，未见需要特别关注的信号。保持规律作息与适度运动，是维持这个状态最有效的方式。'
    case 'LOW':
      return '本次筛查提示存在轻度情绪困扰。这在高强度学习的阶段很常见，推荐阅读下方为你匹配的调适方案。'
    case 'MEDIUM':
      return '本次筛查提示情绪困扰已达中度水平，建议主动联系学校心理健康教育中心预约一次面谈，越早介入越容易缓解。'
    case 'HIGH':
      return '本次筛查提示情绪困扰较为明显，强烈建议尽快预约专业面谈。你已经完成了最重要的一步——如实作答。'
    default:
      return ''
  }
})

async function load() {
  loading.value = true
  try {
    data.value = await getDashboard()
  } catch {
    data.value = { hasAssessment: false, plans: [], trend: [], radar: [] }
  } finally {
    loading.value = false
  }
  // 未测评的人不受冷却限制（本来就没有"上次"），所以不必为此多打一次请求
  if (hasAssessment.value) loadEligibility()
  loadKnowledge()
  loadStage()
  loadAgentPlans()
}

/**
 * 适配方案智能体的推荐（任务5）。
 *
 * <p>与 `data.plans`（dashboard 里带出来的规则匹配结果）的区别：
 * 那一份是同步算出来的，页面渲染即有；这一份**要等模型**，所以单独请求、
 * 单独骨架，慢一点也不会拖住首页其他部分。
 *
 * <p>拿到后覆盖展示用的那份，理由是"学生看到的推荐应当只有一个来源"——
 * 两套结果并排出现时，学生会问"为什么这两块的推荐不一样"。
 * 智能体失败时（aiGenerated=false 也算失败的一种）保留 dashboard 那份，不置空。
 */
async function loadAgentPlans() {
  agentLoading.value = true
  try {
    const res = await getPlanRecommend(3)
    if (res) {
      agentPlans.value = { ...res, items: res.items || [] }
      if (res.items?.length) {
        // 只覆盖卡片列表，dashboard 的 plans 仍保留作为"更多"抽屉的初值
        displayPlans.value = res.items.map((it) => it.plan)
      }
    }
  } catch {
    // 智能体挂了不影响首页：displayPlans 仍退回 dashboard 的规则结果
    agentPlans.value = null
  } finally {
    agentLoading.value = false
  }
}

/** 每篇 planCode → 推荐理由，卡片下方直接展开这句话 */
const planReasons = computed(() => {
  const map = {}
  for (const it of agentPlans.value?.items || []) {
    if (it?.plan?.planCode) map[it.plan.planCode] = it.reason || ''
  }
  return map
})

/** 标题右侧那句"依据什么推的"，直接取后端 basis 的第一条 */
const agentBasisText = computed(() => agentPlans.value?.basis?.[0] || '')

/**
 * 复测冷却状态。失败时保持 null —— 前端不该因为一个状态接口失败而拦住学生，
 * 真正的闸门在服务端 /assessment/start。
 */
async function loadEligibility() {
  try {
    eligibility.value = await getEligibility()
  } catch {
    eligibility.value = null
  }
}

/**
 * 心理科普推荐。
 *
 * 刻意**不并进 getDashboard**：它是"按年级 + 本次评分"推导出来的内容，
 * 与仪表盘的聚合口径无关，混进那个大接口只会让 dashboard 的契约继续膨胀。
 * 而且它失败时不影响首页任何其他部分 —— 单独一个请求，单独一个 catch，
 * 拿不到就整块不渲染，不会让首页落到上面那个全空状态分支。
 *
 * 未测评的学生这里也会拿到结果（服务端退化成"只有年级那一组"），
 * 所以不需要像 eligibility 那样判断 hasAssessment。
 */
async function loadKnowledge() {
  try {
    knowledge.value = await getKnowledgeLatest()
  } catch {
    knowledge.value = null
  }
}

/**
 * 「各阶段」智能体推荐。
 *
 * <p>与 loadKnowledge 分两个请求而不是合并：新接口要等模型写那句开场话，
 * 老接口不等；合并的话那句"还没回来"会把整块拖成空白。
 * 失败时 stage 保持 null，模板走骨架 → 空态，不影响首页其他部分。
 */
async function loadStage() {
  stageLoading.value = true
  try {
    stage.value = await getStageKnowledge()
  } catch {
    stage.value = null
  } finally {
    stageLoading.value = false
  }
}

onMounted(load)

/** 拿不到冷却状态时默认允许——服务端那道闸门才是权威 */
const canRetest = computed(() => eligibility.value?.canRetest !== false)
const remainingDays = computed(() => eligibility.value?.remainingDays || 0)
const nextRetestDate = computed(() => eligibility.value?.nextRetestDate || '')

function goAssessment() {
  router.push({ name: 'student-assessment' })
}

function goResult() {
  router.push({ name: 'assessment-result', params: { sessionId: latest.value.sessionId } })
}

function goPlan(plan) {
  // 方案详情用抽屉展示，不单独开路由：方案是"看完就走"的内容，
  // 开路由会让用户读完还要按一次返回
  activePlan.value = plan
  planVisible.value = true
}

/* ── 更多适配方案抽屉 ──
 * 首页只放最贴切的 3 条；"更多"先让后端按同一套匹配规则给出更长的列表
 * （按标签 + 学院 + 年级加权，最多 12 条），抽屉里直接铺开。
 * 前端不自己排序：匹配口径只能有一份，否则两个页面会推出不一样的结论。
 */
const moreVisible = ref(false)
const moreLoading = ref(false)
const morePlans = ref([])
const moreError = ref('')

/* ── 适配方案智能体（任务5）──
 * agentPlans 是 /plan/recommend 的完整返回（含 intro / basis / aiGenerated / suggestions），
 * displayPlans 是"这一屏到底显示哪些卡片"。两者分开是为了让智能体失败时
 * 能干净地退回 dashboard 带来的规则结果，而不是把列表置空。
 */
const agentLoading = ref(false)
const agentPlans = ref(null)
const displayPlans = ref([])

/** 首页展示用的方案列表：智能体返回了就用它，否则用 dashboard 带出来的 */
watch(
  () => data.value?.plans,
  (v) => {
    if (!agentPlans.value?.items?.length) displayPlans.value = v || []
  },
  { immediate: true }
)


async function openMorePlans() {
  moreVisible.value = true
  if (morePlans.value.length) return
  moreLoading.value = true
  moreError.value = ''
  try {
    const tag = latest.value?.mainTag || undefined
    const list = await getRecommendPlans(tag ? { tag } : {})
    morePlans.value = Array.isArray(list) ? list : []
  } catch (err) {
    moreError.value = err?.message || '方案加载失败，稍后再试'
  } finally {
    moreLoading.value = false
  }
}

/** 方案正文按空行分段，后端存的是纯文本 */
const planParagraphs = computed(() => {
  const content = activePlan.value?.content || ''
  return content.split(/\n{2,}/).filter(Boolean)
})
</script>

<template>
  <div class="xy-page">
    <!-- 欢迎区 -->
    <div
      class="home__hero"
      :class="`home__hero--${season}`"
      :style="{ '--home-glow': seasonGlow }"
    >
      <div>
        <h1 class="home__greeting">{{ greeting }}，{{ userStore.displayName }}</h1>
        <p class="home__sub">
          {{ userStore.userInfo?.college }} · {{ userStore.userInfo?.className }}
        </p>
      </div>

      <!--
        欢迎区的小伙伴。只是一个会眨眼的圆脸——
        学生首页是"今天我的状态怎么样"的入口，进门第一眼看到一张笑着的脸，
        比看到一行冷冰冰的"最近一次筛查：MEDIUM"更容易让人愿意往下看。
        纯装饰，aria-hidden，屏幕阅读器不会念它。
      -->
      <svg
        class="home__buddy"
        viewBox="0 0 80 80"
        aria-hidden="true"
        focusable="false"
      >
        <circle class="home__buddy-face" cx="40" cy="40" r="30" />
        <circle class="home__buddy-blush" cx="24" cy="47" r="6" />
        <circle class="home__buddy-blush" cx="56" cy="47" r="6" />
        <g class="home__buddy-eyes">
          <circle class="home__buddy-eye" cx="30" cy="36" r="3.4" />
          <circle class="home__buddy-eye" cx="50" cy="36" r="3.4" />
        </g>
        <path
          class="home__buddy-smile"
          d="M30 49 Q40 58 50 49"
          fill="none"
          stroke-linecap="round"
        />
      </svg>

      <div class="home__hero-action">
        <!--
          冷却期内按钮禁用并说明还要等几天。
          刻意**不做成"点了再弹错误"**：服务端的闸门当然拦得住（那是权威），
          但让学生先点一次再被拒，是把服务端的规则当成交互反馈来用。
          提前说出来，学生就知道该什么时候回来。
        -->
        <template v-if="hasAssessment">
          <el-button type="primary" plain :disabled="!canRetest" @click="goAssessment">
            {{ canRetest ? '再次测评' : `距可复测还有 ${remainingDays} 天` }}
          </el-button>
          <span v-if="!canRetest" class="home__hero-note">
            {{ nextRetestDate }} 后可再次测评
          </span>
        </template>
        <el-button v-else type="primary" @click="goAssessment">开始首次测评</el-button>
      </div>
    </div>

    <el-skeleton v-if="loading" :rows="8" animated class="xy-card" />

    <template v-else>
      <!-- ── 未测评：引导卡（不是整页空状态，下面的图表位照常渲染）──
           入场动画交给 StudentLayout 的 data-xy-stagger 统一处理，
           这里不再各写一个 xy-fade-up：两个都会写 animation 属性，
           后加载的那个会静默覆盖前一个。 -->
      <div v-if="!hasAssessment" class="home__guide xy-card">
        <div class="home__guide-main">
          <h2 class="home__guide-title">还没有测评记录</h2>
          <p class="home__guide-text">
            花 2 分钟完成一次快速初筛，系统会据此为你生成心理状态报告与个性化调适方案。
            初筛 4 道题，之后会继续完成二级筛查，以获得更完整的评估。
          </p>
          <el-button type="primary" @click="goAssessment">开始首次测评</el-button>
        </div>

        <div class="home__empty-tips">
          <div class="home__empty-tip">
            <el-icon :size="16"><Lock /></el-icon>
            <div>
              <strong>作答内容仅用于心理关怀</strong>
              <p>辅导员只能看到你的风险等级，看不到具体答了哪一题。</p>
            </div>
          </div>
          <div class="home__empty-tip">
            <el-icon :size="16"><Clock /></el-icon>
            <div>
              <strong>每 4 个月（约一学期）可再次测评</strong>
              <p>复测间隔是为了避免刚做过的题靠记忆作答；间隔太短分数会失真，看不出真实的变化。</p>
            </div>
          </div>
        </div>
      </div>

      <!-- ── 最新结果（有记录时）── -->
      <div
        v-if="hasAssessment"
        class="home__latest xy-card"
        :class="`home__latest--${latest.riskLevel}`"
      >
        <div class="home__latest-head">
          <div>
            <span class="home__latest-label">最近一次筛查</span>
            <span class="home__latest-time">{{ fromNow(latest.createTime) }}</span>
          </div>
          <RiskTag :level="latest.riskLevel" />
        </div>

        <p class="home__latest-text">{{ interpretation }}</p>

        <div class="home__latest-foot">
          <div class="home__latest-meta">
            <span>主要问题标签：<b>{{ latest.mainTag || '—' }}</b></span>
            <span>测评时间：{{ formatDate(latest.createTime) }}</span>
          </div>
          <el-button type="primary" link @click="goResult">
            查看完整报告<el-icon><ArrowRight /></el-icon>
          </el-button>
        </div>
      </div>

      <!-- 危机提示（若有） -->
      <div v-if="hasAssessment && latest.crisis" class="home__crisis">
        <el-icon :size="18"><WarningFilled /></el-icon>
        <span>
          本次筛查已生成<strong>高危预警工单</strong>并通知你所在学院的<strong>值班辅导员</strong>，
          将在 24 小时内与你联系。如需立即求助，请拨打全国心理援助热线
          <a href="tel:12356">12356</a>。
        </span>
      </div>

      <!-- ── 图表区：未测评也照常渲染，位置里写提示 ──
           data-xy-stagger 让这两张卡前后错开 70ms 入场 -->
      <div class="home__charts" data-xy-stagger>
        <div class="xy-card">
          <div class="xy-card-title">多维筛查结果</div>
          <RadarChart v-if="data.radar?.length" :data="data.radar" :height="420" />
          <div v-else class="home__chart-empty">{{ UNTESTED_TEXT }}</div>
        </div>

        <div class="xy-card">
          <div class="xy-card-title">
            情绪变化趋势
            <span class="xy-text-muted xy-text-sm">近 12 个月</span>
          </div>
          <TrendChart v-if="data.trend?.length" :data="data.trend" :height="420" />
          <div v-else class="home__chart-empty">{{ UNTESTED_TEXT }}</div>
        </div>
      </div>

      <!-- ── 主推荐位：各阶段你可能会遇到的事（智能体按 年级 + 评分 分配）──
           这一块占据原先"推荐方案"的位置。对学生来说，"我为什么会这样、
           可以怎么想"要比"读一份干预方案"更该先看到；而方案是"要做什么"，
           属于下一步的动作，所以降级成下面的紧凑入口，没有删掉。

           与适配方案同一个套路：年级是硬约束（只出本年级 + 通用），
           评分决定组内先后与每条的理由；排序在服务端确定性完成，
           模型只负责那句开场话。 -->
      <div class="home__plans-head">
        <h3>各阶段你可能会遇到的事</h3>
        <span class="xy-text-muted xy-text-sm">
          {{ stageBasisText || '按你所在的年级，并结合最近的测评结果' }}
        </span>
      </div>

      <!-- 智能体开场的那句话：不是"系统提示"，而是这一批内容为什么挑给你的理由，
           所以用正常正文，不用灰色小字 -->
      <p v-if="stage?.intro" class="home__agent-intro">{{ stage.intro }}</p>

      <div v-if="stageItems.length" class="home__cards" data-xy-stagger>
        <div v-for="topic in stageItems" :key="topic.topicCode" class="home__stage-item">
          <KnowledgeCard :topic="topic" @open="openTopic" />
          <!-- 每条都挂一句"为什么给你看这篇" —— 与适配方案一致，
               这是"智能体分配"与"按年级硬筛"在学生眼里唯一的区别 -->
          <p v-if="topic.reason" class="home__stage-reason">{{ topic.reason }}</p>
        </div>
      </div>
      <div v-else-if="stageLoading" class="home__cards">
        <div v-for="n in 3" :key="n" class="home__topic-skeleton" />
      </div>

      <!-- 降级提示：模型没响应时不清空列表，但要让学生知道这一批是按规则挑的 -->
      <p v-if="stage && stage.aiGenerated === false" class="home__agent-fallback">
        智能助手暂时没响应，这一批是按年级和评分先挑的。
      </p>

      <div v-if="stageMoreCount > 0" class="home__more">
        <el-button text type="primary" @click="openMoreStage">
          更多
          <el-icon class="el-icon--right"><ArrowRight /></el-icon>
        </el-button>
      </div>


      <!-- ── 调适方案：降为辅助入口（compact 横向小卡，不再与主推荐争视觉重心）── -->
      <template v-if="hasAssessment">
        <div class="home__plans-head home__plans-head--minor">
          <!-- 标题统一叫「适配方案」：低风险时后端给的是通用方案池，高风险时按标签+学院+年级加权重排，
               两种来源对学生都回答同一个问题——我现在适合看什么。分成两个标题只会让人去猜差别。 -->
          <h3>适配方案</h3>
          <span class="xy-text-muted xy-text-sm">
            {{ agentBasisText || '按本次测评结果、你的学院与年级匹配' }}
          </span>
        </div>

        <!-- 智能体开场的一句话：它不是"系统提示"，而是一个具体的推荐理由，
             所以放在卡片上方、用正常正文，不用灰色小字 -->
        <p v-if="agentPlans?.intro" class="home__agent-intro">{{ agentPlans.intro }}</p>

        <!-- 智能体还在跑：先铺两张骨架，避免这一块从"有"变"没有"再变"有" -->
        <div v-if="agentLoading && !displayPlans?.length" class="home__plans">
          <div v-for="n in 3" :key="n" class="home__plan-skeleton" />
        </div>

        <div v-else-if="displayPlans?.length" class="home__plans" data-xy-stagger>
          <!-- 每张卡下面挂一句"为什么推这篇" —— 这是"智能体"与"规则匹配"在学生眼里的唯一区别 -->
          <div v-for="plan in displayPlans" :key="plan.planCode" class="home__plan-item">
            <PlanCard
              :plan="plan"
              variant="compact"
              :show-match="false"
              @click="goPlan"
            />
            <p v-if="planReasons[plan.planCode]" class="home__plan-reason">
              {{ planReasons[plan.planCode] }}
            </p>
          </div>
        </div>
        <EmptyState v-else compact title="暂无匹配的方案" />

        <!-- 降级提示：模型没响应时不清空列表，但要让学生知道这批是按规则挑的 -->
        <p v-if="agentPlans && agentPlans.aiGenerated === false" class="home__agent-fallback">
          智能助手暂时没响应，这一批是按规则先挑的。
        </p>

        <!-- 更多：首页只放最贴切的几条，剩下的在抽屉里按匹配度排开，
             抽屉里是检索出来的，不另写一套推荐逻辑 -->
        <div class="home__more">
          <el-button text type="primary" @click="openMorePlans">
            更多适配方案
            <el-icon class="el-icon--right"><ArrowRight /></el-icon>
          </el-button>
        </div>
      </template>

      <template v-else>
        <div class="home__plans-head home__plans-head--minor">
          <h3>适配方案</h3>
        </div>
        <EmptyState
          compact
          title="完成测评后为你推荐方案"
          description="方案按你的测评结果、学院与年级匹配，所以要先有测评结果。"
        />
      </template>
    </template>

    <!-- 更多「各阶段」内容：同一套排序的完整列表 -->
    <el-drawer v-model="stageMoreVisible" title="各阶段你可能会遇到的事" size="680px">
      <p class="home__more-tip">
        按你所在的年级排，同一阶段里越贴切你的越靠前。
      </p>
      <div v-loading="stageMoreLoading" class="home__more-list">
        <div v-for="topic in stageMoreItems" :key="topic.topicCode" class="home__stage-item">
          <KnowledgeCard :topic="topic" @open="openTopic" />
          <p v-if="topic.reason" class="home__stage-reason">{{ topic.reason }}</p>
        </div>
        <EmptyState
          v-if="!stageMoreLoading && !stageMoreItems.length"
          title="暂无更多内容"
          compact
        />
      </div>
    </el-drawer>

    <!-- 更多适配方案 -->
    <el-drawer v-model="moreVisible" title="适配方案" size="680px">
      <p class="home__more-tip">
        按你的测评结果、学院与年级匹配，越靠前越贴切。
      </p>
      <div v-loading="moreLoading" class="home__more-list">
        <PlanCard
          v-for="plan in morePlans"
          :key="plan.planCode"
          :plan="plan"
          @click="goPlan"
        />
        <EmptyState
          v-if="!moreLoading && !morePlans.length"
          :title="moreError || '暂无更多方案'"
          compact
        />
      </div>
    </el-drawer>

    <!-- 科普详情抽屉（与报告页共用同一个组件） -->
    <KnowledgeDetail v-model:topic="activeTopic" />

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
/* 卡片的毛玻璃样式在 StudentLayout 里统一给（见那边 .layout__stage :deep(.xy-card)），
   本页不重复定义：学生端 8 个页面各写一遍，迟早会改一处漏七处 */
.home__hero {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 22px;
  padding: 24px 28px;
  border: 1px solid rgba(255, 255, 255, 0.72);
  border-radius: var(--xy-radius-lg);
  /* --home-glow 由模板按当前季节注入：
     暖色辉光叠在**元素自身渐变**之上，于是背景从"青绿+暖沙"升级成
     "随季节变色的暖底"，而季节一换这里不用改一行 CSS */
  /* 底色整体偏暖了一档：原来压在最后的是 --xy-surface（纯白），
     等于把上面那层暖渐变又冲淡了一遍，截图里看着几乎是一片白。
     去掉纯白底、把两种暖色提到 0.75 以上，"温馨"才真的看得见 */
  background:
    radial-gradient(480px 190px at 86% 14%, var(--home-glow, rgba(232, 165, 92, 0.5)), transparent 74%),
    linear-gradient(
      120deg,
      rgba(228, 243, 233, 0.94) 0%,
      rgba(253, 238, 216, 0.86) 100%
    );
  backdrop-filter: var(--xy-card-frost-blur);
  -webkit-backdrop-filter: var(--xy-card-frost-blur);
  box-shadow: var(--xy-shadow-sm);
  position: relative;
  overflow: hidden;
}

/* 季节底差异：只调"暖的那一端"，冷的一端保持青绿——
   整块都染成暖色会和主色青绿脱节，看起来像两个产品拼在一起 */
.home__hero--spring {
  background:
    radial-gradient(480px 190px at 86% 14%, var(--home-glow), transparent 74%),
    linear-gradient(120deg, rgba(226, 244, 214, 0.95) 0%, rgba(253, 241, 219, 0.88) 100%);
}

.home__hero--autumn {
  background:
    radial-gradient(480px 190px at 86% 14%, var(--home-glow), transparent 74%),
    linear-gradient(120deg, rgba(230, 243, 238, 0.95) 0%, rgba(250, 231, 205, 0.92) 100%);
}

.home__greeting {
  font-size: 22px;
  font-weight: 700;
  color: var(--xy-text);
  margin-bottom: 4px;
}

.home__sub {
  font-size: 13px;
  color: var(--xy-text-muted);
}

/* ── 欢迎区的小伙伴 ──
   定死在右区左侧、与按钮同行居中，给按钮留出 --buddy-space 的余量。
   不用 flex 参与布局：它是装饰，一旦占位就会把按钮挤到第二行，
   而欢迎区的按钮位置是学生每天要点的地方，不能因为装饰而移动 */
.home__buddy {
  position: absolute;
  right: var(--home-buddy-space, 232px);
  top: 50%;
  width: 64px;
  height: 64px;
  margin-top: -32px;
  animation: xy-buddy-float 5.2s ease-in-out infinite;
  pointer-events: none;
}

.home__buddy-face {
  fill: #fff6e4;
  stroke: rgba(232, 165, 92, 0.5);
  stroke-width: 2;
}

.home__buddy-blush {
  fill: rgba(240, 160, 140, 0.4);
}

/* 眼皮：靠 cy 拉长成椭圆再压扁，做出"眨眼"而不是"眼睛掉下去" */
.home__buddy-eyes {
  animation: xy-buddy-blink 5.6s ease-in-out infinite;
  transform-origin: 40px 36px;
}

.home__buddy-eye {
  fill: #2c3b42;
}

.home__buddy-smile {
  stroke: #2c3b42;
  stroke-width: 2.6;
}

/* ── 空状态 ── */
/* 图标与"距可复测还有 N 天"这类说明竖排在一起，避免长按钮把标题挤窄 */
.home__hero-action {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 5px;
  flex: none;
  text-align: right;
}

/**
 * 小伙伴占位的处理：**只在有空间时才让它出现**。
 *
 * 用 media query 而不是 flex 占位，是因为宽屏下 232px 的空档看起来只是
 * 一块留白（无损），而窄屏下如果硬留空档，按钮会被挤到第二行——
 * 那才是真的破坏布局。所以：宽屏留白 + 显示小人，窄屏取消留白 + 隐藏小人。
 *
 * ⚠️ 门槛定在 900px，不要定在 1100px。
 * 这条线的依据是**侧边栏会不会占走宽度**，不是"看起来够不够宽"：
 * 常见的 1920 物理宽 + 125% 缩放，视口只有约 1000px，
 * 门槛定 1100px 等于这个装饰在绝大多数笔记本上永远不会出现——
 * 那就不是"克制"，是白做。（第一版就踩了这个坑。）
 */
@media (min-width: 900px) {
  .home__hero {
    --home-buddy-space: 232px;
  }

  /* 文字列同步让出右侧空间，否则长学院名会被小人压住 */
  .home__hero > div:first-child {
    padding-right: 96px;
  }
}

@media (max-width: 899px) {
  .home__buddy {
    display: none;
  }
}

.home__hero-note {
  font-size: 11.5px;
  color: var(--xy-text-placeholder);
}

/* ── 未测评的引导卡 ──
   它替代了原来那张遮住整个页面的空状态，所以不再是"居中一大块空"，
   而是图表区上方一张正常高度的卡片 */
.home__guide {
  padding: 22px 24px;
  margin-bottom: 16px;
}

.home__guide-title {
  font-size: 17px;
  font-weight: 700;
  color: var(--xy-text);
  margin-bottom: 6px;
}

.home__guide-text {
  font-size: 13px;
  line-height: 1.8;
  color: var(--xy-text-regular);
  margin-bottom: 14px;
  max-width: 640px;
}

/* 图表位的未测评占位：与图表同高，避免卡片高度在"测试前/后"跳变 */
.home__chart-empty {
  height: 300px;
  display: flex;
  align-items: center;
  justify-content: center;
  color: var(--xy-text-placeholder);
  font-size: 14px;
  letter-spacing: 1px;
}

.home__empty-tips {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(240px, 1fr));
  gap: 16px;
  margin-top: 8px;
  padding-top: 20px;
  border-top: 1px solid var(--xy-border);
}

.home__empty-tip {
  display: flex;
  gap: 10px;
  align-items: flex-start;
}

.home__empty-tip :deep(.el-icon) {
  flex: none;
  margin-top: 3px;
  color: var(--xy-primary);
}

.home__empty-tip strong {
  display: block;
  font-size: 13px;
  color: var(--xy-text);
  margin-bottom: 3px;
}

.home__empty-tip p {
  font-size: 12.5px;
  line-height: 1.7;
  color: var(--xy-text-muted);
}

/* ── 最新结果 ── */
.home__latest {
  margin-bottom: 16px;
  border-left: 4px solid var(--xy-risk-low);
}

.home__latest--MEDIUM {
  border-left-color: var(--xy-risk-medium);
}

.home__latest--HIGH {
  border-left-color: var(--xy-risk-high);
}

.home__latest--CRISIS {
  border-left-color: var(--xy-risk-crisis);
}

.home__latest-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 12px;
}

.home__latest-label {
  font-size: 14px;
  font-weight: 600;
  color: var(--xy-text);
}

.home__latest-time {
  margin-left: 8px;
  font-size: 12px;
  color: var(--xy-text-placeholder);
}

.home__latest-text {
  font-size: 13.5px;
  line-height: 1.85;
  color: var(--xy-text-regular);
  margin-bottom: 14px;
}

.home__latest-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding-top: 12px;
  border-top: 1px dashed var(--xy-border);
}

.home__latest-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 16px;
  font-size: 12.5px;
  color: var(--xy-text-muted);
}

.home__latest-meta b {
  color: var(--xy-primary-dark);
}

.home__crisis {
  display: flex;
  gap: 8px;
  align-items: flex-start;
  padding: 12px 16px;
  border-radius: var(--xy-radius);
  background: var(--xy-risk-crisis-bg);
  border: 1px solid #f3c4c8;
  color: #8f1220;
  font-size: 12.5px;
  line-height: 1.75;
  margin-bottom: 16px;
}

.home__crisis a {
  color: var(--xy-risk-crisis);
  font-weight: 700;
}

/* 雷达图有 13 根轴，300px 高时半径会被压到 60 上下、标签糊成一团；
   两张图各占一半宽度，420px 高正好让半径撑到 130+。 */
.home__charts {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(360px, 1fr));
  gap: 16px;
  margin-bottom: 28px;
}

.home__more {
  display: flex;
  justify-content: flex-end;
  margin: -6px 0 4px;
}

.home__more-tip {
  margin: 0 0 14px;
  font-size: 13px;
  color: var(--xy-text-muted);
}

.home__more-list {
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-height: 120px;
}
.home__plans-head {
  display: flex;
  align-items: baseline;
  gap: 10px;
  margin-bottom: 14px;
}

.home__plans-head h3 {
  font-size: 15px;
  font-weight: 600;
  color: var(--xy-text);
}

.home__plans {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(280px, 1fr));
  gap: 16px;
}

/* ── 适配方案智能体（任务5）──────────────────────────────────────────────
   三块东西：开场那句 intro、每张卡下面的 reason、降级提示。
   共同原则：都用"说人话"的排版（正常字号、行高放松），
   不要做成系统提示条 —— 它本来就是一个人对另一个人说的话。
   ────────────────────────────────────────────────────────────────────── */
.home__agent-intro {
  margin: 0 0 12px;
  font-size: 14px;
  line-height: 1.8;
  color: var(--xy-text);
}

.home__plan-item {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
}

/* 推荐理由压在卡下方，左边一道细竖线做"引用"的视觉，
   而不是做成灰色小字的脚注 —— 它是这一块最该被读到的东西 */
.home__plan-reason {
  margin: 0;
  padding-left: 10px;
  border-left: 2px solid var(--xy-primary-soft, #d9e7ff);
  font-size: 12.5px;
  line-height: 1.7;
  color: var(--xy-text-muted);
}

/*
 * 「各阶段」的条目：卡片 + 下面一句理由。
 * 理由用与适配方案相同的"左边一条细线"样式，学生在两处看到的是同一种东西，
 * 不用再学一套视觉语言。
 */
.home__stage-item {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
}

.home__stage-reason {
  margin: 0;
  padding-left: 10px;
  border-left: 2px solid var(--xy-primary-soft, #d9e7ff);
  font-size: 12.5px;
  line-height: 1.7;
  color: var(--xy-text-muted);
}

/* 「各阶段」还在跑时的占位：高度对齐 KnowledgeCard，避免整块往下跳 */
.home__topic-skeleton {
  height: 168px;
  border-radius: var(--xy-radius, 12px);
  background: linear-gradient(
    90deg,
    rgba(0, 0, 0, 0.04) 25%,
    rgba(0, 0, 0, 0.07) 37%,
    rgba(0, 0, 0, 0.04) 63%
  );
  background-size: 400% 100%;
  animation: home-skeleton 1.4s ease infinite;
}

.home__agent-fallback {
  margin: 10px 0 0;
  font-size: 12px;
  color: var(--xy-text-muted);
}

/* 智能体还在跑时的占位：高度对齐 PlanCard 的 compact 高度，避免整块往下跳 */
.home__plan-skeleton {
  height: 118px;
  border-radius: var(--xy-radius, 12px);
  background: linear-gradient(
    90deg,
    rgba(0, 0, 0, 0.04) 25%,
    rgba(0, 0, 0, 0.07) 37%,
    rgba(0, 0, 0, 0.04) 63%
  );
  background-size: 400% 100%;
  animation: home-skeleton 1.4s ease infinite;
}

@keyframes home-skeleton {
  0% {
    background-position: 100% 50%;
  }
  100% {
    background-position: 0 50%;
  }
}

/* ── 主推荐位：科普卡片 ──────────────────────────────────────────────────
   三列固定，不用 auto-fit：8 条年级成因里挑出来的就是 3 条，
   让浏览器去算列数只会在窄屏上变成 2 列 + 1 条孤零零的卡。
   ────────────────────────────────────────────────────────────────────── */
.home__cards {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 18px;
  align-items: stretch;
}

@media (max-width: 1100px) {
  .home__cards {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 760px) {
  .home__cards {
    grid-template-columns: minmax(0, 1fr);
  }
}
/*
 * 辅助区块的小标题（第二组 + 调适方案）。
 * 降字号而不是降颜色：这两块的标题也要能被找到，
 * 只是不该和主推荐位的标题一样重。
 */
.home__plans-head--minor {
  margin-top: 28px;
}

.home__plans-head--minor h3 {
  font-size: 14px;
  color: var(--xy-text-regular);
}

/* ── 方案详情 ── */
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

/* 小标题：方案正文里"一、二、三"这类短行单独成段，给它们视觉区分 */
.plan-detail__para--head {
  font-size: 14.5px;
  font-weight: 600;
  color: var(--xy-primary-dark);
  margin-top: 22px;
  margin-bottom: 8px;
}

/* ── 小伙伴动画 ──
   写在 scoped 里是安全的：这两个动画只挂在 .home__buddy / .home__buddy-eyes 上，
   它们都是本模板里的普通元素、类名会被 scoped 一起编译成带 data-v 的形式，
   值和引用两边同名，能对上。
   （SeasonScene 里的粒子是 JS 拼字符串写内联 animation，那种才必须放全局。） */
@keyframes xy-buddy-float {
  0%,
  100% {
    transform: translateY(0);
  }
  50% {
    transform: translateY(-7px);
  }
}

@keyframes xy-buddy-blink {
  0%,
  92%,
  100% {
    transform: scaleY(1);
  }
  94%,
  96% {
    transform: scaleY(0.12);
  }
}

/**
 * 打印：毛玻璃在纸上是"一片浅灰"。
 * 这里只做一件事——把卡片的半透明底换成实色。
 * 其余（去阴影、去边框、放开 100vh 壳）都由 main.css 的全局打印规则负责，
 * 重复声明会在以后调整打印样式时留下两个互相矛盾的来源。
 */
@media print {
  .xy-page :deep(.xy-card) {
    background: #fff;
    border-color: var(--xy-border);
  }

  .home__buddy {
    display: none;
  }
}
</style>
