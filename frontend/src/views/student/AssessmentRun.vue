<script setup>
import { computed, onMounted, onBeforeUnmount, ref, watch } from 'vue'
import { onBeforeRouteLeave, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { storeToRefs } from 'pinia'
import { useAssessmentStore } from '@/stores/assessment'
import { useUserStore } from '@/stores/user'
import QuestionCard from '@/components/question/QuestionCard.vue'
import QuestionProgress from '@/components/question/QuestionProgress.vue'
import CrisisBanner from '@/components/question/CrisisBanner.vue'
import { SCREEN_LEVEL } from '@/utils/constants'
import { LEVEL_MINUTES, durationText } from '@/utils/scoring'

/**
 * 答题页（三级筛查的唯一宿主）。
 *
 * ── 这个组件为什么不能拆成三个页面 ──
 * 三级筛查在业务上是三次「提交」，但在体验上必须是**一次连续作答**。
 * 拆成三个路由后：跳转时组件卸载重建，滚动位置和选中动画全丢；
 * 用户按后退键会回到已经作废的上一级；升级的过渡动效也无处安放。
 * 因此这里用 Pinia 状态机在同一个实例内完成 boot → doing → analyzing → escalating → doing。
 *
 * 唯一的例外是结果页——它需要可回看、可分享，所以是独立路由，
 * 并且用 router.replace 跳过去（不是 push），避免后退键退回答题态。
 */

const router = useRouter()
const store = useAssessmentStore()
const userStore = useUserStore()

const { phase, level, queue, index, answers, crisis, crisisReason, errorMessage, progress, invalidReason, validityCode, strategy } =
  storeToRefs(store)

const PHASE = store.PHASE

const levelText = computed(() => SCREEN_LEVEL[level.value] || '')
const isBusy = computed(() => store.busy)
const isDoing = computed(() => phase.value === PHASE.DOING)

/**
 * 本级预计用时。
 *
 * 旧版本硬编码"约 2 分钟 / 约 15 分钟 / 约 2 分钟"，和新体系的题量（60/70/80 题）
 * 完全对不上。现在统一从 scoring.js 的 LEVEL_MINUTES 取 —— 它由 LEVEL_DURATION
 * （4~14 / 5~16 / 6~18）取中位数得出，和后端判定窗口出自同一张表。
 */
const levelMinutes = computed(() => LEVEL_MINUTES[level.value] || 9)

/**
 * 本级时长窗口，如 "4~14 分钟"。
 *
 * 答题页必须把窗口摆在明面上：学生一旦因为超时被判无效，回头能对上号；
 * 只在失败之后才告诉他"这一级是 4~14 分钟"，等于事后加规矩。
 */
const levelWindow = computed(() => durationText(level.value))

/** 题量提示：一级 66 题（60 计分 + 6 效度题），让用户对进度心里有数 */
const levelCountHint = computed(() => `${queue.value.length} 题`)

/**
 * 策略说明是否值得展开。
 *
 * 服务端每次都会下发 strategy，但"标准首测卷面"这种只有两行内容的说明
 * 不值得在答题页顶部占一大块 —— 只在真的按上次结果换过题时默认展开，
 * 其余情况收成一行，点开能看。
 */
const strategyOpen = ref(false)
const hasStrategy = computed(() => !!(strategy.value && strategy.value.headline))

/**
 * 首次进入答题时，如果这轮确实做过个性化，把说明展开一次。
 *
 * 用 watch 而不是 onMounted：start() 是异步的，组件挂载时 strategy 还是 null；
 * 升级到二级/三级时也会重新下发，同样希望展开。
 */
watch(
  () => strategy.value?.personalized,
  (on) => {
    if (on) strategyOpen.value = true
  },
  { immediate: true },
)

/**
 * 升级过渡期要显示的**目标**级别。
 *
 * ⚠️ 过渡期间 `store.level` 还是**上一级**——它要等 start(nextLevel) 回来才更新，
 * 所以这里必须 +1。早先直接用 level 的结果是：明明在加载二级，
 * overlay 却写"正在为你加载一级普筛的量表"。
 * 升级永远是 1→2→3 逐级、没有跳级，这个推导成立；将来若出现跳级，
 * 把 nextLevel 落进 store 再改成读它。
 */
const escalatingLevel = computed(() => Math.min(level.value + 1, 3))

/**
 * 过渡文案：一级之后的继续**不是**"因为检出信号"——
 * 一级只做分流、不下结论，所有人都要进二级（这正是本次的需求 3）。
 * 用"提示需要进一步评估"这句会让学生误以为初筛已经查出问题了。
 */
const isAfterLevel1 = computed(() => level.value === 1)

/**
 * 本轮作废：标题按判定码给。
 *
 * 服务端 `reason` 已经写清了"具体哪一条没过 + 本级时长窗口 + 怎么重测"，
 * 所以这里只补一个**一眼能对上号**的标题，让学生的第一反应是"哦，是我用时太短"
 * 而不是"系统不让我做"。不认识的判定码退回中性标题，不显示 null。
 */
const INVALID_TITLES = {
  TOO_FAST: '这一轮用时太短了',
  TOO_SLOW: '这一轮用时超过上限',
  COMMON_SENSE: '有几道常识题答错了',
  CONSISTENCY: '有几道同源题答得一样',
  OPTION_BIAS: '选项过于集中在同一个',
}
const invalidTitle = computed(() => INVALID_TITLES[validityCode.value] || '我们没法用这一轮的结果')

/**
 * 补充说明。
 *
 * ⚠️ 只讲"为什么这条规则存在"，不复述原因（服务端已经讲过了），也不再罗列其它几种情况
 * —— 早先那句"答题节奏比正常快太多、或者连续多道题选了同一个位置"是给所有失败情况
 * 共用的，学生看到的永远是一堆和他无关的可能性，等于没说。
 */
const INVALID_HINTS = {
  TOO_FAST: '这份问卷里很多题只有细微差别，读得快就会答成同一个意思，结果反而失真。慢一点，按第一感觉答就够。',
  TOO_SLOW: '整份问卷的题目不会随停留时间变化，所以不必反复斟酌；如果中途被打断，重新完成本级就好。',
  COMMON_SENSE: '这几道题和任何心理状态都无关，只用来确认题目确实被读过，绝大多数人一眼就能答对。',
  CONSISTENCY: '同一件事换了几个角度问，答案却完全一样。慢慢读题面，不必追求"前后一致"，按每题的第一感觉答就好。',
  OPTION_BIAS: '选项代表不同程度的感受，逐题想一下"我最近是不是这样"，结果才更贴近你。',
}
const invalidHint = computed(
  () =>
    INVALID_HINTS[validityCode.value] ||
    '重测一次就好，不会影响你已有的任何记录。',
)

/** 当前题的已选分值，透传给 QuestionCard 做回显 */
const currentValue = computed(() => {
  const q = store.current
  return q ? answers.value[store.keyOf(q)] : undefined
})

const currentSerial = computed(() => index.value + 1)

// ─────────────────────────── 生命周期 ───────────────────────────

onMounted(() => {
  // 直接访问 /student/assessment/run（刷新页面、或从收藏进）时 store 是空的。
  // 这里不自动重开一次测评——那会在用户不知情的情况下清掉他刚答的内容；
  // 送回测评中心让他自己决定。
  if (queue.value.length === 0) {
    ElMessage.warning('请从测评中心开始一次新的测评')
    router.replace({ name: 'student-assessment' })
    return
  }
  window.addEventListener('keydown', onKeydown)
})

onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKeydown)
})

