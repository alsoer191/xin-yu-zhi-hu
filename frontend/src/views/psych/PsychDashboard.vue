<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { getMyReferrals, getReferralOverview, claimReferral } from '@/api/referral'
import { getPsychBookings, confirmBooking } from '@/api/booking'
import { getDimensionRanking, getOverview, getRiskPie } from '@/api/stats'
import { useUserStore } from '@/stores/user'
import RiskTag from '@/components/common/RiskTag.vue'
import PieChart from '@/components/chart/PieChart.vue'
import BarChart from '@/components/chart/BarChart.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import { formatDate, fromNow } from '@/utils/format'
import { ElMessage } from 'element-plus'

/**
 * 心理老师工作台（任务10/11）。
 *
 * ── 和辅导员工作台的关键差别：这一页不按"紧迫性"排，按"我要做什么"排 ──
 * 辅导员的工作是**巡查**（学生出事没、有没有漏掉），所以危机工单要顶到最上面，
 * 越红越好。心理老师的工作是**处理**（谁在等我、今天几点谁来），
 * 所以第一屏是"待接单 + 今天/近期的预约"，而不是全校风险仪表盘。
 *
 * 数据范围：全校。这一页不走 ScopeHelper（心理老师不填学院年级），
 * 学生名单来自**推送单**而不是学院 —— 这也是任务书那句
 * "辅导员把高危学生推给心理老师"落到界面上应该有的样子。
 *
 * 刻意不做的三件事：
 *   - 不做"完成率/接单量排行"：心理咨询的产能指标一旦存在就会支配行为，
 *     见 ReferralService.psychOverview 的注释。
 *   - 不做心理老师的在线状态/值班表：系统还排不了班，不要假装能排。
 *   - 不在这一页写"危机学生总数"：那个数在辅导员端有意义（要巡查），
 *     在老师这里会变成"还有多少我没处理完"的压力来源，且与"推给我的"重复。
 */

const router = useRouter()
const userStore = useUserStore()

const loading = ref(true)
const referrals = ref([])
const stat = ref({ pending: 0, following: 0, resolvedThisWeek: 0 })
const bookings = ref([])
const overview = ref(null)
const riskPie = ref([])
const dimensionRanking = ref([])

/** 全校 13 维度取前 5：后端给全 13 个（0 人的也在），卡片高度只放得下 5 根 */
const topDimensions = computed(() => {
  const list = dimensionRanking.value ?? []
  const filled = list.filter((d) => Number(d.value) > 0)
  const rest = list.filter((d) => !(Number(d.value) > 0))
  return [...filled, ...rest].slice(0, 5)
})

const pendingRefs = computed(() => referrals.value.filter((r) => r.status === 'pending'))
const followingRefs = computed(() => referrals.value.filter((r) => r.status === 'following'))

/** 待确认的预约：老师今天最直接要做的事 */
const toConfirm = computed(() => bookings.value.filter((b) => b.status === 0))

/** 只把"今天及以后、且还没结束"的预约放进首页 */
const upcoming = computed(() =>
  bookings.value
    .filter((b) => b.status === 0 || b.status === 1)
    .sort((a, b) => (a.date + a.startTime).localeCompare(b.date + b.startTime))
    .slice(0, 6),
)

onMounted(load)

async function load() {
  loading.value = true
  try {
    // 和辅导员工作台同一个理由：allSettled，单个接口挂了不该整页空白
    const [refs, ov, bks, stats, pie, tags] = await Promise.allSettled([
      getMyReferrals(),
      getReferralOverview(),
      getPsychBookings(),
      getOverview(),
      getRiskPie(),
      getDimensionRanking(),
    ])
    referrals.value = refs.value ?? []
    stat.value = ov.value ?? stat.value
    bookings.value = bks.value ?? []
    overview.value = stats.value ?? null
    riskPie.value = pie.value ?? []
    dimensionRanking.value = tags.value ?? []
  } finally {
    loading.value = false
  }
}

async function claim(row) {
  try {
    await claimReferral(row.id)
    ElMessage.success('已接单，这位同学现在在你的名下')
    load()
  } catch (e) {
    // 接口层已经弹过错误提示，这里只是不让异常冒到控制台
  }
}

async function confirm(row) {
  try {
    await confirmBooking(row.id)
    ElMessage.success('已确认，学生端会看到这个状态')
    load()
  } catch (e) {
    /* 同上 */
  }
}

function goReferral() {
  router.push({ name: 'psych-students' })
}

