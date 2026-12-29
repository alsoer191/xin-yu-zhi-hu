<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { getAlertPage, getAlertStatistics, getCrisisPending } from '@/api/alert'
import { getCollegeDistribution, getDimensionRanking, getOverview, getRiskPie } from '@/api/stats'
import { useUserStore } from '@/stores/user'
import RiskTag from '@/components/common/RiskTag.vue'
import PieChart from '@/components/chart/PieChart.vue'
import BarChart from '@/components/chart/BarChart.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import { ALERT_STATUS, ALERT_STATUS_TEXT } from '@/utils/constants'
import { formatDate, fromNow } from '@/utils/format'

/**
 * 辅导员工作台。
 *
 * ── 版面顺序是按紧迫性排的，不是按数据量 ──
 *   1. 值班通道（危机待处理）—— 必须在打开页面的第一眼就看见
 *   2. 总量指标 —— 了解整体态势
 *   3. 图表与近期工单 —— 需要时才往下看
 *
 * 把最紧急的放在最上面，是这一页唯一重要的设计决定。反过来的常见做法
 * （先摆一排漂亮的总数卡，危机埋在下面）在真实场景里是危险的。
 *
 * 图表只放**分布**类，不放时间趋势：趋势图在数据大屏上有更完整的一屏，
 * 在工作台上挤一条小折线，既看不清也不解决问题。
 */

const router = useRouter()
const userStore = useUserStore()

const loading = ref(true)
const stat = ref(null)
const crisisList = ref([])
const overview = ref(null)
const riskPie = ref([])
const collegePie = ref([])
const dimensionRanking = ref([])

/**
 * 13 维度取前 5。
 *
 * 后端返回**全部 13 个维度**（0 人的也在）——那是为了让"这张图是不是全"能被核对。
 * 卡片高度只放得下 5 根柱子，所以这里切前 5；但**至少要 3 根**，
 * 否则测过的维度少时图会塌成两根柱子，看起来像是"只有两个问题"。
 */
const topDimensions = computed(() => {
  const filled = (dimensionRanking.value ?? []).filter((d) => Number(d.value) > 0)
  const rest = (dimensionRanking.value ?? []).filter((d) => !(Number(d.value) > 0))
  const keep = Math.max(3, Math.min(5, filled.length === 0 ? 5 : filled.length))
  return [...filled, ...rest].slice(0, keep)
})
const recent = ref([])

/**
 * 指标卡的数字滚动。
 *
 * 为什么值得写：这一页的数字是**从后端来的**，直接闪现一个"49"和
 * 看着它从 0 滚上去，后者能让辅导员确认"这是刚查出来的数"。
 * 这是信息表达，不是装饰——所以它只在首次加载时跑一次，
 * 轮询刷新时不再重放（否则每 60 秒所有数字都跳一遍，非常吵）。
 *
 * 三个必须处理的边界：
 *   - 值为 null/undefined（接口挂了）→ 保留 '—'，不要滚成 0，
 *     0 是一个会误导人的具体数字。
 *   - prefers-reduced-motion → 直接给终值，不做逐帧动画。
 *   - 组件卸载 → 取消 rAF，否则回调会写到一个已经不存在的 ref 上。
 */
const animated = ref({})

let rafId = null

function animateNumbers() {
  const targets = {
    studentTotal: overview.value?.studentTotal,
    total: stat.value?.total,
    crisis: stat.value?.crisis,
    pending: stat.value?.pending,
    closed: stat.value?.closed,
  }

  const reduce =
    typeof window !== 'undefined' &&
    window.matchMedia &&
    window.matchMedia('(prefers-reduced-motion: reduce)').matches

  if (reduce) {
    animated.value = { ...targets }
    return
  }

  const start = performance.now()
  const DURATION = 780

  const step = (now) => {
    const t = Math.min(1, (now - start) / DURATION)
    // easeOutCubic：开头快、结尾收住，比线性更像"数字落定"
    const eased = 1 - Math.pow(1 - t, 3)
    const next = {}
    for (const [key, value] of Object.entries(targets)) {
      next[key] = typeof value === 'number' ? Math.round(value * eased) : value
    }
    animated.value = next
    if (t < 1) rafId = requestAnimationFrame(step)
  }

  rafId = requestAnimationFrame(step)
}

onMounted(load)
onBeforeUnmount(() => {
  if (rafId) cancelAnimationFrame(rafId)
})