/** 未答完就离开要确认——60 多道题答到一半误触返回是很糟糕的体验 */
onBeforeRouteLeave(async () => {
  if (!isDoing.value) return true
  try {
    await ElMessageBox.confirm(
      `还有 ${store.total - store.answeredCount} 题未作答，现在离开将丢失本次作答进度。确定离开吗？`,
      '离开测评',
      { confirmButtonText: '离开', cancelButtonText: '继续答题', type: 'warning' },
    )
    return true
  } catch {
    return false
  }
})

// ─────────────────────────── 交互 ───────────────────────────

/** 数字键 1~4 快捷选择，连续作答时能省下大量鼠标移动 */
function onKeydown(e) {
  if (!isDoing.value) return
  // 输入框里按数字不应该触发选择
  const tag = document.activeElement?.tagName
  if (tag === 'INPUT' || tag === 'TEXTAREA') return

  if (e.key === 'ArrowLeft') {
    store.prev()
    return
  }

  const n = Number(e.key)
  if (!Number.isNaN(n) && n >= 1 && n <= 9) {
    const option = store.current?.options?.[n - 1]
    if (option) {
      e.preventDefault()
      store.answer(option.score)
    }
  }
}

function onSelect({ option }) {
  // 选项字段是 score（见 QuestionCard 的说明），不是 value
  store.answer(option.score)
}

