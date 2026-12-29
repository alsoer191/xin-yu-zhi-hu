<script setup>
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { getEligibility } from '@/api/assessment'
import { useAssessmentStore } from '@/stores/assessment'
import { LEVEL_BANKS, LEVEL_MINUTES, LEVEL_QUESTION_COUNT, LEVEL_DURATION } from '@/utils/scoring'
import { SCREEN_LEVEL } from '@/utils/constants'

/**
 * 测评中心。
 *
 * 这一页要回答用户三个问题：「这个测评要花多久」「它会怎么决定让我答更多题」
 * 「我现在能不能测」。
 *
 * 第二点尤其重要：三级升级如果不提前说明，用户被"追加"了几十道题会感到被欺骗；
 * 提前讲清楚"一级出现明显困扰信号才进入二级、二级达高危才进三级"，
 * 升级就变成了规则的一部分，而不是意外。
 *
 * ⚠️ 13 维体系下一级**不再一律进二级**（旧版是 PHQ-2/GAD-2 恒分流），
 * 所以这里的文案必须体现"没困扰就停在二级之前"，否则学生会以为一定要答满三级。
 *
 * 第三点是复测冷却。它**提前说出来**而不是"点了再报错"：
 * 服务端的 /assessment/start 才是权威闸门（绕过这一页直接调它也会被拒），
 * 但把闸门当交互反馈用，会让学生以为是自己操作错了。
 */

const router = useRouter()
const store = useAssessmentStore()

const starting = ref(false)

/** 复测冷却：{ canRetest, nextRetestDate, remainingDays, intervalDays } */
const eligibility = ref(null)

async function loadEligibility() {
  try {
    eligibility.value = await getEligibility()
  } catch {
    // 拿不到就当作可测：前端不该因为一个状态接口失败而拦住学生
    eligibility.value = null
  }
}

/** 拿不到冷却状态时默认允许——服务端那道闸门才是权威 */
const canRetest = computed(() => eligibility.value?.canRetest !== false)
const remainingDays = computed(() => eligibility.value?.remainingDays || 0)
const nextRetestDate = computed(() => eligibility.value?.nextRetestDate || '')

/**
 * 各级时长文案。
 *
 * ⚠️ 必须同时给出"预期"和"窗口"两个数：预期是约数（取窗口中位数），
 * 窗口是硬性判定（超出即不计分）。只写"约 9 分钟"会让学生以为超了就被计时处罚，
 * 只写"4~14 分钟"又显得太松。两个都写，学生才知道自己的余量在哪。
 */
const durationOf = (level) => {
  const d = LEVEL_DURATION[level]
  return `约 ${LEVEL_MINUTES[level]} 分钟（需 ${d.min}~${d.max} 分钟内完成）`
}

const LEVEL_META = [
  {
    level: 1,
    duration: durationOf(1),
    title: '一级：全员普筛',
    desc: '覆盖 13 个维度的基础题。全体学生都从这里开始，只做"有没有值得继续问的困扰"的分流。',
    tone: 'primary',
  },
  {
    level: 2,
    duration: durationOf(2),
    title: '二级：重点筛查',
    desc: '一级任一维度达到"明显困扰"才进入。这一级才对每个维度定档，本次筛查的结论由它得出。',
    tone: 'warning',
  },
  {
    level: 3,
    duration: durationOf(3),
    title: '三级：危机评估',
    desc: '二级出现危急条目阳性，或任一维度达到"需要关注"时进入。由专业人员同步介入。',
    tone: 'danger',
  },
]

/** 三级合计 210 道计分题（另有每级 6 道、不计分的效度题） */
const totalQuestions = computed(() =>
  [1, 2, 3].reduce((sum, lv) => sum + LEVEL_QUESTION_COUNT[lv], 0),
)

const papersByLevel = computed(() =>
  LEVEL_META.map((meta) => ({
    ...meta,
    // 题包编码本身就是"L2-A 焦虑与压力"这种可读的名字，直接展示
    paperNames: LEVEL_BANKS[meta.level],
    questionCount: LEVEL_QUESTION_COUNT[meta.level],
  })),
)

onMounted(() => {
  // 从上一轮测评中途退回时把残留状态清掉——否则新开会带着旧 sessionId
  if (store.phase !== store.PHASE.IDLE) store.reset()
  loadEligibility()
})

async function start() {
  starting.value = true
  const ok = await store.start(1)
  starting.value = false

  if (ok) {
    router.push({ name: 'assessment-run' })
  } else {
    ElMessage.error(store.errorMessage || '测评启动失败，请稍后重试')
  }
}
</script>