async function load() {
  loading.value = true
  try {
    // 并发拉取：这些接口彼此独立，串行会让首屏慢一倍。
    // 用 allSettled 而不是 all —— 单个接口失败不应该让整页空白。
    const [s, crisis, ov, pie, colleges, tags, page] = await Promise.allSettled([
      getAlertStatistics(),
      getCrisisPending(),
      getOverview(),
      getRiskPie(),
      getCollegeDistribution(),
      getDimensionRanking(),
      getAlertPage({ page: 1, size: 8 }),
    ])
    stat.value = s.value ?? null
    crisisList.value = crisis.value ?? []
    overview.value = ov.value ?? null
    riskPie.value = pie.value ?? []
    collegePie.value = colleges.value ?? []
    dimensionRanking.value = tags.value ?? []
    recent.value = page.value?.records ?? []
  } finally {
    loading.value = false
  }
  // 放在 finally 之后：数字必须等数据到位再开始滚，否则会先滚到一个空值上
  animateNumbers()
}

const scopeText = computed(() => {
  const { college, grade } = userStore.scope
  return [college, grade ? `${grade} 级` : '全部年级'].filter(Boolean).join(' · ')
})

function statusTagType(status) {
  if (status === ALERT_STATUS.PENDING) return 'danger'
  if (status === ALERT_STATUS.CLOSED) return 'info'
  return 'warning'
}

function goAlert(row) {
  router.push({ name: 'intervention-workbench', params: { id: row.id } })
}

function goBoard(query = {}) {
  router.push({ name: 'counselor-alerts', query })
}
</script>