async function onSubmit() {
  if (!store.canSubmit) {
    store.jumpToFirstUnanswered()
    ElMessage.warning('还有题目未作答，已为你定位到第一道未答题')
    return
  }

  const result = await store.submit()
  if (!result) {
    // 失败：错误提示已由拦截器弹出，store 已把 phase 退回 doing
    return
  }

  if (result.finished) {
    router.replace({
      name: 'assessment-result',
      params: { sessionId: result.sessionId },
    })
  }
  // escalate 的情况由 store 内部换题，这里不需要做任何事
}

async function onRetryLevel() {
  // 重测本级：服务端会重新下发打乱顺序的题，这里只负责把 store 拉回 doing
  await store.retryLevel()
}

async function confirmExit() {
  if (isDoing.value) {
    try {
      await ElMessageBox.confirm(
        `还有 ${store.total - store.answeredCount} 题未作答，确定要退出吗？`,
        '退出测评',
        { confirmButtonText: '退出', cancelButtonText: '继续答题', type: 'warning' },
      )
    } catch {
      return
    }
  }
  store.reset()
  router.replace({ name: 'student-assessment' })
}
</script>

<template>
  <div class="run">
    <!-- 独立顶栏：答题页不套布局，需要自带退出入口与级别标识 -->
    <header class="run__bar">
      <button type="button" class="run__exit" @click="confirmExit">
        <el-icon><ArrowLeft /></el-icon>退出
      </button>

      <div class="run__level">
        <span class="run__level-tag">{{ levelText }}</span>
        <span class="run__level-desc">
          约 {{ levelMinutes }} 分钟 · {{ levelCountHint }} · 需在 {{ levelWindow }} 内完成
        </span>
      </div>

      <div class="run__bar-right">
        <span class="run__user">{{ userStore.displayName }}</span>
      </div>
    </header>

    <main class="run__body">
      <div class="run__inner">
        <!-- 危机横幅：一旦触发就常驻在本级答题过程中 -->
        <CrisisBanner v-if="crisis" variant="banner" :reason="crisisReason" />

        <!-- ① 加载中 -->
        <div v-if="phase === PHASE.BOOT" class="run__state">
          <el-skeleton :rows="6" animated />
        </div>

        <!-- ② 出错 -->
        <div v-else-if="phase === PHASE.ERROR" class="run__state run__state--error">
          <el-icon :size="34"><WarningFilled /></el-icon>
          <p class="run__state-title">测评加载失败</p>
          <p class="run__state-desc">{{ errorMessage }}</p>
          <div class="run__state-actions">
            <el-button type="primary" @click="store.start(level)">重试</el-button>
            <el-button @click="confirmExit">返回测评中心</el-button>
          </div>
        </div>

        <!-- ③ 本级作答未被采信：这一轮作废，只重测本级（不退回上一级） -->
        <div v-else-if="phase === PHASE.INVALID" class="run__state run__state--invalid">
          <el-icon :size="34"><InfoFilled /></el-icon>
          <p class="run__state-title">{{ invalidTitle }}</p>
          <p class="run__state-desc">{{ invalidReason }}</p>
          <!-- 窗口数字只从 scoring.js 取，不在模板里手写，避免与判定口径漂移 -->
          <p class="run__state-window">
            本级要求：{{ levelText }}需在 {{ levelWindow }} 内完成，约 {{ levelMinutes }} 分钟为宜。
          </p>
          <p class="run__state-note">{{ invalidHint }}</p>
          <div class="run__state-actions">
            <el-button type="primary" @click="onRetryLevel">重新完成{{ levelText }}</el-button>
            <el-button @click="confirmExit">先离开</el-button>
          </div>
        </div>

        <!-- ④ 答题中 -->
        <template v-else-if="isDoing">
          <!--
            这一卷是怎么选出来的。
            选题是服务端的确定性算法，学生本来只能看到"66 题"这个数字；
            这一块把"为什么这轮多问了焦虑"讲明白，也顺带说明题量和分档线没变。
          -->
          <div v-if="hasStrategy" class="run__strategy">
            <button
              type="button"
              class="run__strategy-head"
              :aria-expanded="strategyOpen"
              @click="strategyOpen = !strategyOpen"
            >
              <el-icon class="run__strategy-icon"><Reading /></el-icon>
              <span class="run__strategy-title">{{ strategy.headline }}</span>
              <el-icon class="run__strategy-caret" :class="{ 'is-open': strategyOpen }">
                <ArrowRight />
              </el-icon>
            </button>
            <ul v-show="strategyOpen" class="run__strategy-list">
              <li v-for="(r, i) in strategy.reasons || []" :key="i">{{ r }}</li>
            </ul>
          </div>

          <QuestionProgress
            :queue="queue"
            :index="index"
            :answers="answers"
            :clickable="!isBusy"
            @jump="store.jump"
          />

          <div class="run__card-wrap">
            <QuestionCard
              v-if="store.current"
              :key="`${store.current.scaleId}-${store.current.questionNo}`"
              :question="store.current"
              :model-value="currentValue"
              :index-in-paper="store.current.indexInPaper"
              :paper-total="store.current.paperTotal"
              :serial="currentSerial"
              :total="store.total"
              :paper-name="store.current.paperName"
              :disabled="isBusy"
              @select="onSelect"
            />
          </div>

          <div class="run__actions">
            <el-button :disabled="index === 0 || isBusy" size="large" @click="store.prev()">
              上一题
            </el-button>

            <div class="run__actions-right">
              <!-- 未答完时提交按钮不隐藏但给出提示，避免用户找不到提交入口 -->
              <el-button
                type="primary"
                size="large"
                :loading="isBusy"
                :disabled="isBusy"
                @click="onSubmit"
              >
                {{ store.canSubmit ? '提交并生成报告' : `还有 ${store.total - store.answeredCount} 题未答` }}
              </el-button>
            </div>
          </div>

          <p class="run__hint">
            提示：可用键盘 <kbd>1</kbd>~<kbd>4</kbd> 选择选项，<kbd>←</kbd> 返回上一题
          </p>
        </template>

        <!-- ④ / ⑤ 提交与智能分析中的遮罩 -->
        <div
          v-if="phase === PHASE.SUBMITTING || phase === PHASE.ANALYZING"
          class="run__overlay"
        >
          <div class="run__overlay-card">
            <div class="run__spinner">
              <el-icon :size="30" class="is-loading"><Loading /></el-icon>
            </div>
            <p class="run__overlay-title">智能分析中…</p>
            <p class="run__overlay-desc">
              正在计算 13 个维度的得分、比对各维度的分界值，并判断是否需要进入下一级筛查
            </p>
            <el-progress
              :percentage="progress"
              :show-text="false"
              :stroke-width="4"
              color="#2e8b7a"
              class="run__overlay-bar"
            />
          </div>
        </div>

        <!-- ⑥ 升级过渡 -->
        <div v-if="phase === PHASE.ESCALATING" class="run__overlay">
          <div class="run__overlay-card run__overlay-card--escalate">
            <div class="run__escalate-icon">
              <el-icon :size="28"><Aim /></el-icon>
            </div>
            <p class="run__overlay-title">
              {{ isAfterLevel1 ? '继续完成二级筛查' : '筛查结果提示需要再聊一聊' }}
            </p>
            <p class="run__overlay-desc">
              正在为你加载 <strong>{{ SCREEN_LEVEL[escalatingLevel] }}</strong> 的题目。
              <template v-if="isAfterLevel1">
                一级只做分流、不下结论：只有出现明显的困扰信号才会进入二级，
                这样不会仅凭几十道题就得出"没问题"的结论。
              </template>
              <template v-else>
                这不是诊断结论，只是说明前一级的回答里出现了需要更仔细看看的信号，
                题库会围绕这些方向展开。
              </template>
            </p>
          </div>
        </div>
      </div>
    </main>
  </div>