<template>
  <div class="xy-page">
    <h1 class="xy-page-title">心理测评</h1>
    <p class="xy-page-desc">
      采用三级筛查：一级 60 道题覆盖 13 个维度，全体学生都从这里开始；
      一级出现明显困扰信号才进入二级，二级达到高危才进入三级。
      每个级别都会有 6 道不计入评分的效度题，用来确认这一轮是认真作答的。
    </p>

    <!-- 开始卡片 -->
    <div class="center__start xy-card">
      <div class="center__start-main">
        <h2>开始一次新的筛查</h2>
        <p>
          从一级开始，{{ LEVEL_QUESTION_COUNT[1] }} 道题约 {{ LEVEL_MINUTES[1] }} 分钟。
          如果一级各项都在正常范围，这次筛查就到此结束；只有出现明显困扰信号时才会继续往下问，
          完整走完三级约 {{ LEVEL_MINUTES[1] + LEVEL_MINUTES[2] + LEVEL_MINUTES[3] }} 分钟。
          每一级都有作答时长要求：一级 {{ LEVEL_DURATION[1].min }}~{{ LEVEL_DURATION[1].max }} 分钟、
          二级 {{ LEVEL_DURATION[2].min }}~{{ LEVEL_DURATION[2].max }} 分钟、
          三级 {{ LEVEL_DURATION[3].min }}~{{ LEVEL_DURATION[3].max }} 分钟，
          过快或超时这一轮不计分，只需重测本级。
          你的作答内容仅用于心理健康关怀，辅导员看到的范围按风险等级分级授权。
        </p>
        <div class="center__start-meta">
          <span><el-icon><Tickets /></el-icon>共 {{ totalQuestions }} 道题库</span>
          <span><el-icon><Clock /></el-icon>首轮约 {{ LEVEL_MINUTES[1] }} 分钟（{{ LEVEL_DURATION[1].min }}~{{ LEVEL_DURATION[1].max }} 分钟内完成）</span>
          <span><el-icon><Lock /></el-icon>分级授权 · 查看留痕</span>
        </div>
      </div>
      <!--
        冷却期内禁用并说明还要等几天（服务端 /assessment/start 才是权威闸门，
        这里只是把等待提前说出来，不做成"点了再弹错误"）。
      -->
      <div class="center__start-action">
        <el-button
          type="primary"
          size="large"
          :loading="starting"
          :disabled="!canRetest"
          @click="start"
        >
          {{ canRetest ? '开始测评' : `距下次可测评还有 ${remainingDays} 天` }}
        </el-button>
        <span v-if="!canRetest" class="center__start-note">
          {{ nextRetestDate }} 后可再次测评
        </span>
      </div>
    </div>

    <!-- 三级流程说明 -->
    <h3 class="center__section-title">筛查流程</h3>
    <div class="center__levels">
      <div
        v-for="item in papersByLevel"
        :key="item.level"
        class="center__level"
        :class="`center__level--${item.tone}`"
      >
        <div class="center__level-head">
          <span class="center__level-no">{{ item.level }}</span>
          <div>
            <h4>{{ item.title }}</h4>
            <span class="center__level-duration">
              {{ SCREEN_LEVEL[item.level] }} · {{ item.duration }}
            </span>
          </div>
        </div>

        <p class="center__level-desc">{{ item.desc }}</p>

        <ul class="center__level-papers">
          <li v-for="name in item.paperNames" :key="name">
            <el-icon :size="13"><DocumentChecked /></el-icon>{{ name }}
          </li>
        </ul>

        <div class="center__level-foot">
          共 {{ item.questionCount }} 题 + 6 道效度题
        </div>
      </div>
    </div>

  </div>
</template>

<style scoped>
.center__start {
  display: flex;
  align-items: center;
  gap: 32px;
  background: linear-gradient(120deg, #ffffff 0%, #f2f9f7 100%);
  border: 1px solid var(--xy-primary-lighter);
  margin-bottom: 28px;
}

.center__start-main {
  flex: 1;
}

.center__start-main h2 {
  font-size: 17px;
  font-weight: 600;
  color: var(--xy-text);
  margin-bottom: 8px;
}

.center__start-main p {
  font-size: 13px;
  line-height: 1.8;
  color: var(--xy-text-muted);
  max-width: 620px;
}

.center__start-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 18px;
  margin-top: 14px;
  font-size: 12px;
  color: var(--xy-text-placeholder);
}

/* 按钮与"距下次可测评还有 N 天"竖排：冷却文案较长，横排会把按钮挤歪 */
.center__start-action {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 6px;
  flex: none;
}

.center__start-note {
  font-size: 11.5px;
  color: var(--xy-text-placeholder);
}

.center__start-meta span {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

.center__section-title {
  font-size: 15px;
  font-weight: 600;
  color: var(--xy-text);
  margin-bottom: 14px;
}

.center__levels {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(260px, 1fr));
  gap: 16px;
  margin-bottom: 28px;
}

.center__level {
  background: var(--xy-surface);
  border-radius: var(--xy-radius);
  padding: 20px;
  box-shadow: var(--xy-shadow-sm);
  border-top: 3px solid var(--xy-primary);
  display: flex;
  flex-direction: column;
}

.center__level--warning {
  border-top-color: var(--xy-risk-medium);
}

.center__level--danger {
  border-top-color: var(--xy-risk-crisis);
}

.center__level-head {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 10px;
}

.center__level-no {
  flex: none;
  width: 28px;
  height: 28px;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 50%;
  background: var(--xy-primary-lighter);
  color: var(--xy-primary-dark);
  font-weight: 700;
  font-size: 13px;
}

.center__level--warning .center__level-no {
  background: var(--xy-risk-medium-bg);
  color: #9a7314;
}

.center__level--danger .center__level-no {
  background: var(--xy-risk-crisis-bg);
  color: var(--xy-risk-crisis);
}

.center__level h4 {
  font-size: 14.5px;
  font-weight: 600;
  color: var(--xy-text);
}

.center__level-duration {
  font-size: 11.5px;
  color: var(--xy-text-placeholder);
}

.center__level-desc {
  flex: 1;
  font-size: 12.5px;
  line-height: 1.75;
  color: var(--xy-text-muted);
  margin-bottom: 14px;
}

.center__level-papers {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin-bottom: 14px;
}

.center__level-papers li {
  display: flex;
  align-items: center;
  gap: 5px;
  font-size: 12.5px;
  color: var(--xy-text-regular);
}

.center__level-papers :deep(.el-icon) {
  color: var(--xy-primary-light);
}

.center__level-foot {
  padding-top: 12px;
  border-top: 1px dashed var(--xy-border);
  font-size: 12px;
  color: var(--xy-text-placeholder);
}

@media (max-width: 720px) {
  .center__start {
    flex-direction: column;
    align-items: stretch;
    gap: 18px;
  }

  .center__start-action {
    align-items: stretch;
  }
}
</style>