<template>
  <div class="xy-page">
    <div class="dash__head">
      <div>
        <h1 class="xy-page-title">工作台</h1>
        <p class="xy-page-desc">管辖范围：{{ scopeText }}</p>
      </div>
      <div class="xy-flex xy-gap-sm">
        <el-button plain @click="router.push({ name: 'counselor-screen' })">
          <el-icon><DataAnalysis /></el-icon>数据大屏
        </el-button>
        <el-button type="primary" plain @click="goBoard()">
          查看全部预警<el-icon><ArrowRight /></el-icon>
        </el-button>
      </div>
    </div>

    <!-- ① 值班通道：最紧急的放最上面 -->
    <div class="dash__duty xy-card" :class="{ 'dash__duty--calm': crisisList.length === 0 }">
      <div class="dash__duty-head">
        <div class="dash__duty-title">
          <el-icon :size="18"><Bell /></el-icon>
          <span>值班通道</span>
          <el-tag v-if="crisisList.length" type="danger" effect="dark" size="small" round>
            {{ crisisList.length }} 条待处置
          </el-tag>
        </div>
        <span class="dash__duty-desc">危机工单需在 24 小时内完成首次接触</span>
      </div>

      <div v-if="crisisList.length" class="dash__duty-list">
        <article
          v-for="item in crisisList.slice(0, 5)"
          :key="item.id"
          class="dash__duty-item"
          @click="goAlert(item)"
        >
          <div class="dash__duty-item-main">
            <span class="dash__duty-name">{{ item.realName }}</span>
            <span class="dash__duty-meta">
              {{ item.college }} · {{ item.grade }} 级 · {{ item.className }}
            </span>
          </div>
          <div class="dash__duty-item-right">
            <span v-if="item.overdueHours" class="dash__overdue">超时 {{ item.overdueHours }}h</span>
            <span v-else>{{ fromNow(item.createTime) }}</span>
            <el-icon><ArrowRight /></el-icon>
          </div>
        </article>
      </div>

      <EmptyState
        v-else
        compact
        title="当前没有待处置的危机工单"
        description="出现危机阳性时，系统会立即推送到这里并更新顶栏角标。"
      />
    </div>

    <!-- ② 指标卡 -->
    <div class="dash__stats" data-xy-stagger>
      <div class="dash__stat">
        <span class="dash__stat-value xy-pop">{{ animated.studentTotal ?? '—' }}</span>
        <span class="dash__stat-label">管辖学生数</span>
      </div>
      <div class="dash__stat">
        <span class="dash__stat-value xy-pop">{{ animated.total ?? '—' }}</span>
        <span class="dash__stat-label">累计预警工单</span>
      </div>
      <div class="dash__stat dash__stat--crisis">
        <span class="dash__stat-value xy-pop">{{ animated.crisis ?? '—' }}</span>
        <span class="dash__stat-label">
          危机工单
          <!-- 呼吸的小红点：只在"确实还有危机工单"时出现。
               静态的红色数字会被看习惯，会动的圆点则持续提示"这件事没结束" -->
          <i v-if="animated.crisis > 0" class="dash__stat-pulse xy-pulse-dot"></i>
        </span>
      </div>
      <div class="dash__stat dash__stat--pending">
        <span class="dash__stat-value xy-pop">{{ animated.pending ?? '—' }}</span>
        <span class="dash__stat-label">待处理</span>
      </div>
      <div class="dash__stat dash__stat--closed">
        <span class="dash__stat-value xy-pop">{{ animated.closed ?? '—' }}</span>
        <span class="dash__stat-label">已结案</span>
      </div>
    </div>

    <!-- ③ 图表 -->
    <div class="dash__charts">
      <div class="xy-card">
        <div class="xy-card-title">
          风险等级分布
          <span class="xy-text-muted xy-text-sm">管辖范围内</span>
        </div>
        <PieChart :data="riskPie" risk-colors center-label="工单总数" :height="270" />
      </div>

      <div class="xy-card">
        <div class="xy-card-title">
          学院分布
          <span class="xy-text-muted xy-text-sm">预警工单数</span>
        </div>
        <PieChart :data="collegePie" center-label="学院数" :height="270" />
      </div>

      <div class="xy-card">
        <div class="xy-card-title">
          13 维度排行
          <span class="xy-text-muted xy-text-sm">每个维度偏高的人数，取前 5</span>
        </div>
        <BarChart :data="topDimensions" :height="270" unit=" 人" />
        <p class="dash__rank-note">
          统计口径：{{
            dimensionRanking.some((d) => d.value > 0)
              ? '范围内每个学生最近一次测评，13 个维度各自有多少人偏高，按人数排序'
              : '范围内还没有可统计的测评记录'
          }}
        </p>
      </div>
    </div>

    <!-- ④ 近期工单 -->
    <div class="dash__recent xy-card">
      <div class="xy-card-title">
        最近预警
        <el-button type="primary" link @click="goBoard()">全部</el-button>
      </div>

      <div class="dash__table-wrap">
        <el-table v-loading="loading" :data="recent" @row-click="goAlert">
        <el-table-column label="学生" min-width="150">
          <template #default="{ row }">
            <span class="xy-bold">{{ row.realName }}</span>
            <span class="dash__no">{{ row.studentNo }}</span>
          </template>
        </el-table-column>
        <el-table-column label="班级" min-width="170">
          <template #default="{ row }">{{ row.college }} · {{ row.className }}</template>
        </el-table-column>
        <el-table-column label="风险" width="90" align="center">
          <template #default="{ row }">
            <RiskTag :level="row.riskLevel" size="small" />
          </template>
        </el-table-column>
        <el-table-column label="状态" width="96" align="center">
          <template #default="{ row }">
            <el-tag size="small" effect="plain" :type="statusTagType(row.status)">
              {{ ALERT_STATUS_TEXT[row.status] }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="时间" width="120">
          <!-- ⚠️ 这里用绝对日期（2026-09-02），不用 fromNow。
               原来写的是 fromNow：30 天内显示"10 天前"、更早显示"2026-09-02"。
               于是**同一列里混着两种写法** —— 实测截图里有一行是"10 天前"、
               其余是"2026-09-02"，看起来像数据错了。
               而且这一列没有 tooltip 兜底，看不出"10 天前"具体是哪天。
               学生端的列表（测评记录）用的是 formatDate 绝对日期，
               两边保持一致才能对着核对同一条记录。
               上方「值班通道」仍用 fromNow —— 危机工单看"多久之前"才有意义。 -->
          <template #default="{ row }">{{ formatDate(row.createTime) }}</template>
        </el-table-column>

        <template #empty>
          <EmptyState compact title="暂无预警工单" description="学生完成测评并触发阈值后会在这里出现。" />
        </template>
      </el-table>
      </div>
    </div>
  </div>
</template>

<style scoped>
.dash__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 20px;
  flex-wrap: wrap;
}

/* ── 值班通道 ── */
.dash__duty {
  margin-bottom: 16px;
  border: 1px solid #f3c4c8;
  background: linear-gradient(120deg, #fdeaeb 0%, #fff8f8 60%, #ffffff 100%);
}

/* 没有危机工单时收回视觉权重——常驻的红色警报会让人对红色脱敏 */
.dash__duty--calm {
  border-color: var(--xy-border);
  background: var(--xy-surface);
}

.dash__duty-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 14px;
}