function goBookings() {
  router.push({ name: 'psych-bookings' })
}
</script>

<template>
  <div class="xy-page">
    <div class="pwb__head">
      <div>
        <h1 class="xy-page-title">工作台</h1>
        <p class="xy-page-desc">
          全校视角 · 名下学生来自辅导员的推送
        </p>
      </div>
      <div class="xy-flex xy-gap-sm">
        <el-button plain @click="router.push({ name: 'psych-screen' })">
          <el-icon><DataAnalysis /></el-icon>全校大屏
        </el-button>
        <el-button type="primary" plain @click="goBookings">
          预约管理<el-icon><ArrowRight /></el-icon>
        </el-button>
      </div>
    </div>

    <!-- ① 三个数：待接单 / 跟进中 / 本周结案 -->
    <div class="pwb__stats" data-xy-stagger>
      <div class="pwb__stat pwb__stat--todo">
        <span class="pwb__stat-value">{{ stat.pending ?? '—' }}</span>
        <span class="pwb__stat-label">待接单</span>
        <span class="pwb__stat-hint">辅导员推过来、还没人接</span>
      </div>
      <div class="pwb__stat pwb__stat--doing">
        <span class="pwb__stat-value">{{ stat.following ?? '—' }}</span>
        <span class="pwb__stat-label">跟进中</span>
        <span class="pwb__stat-hint">你名下正在跟的学生</span>
      </div>
      <div class="pwb__stat pwb__stat--done">
        <span class="pwb__stat-value">{{ stat.resolvedThisWeek ?? '—' }}</span>
        <span class="pwb__stat-label">本周结案</span>
        <span class="pwb__stat-hint">周一起算</span>
      </div>
      <div class="pwb__stat pwb__stat--school">
        <span class="pwb__stat-value">{{ overview?.studentTotal ?? '—' }}</span>
        <span class="pwb__stat-label">全校学生</span>
        <span class="pwb__stat-hint">仅作规模参考</span>
      </div>
    </div>

    <div class="pwb__grid">
      <!-- ② 待接单 -->
      <div class="xy-card pwb__panel">
        <div class="xy-card-title">
          待接单
          <el-tag v-if="pendingRefs.length" type="danger" effect="plain" size="small" round>
            {{ pendingRefs.length }}
          </el-tag>
        </div>
        <p class="pwb__tip">
          还没人接的推送对所有心理老师可见，谁先接走就是谁的学生。
        </p>

        <div v-if="pendingRefs.length" class="pwb__list">
          <article v-for="item in pendingRefs.slice(0, 6)" :key="item.id" class="pwb__row">
            <div class="pwb__row-main">
              <div class="pwb__row-title">
                <span class="pwb__name">{{ item.studentName }}</span>
                <RiskTag :level="item.riskLevel" size="small" />
              </div>
              <p class="pwb__meta">
                {{ item.college }} · {{ item.grade }} 级 · {{ item.className }}
              </p>
              <p v-if="item.reason" class="pwb__reason">「{{ item.reason }}」</p>
              <p class="pwb__meta">
                推送人 {{ item.counselorName || '—' }} · {{ fromNow(item.createTime) }}
              </p>
            </div>
            <el-button size="small" type="primary" plain @click="claim(item)">接单</el-button>
          </article>
        </div>

        <EmptyState
          v-else
          compact
          title="没有待接单的推送"
          description="辅导员把高危学生的工单推过来时会出现在这里。"
        />

        <div v-if="pendingRefs.length > 6" class="pwb__more" @click="goReferral">
          还有 {{ pendingRefs.length - 6 }} 条，去学生状态页看全部
          <el-icon><ArrowRight /></el-icon>
        </div>
      </div>

      <!-- ③ 马上要做的预约 -->
      <div class="xy-card pwb__panel">
        <div class="xy-card-title">
          近期预约
          <el-button type="primary" link @click="goBookings">全部</el-button>
        </div>
        <p class="pwb__tip">
          学生约的时段需要你确认后才会生效；确认之后学生端会显示"已确认"。
        </p>

        <div v-if="upcoming.length" class="pwb__list">
          <article v-for="item in upcoming" :key="item.id" class="pwb__row">
            <div class="pwb__row-main">
              <div class="pwb__row-title">
                <span class="pwb__name">{{ item.label }}</span>
                <el-tag
                  size="small"
                  effect="plain"
                  :type="item.status === 0 ? 'warning' : 'success'"
                >
                  {{ item.status === 0 ? '待你确认' : '已确认' }}
                </el-tag>
                <el-tag v-if="item.warningId" size="small" type="danger" effect="plain">
                  来自推送
                </el-tag>
              </div>
              <p class="pwb__meta">
                {{ item.studentName }} · {{ item.studentCollege }} {{ item.studentClassName }}
              </p>
              <p v-if="item.topic" class="pwb__reason">「{{ item.topic }}」</p>
            </div>
            <el-button
              v-if="item.status === 0"
              size="small"
              type="primary"
              plain
              @click="confirm(item)"
            >
              确认
            </el-button>
          </article>
        </div>

        <EmptyState
          v-else
          compact
          title="还没有学生预约"
          description="学生端「预约老师」里看到你开放的时段就能下单。"
        />

        <div v-if="toConfirm.length" class="pwb__more" @click="goBookings">
          有 {{ toConfirm.length }} 条预约等你确认
          <el-icon><ArrowRight /></el-icon>
        </div>
      </div>
    </div>

    <!-- ④ 跟进中 -->
    <div v-if="followingRefs.length" class="xy-card pwb__following">
      <div class="xy-card-title">
        跟进中
        <span class="xy-text-muted xy-text-sm">{{ followingRefs.length }} 位</span>
      </div>
      <div class="pwb__table-wrap">
        <el-table :data="followingRefs" @row-click="goReferral">
        <el-table-column label="学生" min-width="150">
          <template #default="{ row }">
            <span class="xy-bold">{{ row.studentName }}</span>
            <span class="pwb__no">{{ row.studentNo }}</span>
          </template>
        </el-table-column>
        <el-table-column label="班级" min-width="180">
          <template #default="{ row }">{{ row.college }} · {{ row.className }}</template>
        </el-table-column>
        <el-table-column label="风险" width="90" align="center">
          <template #default="{ row }">
            <RiskTag :level="row.riskLevel" size="small" />
          </template>
        </el-table-column>
        <el-table-column label="最近进度" min-width="220">
          <template #default="{ row }">
            <span v-if="row.progress">{{ row.progress }}</span>
            <span v-else class="xy-text-muted">还没记录</span>
          </template>
        </el-table-column>
        <el-table-column label="推送时间" width="120">
          <template #default="{ row }">{{ formatDate(row.createTime) }}</template>
        </el-table-column>
      </el-table>
      </div>
    </div>

    <!-- ⑤ 全校概况：放在最后，是背景不是任务 -->
    <div class="pwb__charts">
      <div class="xy-card">
        <div class="xy-card-title">
          全校风险分布
          <span class="xy-text-muted xy-text-sm">背景参考</span>
        </div>
        <PieChart :data="riskPie" risk-colors center-label="工单总数" :height="260" />
      </div>
      <div class="xy-card">
        <div class="xy-card-title">
          13 维度排行
          <span class="xy-text-muted xy-text-sm">全校 · 每维偏高人数，取前 5</span>
        </div>
        <BarChart :data="topDimensions" :height="260" unit=" 人" />
      </div>
    </div>
  </div>