</template>

<style scoped>
.run {
  min-height: 100vh;
  display: flex;
  flex-direction: column;
  background: linear-gradient(180deg, #eef4f3 0%, #f7f9f8 30%, #f9f8f5 100%);
}

.run__bar {
  flex: none;
  display: flex;
  align-items: center;
  height: 56px;
  padding: 0 20px;
  background: rgba(255, 255, 255, 0.86);
  backdrop-filter: blur(8px);
  border-bottom: 1px solid var(--xy-border);
  position: sticky;
  top: 0;
  z-index: 10;
}

.run__exit {
  display: flex;
  align-items: center;
  gap: 4px;
  border: none;
  background: transparent;
  color: var(--xy-text-muted);
  font-size: 13px;
  cursor: pointer;
  padding: 6px 10px;
  border-radius: 6px;
  transition: all 0.15s ease;
}

.run__exit:hover {
  background: var(--xy-bg-deep);
  color: var(--xy-text);
}

.run__level {
  margin: 0 auto;
  display: flex;
  align-items: baseline;
  gap: 8px;
}

.run__level-tag {
  font-size: 14px;
  font-weight: 600;
  color: var(--xy-primary-dark);
}

.run__level-desc {
  font-size: 12px;
  color: var(--xy-text-placeholder);
}

.run__user {
  font-size: 12.5px;
  color: var(--xy-text-muted);
}

.run__body {
  flex: 1;
  padding: 24px 20px 48px;
}

.run__inner {
  max-width: 680px;
  margin: 0 auto;
}

.run__card-wrap {
  margin-top: 16px;
}

.run__actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-top: 20px;
}