.dash__duty-title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 15px;
  font-weight: 600;
  color: var(--xy-text);
}

.dash__duty-title :deep(.el-icon) {
  color: var(--xy-risk-crisis);
}

.dash__duty--calm .dash__duty-title :deep(.el-icon) {
  color: var(--xy-text-placeholder);
}

.dash__duty-desc {
  font-size: 12px;
  color: var(--xy-text-muted);
}

.dash__duty-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.dash__duty-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 12px 16px;
  border-radius: var(--xy-radius);
  background: rgba(255, 255, 255, 0.86);
  border: 1px solid #f3c4c8;
  cursor: pointer;
  transition: all 0.16s ease;
}

.dash__duty-item:hover {
  border-color: var(--xy-risk-crisis);
  transform: translateX(2px);
}

.dash__duty-item-main {
  display: flex;
  align-items: baseline;
  gap: 10px;
  min-width: 0;
}

.dash__duty-name {
  font-size: 14px;
  font-weight: 600;
  color: var(--xy-text);
}

.dash__duty-meta {
  font-size: 12px;
  color: var(--xy-text-muted);
}

.dash__duty-item-right {
  display: flex;
  align-items: center;
  gap: 10px;
  flex: none;
  font-size: 12px;
  color: var(--xy-text-placeholder);
}

.dash__overdue {
  color: var(--xy-risk-crisis);
  font-weight: 600;
}

/* ── 指标卡 ── */
.dash__stats {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(150px, 1fr));
  gap: 14px;
  margin-bottom: 16px;
}

.dash__stat {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 18px 20px;
  background: var(--xy-surface);
  border-radius: var(--xy-radius);
  box-shadow: var(--xy-shadow-sm);
  border-left: 3px solid var(--xy-primary-lighter);
}

.dash__stat--crisis {
  border-left-color: var(--xy-risk-crisis);
}

.dash__stat--pending {
  border-left-color: var(--xy-risk-medium);
}

.dash__stat--closed {
  border-left-color: var(--xy-risk-low);
}

.dash__stat-value {
  font-size: 26px;
  font-weight: 700;
  line-height: 1.1;
  color: var(--xy-text);
  font-variant-numeric: tabular-nums;
}

.dash__stat--crisis .dash__stat-value {
  color: var(--xy-risk-crisis);
}

.dash__stat--pending .dash__stat-value {
  color: var(--xy-risk-medium);
}

/* 标签与"呼吸点"排在一行，所以是 inline-flex 而不是 block */
.dash__stat-label {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12.5px;
  color: var(--xy-text-muted);
}

/* 危机工单的呼吸点：6px 的小红点。
   压在标签行内，不额外占位——它是个持续状态指示，不该改变卡片高度 */
.dash__stat-pulse {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--xy-risk-crisis);
  box-shadow: 0 0 0 3px var(--xy-risk-crisis-bg);
}

/* ── 图表 ── */
.dash__charts {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(320px, 1fr));
  gap: 16px;
  margin-bottom: 16px;
}

.dash__recent :deep(.el-table__row) {
  cursor: pointer;
}

.dash__rank-note {
  margin: 4px 0 0;
  font-size: 12px;
  line-height: 1.6;
  color: var(--xy-text-muted);
}

.dash__no {
  margin-left: 6px;
  font-size: 11.5px;
  color: var(--xy-text-placeholder);
  font-variant-numeric: tabular-nums;
}

/**
 * 手机端（< 640px）。
 *
 * 这一页原来一条断点都没有：头部标题和右侧按钮并排、统计卡固定四列、
 * 「最近需要关注」那张表 5 列硬宽合计约 500px。前两条挤成两行还算能看，
 * 表格则是直接横向溢出 —— 右侧的"风险"和"最近一次"永远在屏幕外。
 */
@media (max-width: 640px) {
  .dash__head {
    flex-direction: column;
    align-items: stretch;
    gap: 12px;
    margin-bottom: 14px;
  }

  /* 2×2 而不是 4 列：一行两个数字在 375px 上还看得清，四个会变成豆腐块 */
  .dash__stats {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 10px;
  }

  .dash__table-wrap {
    margin: 0 -12px;
    padding: 0 12px;
    overflow-x: auto;
    -webkit-overflow-scrolling: touch;
  }

  .dash__table-wrap :deep(.el-table) {
    font-size: 13px;
  }

  .dash__table-wrap :deep(.el-table .cell) {
    padding: 0 6px;
  }
}
</style>