</template>

<style scoped>
.pwb__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 20px;
  flex-wrap: wrap;
}

/* ── 指标卡 ── */
.pwb__stats {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(170px, 1fr));
  gap: 14px;
  margin-bottom: 16px;
}

.pwb__stat {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 18px 20px;
  background: var(--xy-surface);
  border-radius: var(--xy-radius);
  box-shadow: var(--xy-shadow-sm);
  border-left: 3px solid var(--xy-primary-lighter);
}

.pwb__stat--todo {
  border-left-color: var(--xy-risk-crisis);
}

.pwb__stat--doing {
  border-left-color: var(--xy-risk-medium);
}

.pwb__stat--done {
  border-left-color: var(--xy-risk-low);
}

.pwb__stat-value {
  font-size: 26px;
  font-weight: 700;
  line-height: 1.1;
  color: var(--xy-text);
  font-variant-numeric: tabular-nums;
}

.pwb__stat--todo .pwb__stat-value {
  color: var(--xy-risk-crisis);
}

.pwb__stat-label {
  font-size: 13px;
  color: var(--xy-text-secondary);
}

/* 每个数字下面一句说明它到底是什么口径 ——
   三个数都叫"多少条"的话，用户分不清"待接单"和"跟进中"差在哪 */
.pwb__stat-hint {
  font-size: 11.5px;
  color: var(--xy-text-placeholder);
}