.run__actions-right {
  display: flex;
  gap: 8px;
}

.run__hint {
  text-align: center;
  font-size: 12px;
  color: var(--xy-text-placeholder);
  margin-top: 16px;
}

.run__hint kbd {
  display: inline-block;
  padding: 1px 5px;
  margin: 0 1px;
  border: 1px solid var(--xy-border-strong);
  border-bottom-width: 2px;
  border-radius: 4px;
  background: #fff;
  font-family: inherit;
  font-size: 11px;
  color: var(--xy-text-muted);
}

.run__state {
  background: var(--xy-surface);
  border-radius: var(--xy-radius-lg);
  padding: 28px;
  box-shadow: var(--xy-shadow-sm);
}

.run__state--error {
  text-align: center;
  color: var(--xy-risk-high);
}

.run__state-title {
  font-size: 15px;
  font-weight: 600;
  color: var(--xy-text);
  margin-top: 12px;
}

.run__state-desc {
  font-size: 13px;
  color: var(--xy-text-muted);
  margin-top: 6px;
}

/* 效度闸提示：不用红色。"违规/作弊"的红字会让学生羞耻，
   而这里想传达的是"这次数据不可用，重来一次就好" */
.run__state--invalid {
  text-align: center;
  color: var(--xy-primary);
}