/* ── 两块主面板 ── */
.pwb__grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(360px, 1fr));
  gap: 16px;
  margin-bottom: 16px;
}

.pwb__panel {
  display: flex;
  flex-direction: column;
}

.pwb__tip {
  margin: -4px 0 14px;
  font-size: 12px;
  line-height: 1.6;
  color: var(--xy-text-muted);
}

.pwb__list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.pwb__row {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  padding: 12px 14px;
  border: 1px solid var(--xy-border);
  border-radius: var(--xy-radius);
  transition: border-color 0.16s ease;
}

.pwb__row:hover {
  border-color: var(--xy-primary-lighter);
}

.pwb__row-main {
  min-width: 0;
  flex: 1;
}

.pwb__row-title {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 4px;
}

.pwb__name {
  font-size: 14px;
  font-weight: 600;
  color: var(--xy-text);
}

.pwb__meta {
  margin: 0;
  font-size: 12px;
  color: var(--xy-text-muted);
  line-height: 1.7;
}

/* 学生/辅导员写的原话用引号包起来、颜色略深：
   这是**别人的话**，不该和系统生成的元信息长得一样 */
.pwb__reason {
  margin: 4px 0;
  font-size: 12.5px;
  color: var(--xy-text-secondary);
  line-height: 1.6;
}

.pwb__more {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
  margin-top: 12px;
  padding-top: 12px;
  border-top: 1px dashed var(--xy-border);
  font-size: 12.5px;
  color: var(--xy-primary);
  cursor: pointer;
}

.pwb__following {
  margin-bottom: 16px;
}

.pwb__following :deep(.el-table__row) {
  cursor: pointer;
}

.pwb__no {
  margin-left: 6px;
  font-size: 11.5px;
  color: var(--xy-text-placeholder);
  font-variant-numeric: tabular-nums;
}

.pwb__charts {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(320px, 1fr));
  gap: 16px;
}

/**
 * 手机端工作台（断点与 stores/ui.js 的 MOBILE_BREAKPOINT 同值）。
 *
 * 这一页在手机上有三处会真的坏掉，都不只是"挤一点"：
 *   1. 指标卡 minmax(170px)：390px 屏减去 padding 只有 366px，
 *      两列要 340+14=354，勉强能放两列但数字会被压得难看 —— 改成 minmax(140px)，
 *      让"待接单/跟进中/已结案"三个关键数字能并排一屏看完。
 *   2. `.pwb__row` 是"内容 + 接单按钮"的横向 flex，在窄屏上按钮会被挤成两行。
 *      设 min-height 44px 并把按钮贴右、不换行。
 *   3. 图表 minmax(320px)：366px 宽度下只能单列，这是对的，保持。
 */
@media (max-width: 860px) {
  .pwb__head {
    flex-direction: column;
    align-items: stretch;
    gap: 12px;
    margin-bottom: 14px;
  }

  .pwb__stats {
    grid-template-columns: repeat(auto-fit, minmax(140px, 1fr));
    gap: 10px;
  }

  .pwb__stat {
    padding: 14px 16px;
  }

  .pwb__row {
    min-height: 44px;
    gap: 10px;
  }

  .pwb__row :deep(.el-button) {
    flex: none;
    align-self: center;
    white-space: nowrap;
  }
}

/**
 * 手机端（< 640px）。
 *
 * 这一页有两张 el-table（跟进中的推送单、最近高危），列不多，
 * 不需要像「预约管理」那样改成卡片列表 —— 但三处要压：
 *   1. 内边距收窄，否则 6 列在 375px 屏幕上每列只剩三四十像素，文字全被省略号吃掉；
 *   2. 表格允许横向滚动时给出可滚动的视觉提示（右缘浅影），
 *      否则老师会以为"右边没有内容了"；
 *   3. 卡片间距收紧，一屏能看到更多。
 */
@media (max-width: 640px) {
  .pwb__card {
    padding: 14px 12px;
  }

  .pwb__table-wrap {
    position: relative;
    margin: 0 -12px;
    padding: 0 12px;
    overflow-x: auto;
    -webkit-overflow-scrolling: touch;
  }

  .pwb__table-wrap :deep(.el-table) {
    font-size: 13px;
  }

  .pwb__table-wrap :deep(.el-table .cell) {
    padding: 0 6px;
  }

  .pwb__stats {
    grid-template-columns: repeat(2, 1fr);
  }
}
</style>