.run__state-window {
  font-size: 13px;
  font-weight: 600;
  color: var(--xy-text);
  margin-top: 8px;
}

.run__state-note {
  font-size: 12px;
  line-height: 1.7;
  color: var(--xy-text-muted);
  margin-top: 10px;
  padding: 10px 14px;
  border-radius: var(--xy-radius-sm);
  background: rgba(46, 139, 122, 0.06);
  text-align: left;
}

.run__state-actions {
  margin-top: 18px;
  display: flex;
  gap: 8px;
  justify-content: center;
}

/* ── 本轮选题说明 ──
   刻意做成折叠：绝大多数人一眼扫过"这一轮按你上次的结果，重点问了焦虑、压力"
   就够了，想追"上轮多少分"的人再点开。展开态用左侧竖线而不是边框，
   免得在答题区上方再多一个盒子边框、把注意力从题目上拽走。 */
.run__strategy {
  margin-bottom: 14px;
  padding: 10px 14px;
  border-radius: var(--xy-radius-sm);
  background: rgba(46, 139, 122, 0.055);
}

.run__strategy-head {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  padding: 0;
  border: none;
  background: none;
  cursor: pointer;
  text-align: left;
  font: inherit;
}

.run__strategy-icon {
  flex: none;
  color: var(--xy-primary);
}

.run__strategy-title {
  flex: 1;
  font-size: 13px;
  font-weight: 600;
  line-height: 1.6;
  color: var(--xy-text);
}

.run__strategy-caret {
  flex: none;
  font-size: 12px;
  color: var(--xy-text-muted);
  transition: transform 0.16s ease;
}

.run__strategy-caret.is-open {
  transform: rotate(90deg);
}

.run__strategy-list {
  margin: 8px 0 0 22px;
  padding: 0;
  list-style: none;
}

.run__strategy-list li {
  position: relative;
  font-size: 12px;
  line-height: 1.75;
  color: var(--xy-text-muted);
  padding-left: 10px;
}

.run__strategy-list li::before {
  content: '';
  position: absolute;
  left: 0;
  top: 0.72em;
  width: 4px;
  height: 4px;
  border-radius: 50%;
  background: var(--xy-primary);
  opacity: 0.5;
}

/* ── 遮罩：绝对定位盖住答题区，但保留顶栏可见（用户知道自己在哪） ── */
.run__overlay {
  position: fixed;
  inset: 56px 0 0 0;
  display: flex;
  align-items: center;
  justify-content: center;
  background: rgba(244, 247, 246, 0.86);
  backdrop-filter: blur(3px);
  z-index: 20;
  animation: xy-fade-in 0.2s ease both;
}

@keyframes xy-fade-in {
  from {
    opacity: 0;
  }
  to {
    opacity: 1;
  }
}

.run__overlay-card {
  width: min(420px, 86vw);
  text-align: center;
  background: var(--xy-surface);
  border-radius: var(--xy-radius-lg);
  padding: 34px 30px;
  box-shadow: var(--xy-shadow-lg);
}

.run__overlay-card--escalate {
  border-top: 3px solid var(--xy-accent);
}

.run__spinner {
  color: var(--xy-primary);
  margin-bottom: 12px;
}

.run__escalate-icon {
  width: 52px;
  height: 52px;
  margin: 0 auto 14px;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 50%;
  background: var(--xy-accent-light);
  color: var(--xy-accent);
}

.run__overlay-title {
  font-size: 16px;
  font-weight: 600;
  color: var(--xy-text);
  margin-bottom: 8px;
}

.run__overlay-desc {
  font-size: 13px;
  line-height: 1.8;
  color: var(--xy-text-muted);
}

.run__overlay-desc strong {
  color: var(--xy-primary-dark);
}

.run__overlay-bar {
  margin-top: 18px;
}

@media (max-width: 640px) {
  .run__body {
    padding: 16px 12px 36px;
  }

  .run__hint {
    display: none;
  }
}
</style>
