<script setup>
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { getAlertDetail, getAlertPage, getAlertStatistics, getTieredDetail } from '@/api/alert'
import { getClassOverview } from '@/api/counselor'
import { useUserStore } from '@/stores/user'
import RiskTag from '@/components/common/RiskTag.vue'
import TieredDetail from '@/components/alert/TieredDetail.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import { ALERT_STATUS, ALERT_STATUS_TEXT, RISK, gradeLabel } from '@/utils/constants'
import { pushReferral } from '@/api/referral'
import { ElMessage, ElMessageBox } from 'element-plus'
import { formatDateTime, fromNow, alertStatusText } from '@/utils/format'

/**
 * 预警看板。
 *
 * ── 三条不能含糊的设计 ──
 *
 * 1. **高危置顶由后端排序**（`ORDER BY CASE risk_level ...`），前端不重排。
 *    前端重排只能排当前页，翻页时顺序会乱——这是分页列表里最容易犯的错。
 *
 * 2. **数据范围由后端从 JWT 取**。这一页的筛选器里没有"学院"，因为辅导员的
 *    管辖学院是固定的。答辩演示点：在 F12 里给请求加上 `college=文学院`，
 *    结果**不变**——因为后端根本不读这个参数。
 *
 * 3. **详情走分级披露**。表格里只有总分与等级；点开详情才按层级展示更多，
 *    高危会写审计日志。低中风险时关键条目字段在响应里根本不存在。
 */

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()

const loading = ref(false)
const list = ref([])
const total = ref(0)
const stat = ref(null)

const query = reactive({
  page: 1,
  size: 10,
  status: '',
  riskLevel: '',
  grade: '',
  className: '',
  keyword: '',
})

/**
 * 班级选项来自**服务端**（/counselor/classes，已按管辖范围过滤），
 * 不再从 mock 的学院表推导：真实视图依赖 mock 数据是错的，
 * 而且那样列出的班级里混着"根本不归我管"的年级。
 */
const classRows = ref([])

const classOptions = computed(() => {
  const rows = query.grade ? classRows.value.filter((c) => c.grade === query.grade) : classRows.value
  return [...new Set(rows.map((c) => c.className))]
})

/** 年级选项同理：只列管辖范围内真实存在的年级，而不是全局的四级 */
const gradeOptions = computed(() => [...new Set(classRows.value.map((c) => c.grade))].sort())

async function loadClasses() {
  try {
    classRows.value = await getClassOverview()
  } catch {
    classRows.value = []
  }
}

const isCounselorWithGrade = computed(() => Boolean(userStore.userInfo?.grade))

async function loadList() {
  loading.value = true
  try {
    const data = await getAlertPage({ ...query })
    list.value = data.records || []
    total.value = data.total || 0
  } catch {
    list.value = []
    total.value = 0
  } finally {
    loading.value = false
  }
}

async function loadStat() {
  try {
    stat.value = await getAlertStatistics()
  } catch {
    stat.value = null
  }
}

/** 筛选条件变化时回到第一页，否则会出现"筛完只剩 3 条却停留在第 5 页"的空表 */
watch(
  () => [query.status, query.riskLevel, query.grade, query.className, query.keyword],
  () => {
    query.page = 1
    loadList()
  },
)

function onPageChange(p) {
  query.page = p
  loadList()
}

function resetFilters() {
  query.status = ''
  query.riskLevel = ''
  query.grade = ''
  query.className = ''
  query.keyword = ''
}

// ─────────────────────────── 详情抽屉 ───────────────────────────

const drawerVisible = ref(false)
const detailLoading = ref(false)
const detail = ref(null)

async function openDetail(row) {
  drawerVisible.value = true
  detailLoading.value = true
  detail.value = null
  try {
    // 先拿基础信息保证抽屉立刻有内容，再取分级详情
    detail.value = await getTieredDetail(row.id)
  } catch {
    detail.value = await getAlertDetail(row.id).catch(() => null)
  } finally {
    detailLoading.value = false
  }
}

/**
 * 推给心理老师（任务9b）。
 *
 * ── 为什么放在预警看板，而不只在干预工作台 ──
 * 辅导员的实际路径是：扫一眼看板 → 看到红色 → 就地把这个人转给心理中心。
 * 如果必须先点进干预工作台才能推，等于要求他先做一遍"我要自己处理"的动作，
 * 而高危学生的正确处置恰恰是"我不处理、我转交"。
 *
 * ── 一条工单只能推一次，推出去不能撤回 ──
 * 所以这里必须二次确认，且文案要说清"推出去之后由心理中心接手"。
 * 直接一个按钮点下去就转交，手滑的代价是把学生交接了两次。
 */
const pushingId = ref(null)

/** 只有高危、且还在待处理/跟进中的单才给推送入口 */
function canRefer(row) {
  const top = row.riskLevel === RISK.CRISIS || row.riskLevel === RISK.HIGH
  return top && (row.status === ALERT_STATUS.PENDING || row.status === ALERT_STATUS.FOLLOWING)
}

async function onRefer(row) {
  try {
    await ElMessageBox.confirm(
      `把 ${row.studentName} 的这条工单转给心理中心？转交后由心理老师接手跟进，` +
        '你不会再看到这条的倒计时。一条工单只能推送一次，推送后不能撤回。',
      '推给心理老师',
      { type: 'warning', confirmButtonText: '确认推送', cancelButtonText: '再想想' },
    )
  } catch {
    return // 用户取消
  }
  pushingId.value = row.id
  try {
    await pushReferral(row.id, { reason: '高危学生，转由心理中心跟进' })
    ElMessage.success('已推送给心理老师')
    await load()
  } catch {
    // request.js 已经弹过错误（比如"这条工单已经推送过了"）
  } finally {
    pushingId.value = null
  }
}
function goWorkbench(row) {
  router.push({ name: 'intervention-workbench', params: { id: row.id } })
}

/** 支持从顶栏铃铛带查询参数跳进来（?risk=CRISIS&status=pending） */
function applyRouteQuery() {
  if (route.query.risk) query.riskLevel = String(route.query.risk)
  if (route.query.status) query.status = String(route.query.status)
}

onMounted(() => {
  applyRouteQuery()
  loadList()
  loadStat()
  loadClasses()
})
</script>

<template>
  <div class="xy-page">
    <div class="board__head">
      <div>
        <h1 class="xy-page-title">预警看板</h1>
        <p class="xy-page-desc board__scope">
          管辖范围：{{ userStore.userInfo?.college }}
          <template v-if="isCounselorWithGrade"> · {{ userStore.userInfo?.grade }} 级</template>
          <template v-else> · 全部年级</template>
          <span class="board__scope-tip" title="数据范围由服务端从登录凭证中取，前端传参无效">
            <el-icon :size="12"><Lock /></el-icon>范围由服务端强制
          </span>
        </p>
      </div>

      <div v-if="stat" class="board__stats">
        <div class="board__stat board__stat--crisis">
          <span class="board__stat-value">{{ stat.crisis }}</span>
          <span class="board__stat-label">危机</span>
        </div>
        <div class="board__stat board__stat--high">
          <span class="board__stat-value">{{ stat.high }}</span>
          <span class="board__stat-label">高危</span>
        </div>
        <div class="board__stat">
          <span class="board__stat-value">{{ stat.pending }}</span>
          <span class="board__stat-label">待处理</span>
        </div>
        <div class="board__stat">
          <span class="board__stat-value">{{ stat.following }}</span>
          <span class="board__stat-label">干预中</span>
        </div>
        <div class="board__stat">
          <span class="board__stat-value">{{ stat.closed }}</span>
          <span class="board__stat-label">已结案</span>
        </div>
      </div>
    </div>

    <!-- 筛选 -->
    <div class="board__filters xy-card">
      <el-input
        v-model="query.keyword"
        placeholder="搜索学号或姓名"
        clearable
        class="board__filter board__filter--search"
      >
        <template #prefix><el-icon><Search /></el-icon></template>
      </el-input>

      <el-select v-model="query.riskLevel" placeholder="风险等级" clearable class="board__filter">
        <el-option :value="RISK.CRISIS" label="危机" />
        <el-option :value="RISK.HIGH" label="高风险" />
        <el-option :value="RISK.MEDIUM" label="中风险" />
        <el-option :value="RISK.LOW" label="低风险" />
      </el-select>

      <el-select v-model="query.status" placeholder="处置状态" clearable class="board__filter">
        <el-option
          v-for="(text, key) in ALERT_STATUS_TEXT"
          :key="key"
          :value="key"
          :label="text"
        />
      </el-select>

      <el-select
        v-if="!isCounselorWithGrade"
        v-model="query.grade"
        placeholder="年级"
        clearable
        class="board__filter"
      >
        <el-option
          v-for="g in gradeOptions"
          :key="g"
          :value="g"
          :label="`${g} 级（${gradeLabel(g)}）`"
        />
      </el-select>

      <el-select
        v-model="query.className"
        placeholder="班级"
        clearable
        filterable
        class="board__filter board__filter--class"
      >
        <el-option v-for="c in classOptions" :key="c" :value="c" :label="c" />
      </el-select>

      <el-button @click="resetFilters">
        <el-icon><Refresh /></el-icon>重置
      </el-button>
    </div>

    <!-- 表格 -->
    <div class="board__table xy-card">
      <el-table
        v-loading="loading"
        :data="list"
        row-key="id"
        :row-class-name="({ row }) => (row.riskLevel === RISK.CRISIS ? 'row-crisis' : '')"
        @row-click="openDetail"
      >
        <el-table-column prop="warningNo" label="工单编号" width="140" />

        <el-table-column label="学生" min-width="150">
          <template #default="{ row }">
            <div class="board__student">
              <span class="board__student-name">{{ row.realName }}</span>
              <span class="board__student-no">{{ row.studentNo }}</span>
            </div>
          </template>
        </el-table-column>

        <el-table-column label="班级" min-width="170">
          <template #default="{ row }">
            {{ row.college }} · {{ row.className }}
          </template>
        </el-table-column>

        <el-table-column label="风险等级" width="100" align="center">
          <template #default="{ row }">
            <RiskTag :level="row.riskLevel" size="small" />
          </template>
        </el-table-column>

        <el-table-column label="处置状态" width="100" align="center">
          <template #default="{ row }">
            <el-tag
              size="small"
              effect="plain"
              :type="
                row.status === ALERT_STATUS.PENDING
                  ? 'danger'
                  : row.status === ALERT_STATUS.CLOSED
                    ? 'info'
                    : 'warning'
              "
            >
              {{ alertStatusText(row.status) }}
            </el-tag>
          </template>
        </el-table-column>

        <el-table-column label="触发方式" min-width="140">
          <template #default="{ row }">
            <span class="board__trigger">{{ row.triggerType }}</span>
          </template>
        </el-table-column>

        <el-table-column label="生成时间" width="140">
          <template #default="{ row }">
            <el-tooltip :content="formatDateTime(row.createTime)" placement="top">
              <span>{{ fromNow(row.createTime) }}</span>
            </el-tooltip>
          </template>
        </el-table-column>

        <el-table-column label="时限" width="110" align="center">
          <template #default="{ row }">
            <span v-if="row.overdueHours" class="board__overdue">
              超时 {{ row.overdueHours }}h
            </span>
            <span v-else-if="row.status === ALERT_STATUS.PENDING" class="board__ontime">
              处理中
            </span>
            <span v-else class="xy-text-muted">—</span>
          </template>
        </el-table-column>

        <el-table-column label="操作" width="230" align="right">
          <template #default="{ row }">
            <el-button type="primary" link @click.stop="openDetail(row)">详情</el-button>
            <el-button type="primary" link @click.stop="goWorkbench(row)">
              干预<el-icon><ArrowRight /></el-icon>
            </el-button>
            <el-button
              v-if="canRefer(row)"
              type="danger"
              link
              :loading="pushingId === row.id"
              @click.stop="onRefer(row)"
            >
              推给心理老师
            </el-button>
          </template>
        </el-table-column>

        <template #empty>
          <EmptyState
            compact
            title="没有符合条件的预警"
            description="试试放宽筛选条件，或确认当前管辖范围内是否已有测评数据。"
          />
        </template>
      </el-table>

      <div class="board__pager">
        <el-pagination
          layout="prev, pager, next, total"
          :total="total"
          :current-page="query.page"
          :page-size="query.size"
          background
          @current-change="onPageChange"
        />
      </div>
    </div>

    <!-- 分级披露详情 -->
    <el-drawer v-model="drawerVisible" size="620px" title="预警详情">
      <el-skeleton v-if="detailLoading" :rows="6" animated />
      <TieredDetail v-else-if="detail" :detail="detail" />
      <el-empty v-else description="详情加载失败" />

      <template v-if="detail" #footer>
        <el-button @click="drawerVisible = false">关闭</el-button>
        <el-button type="primary" @click="goWorkbench(detail)">进入干预工作台</el-button>
      </template>
    </el-drawer>
  </div>
</template>

<style scoped>
.board__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 24px;
  margin-bottom: 20px;
  flex-wrap: wrap;
}

.board__scope {
  margin-bottom: 0;
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.board__scope-tip {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  padding: 1px 8px;
  border-radius: 999px;
  background: var(--xy-primary-lighter);
  color: var(--xy-primary-dark);
  font-size: 11px;
  cursor: help;
}

.board__stats {
  display: flex;
  gap: 10px;
  flex-wrap: wrap;
}

.board__stat {
  min-width: 66px;
  padding: 10px 16px;
  border-radius: var(--xy-radius);
  background: var(--xy-surface);
  box-shadow: var(--xy-shadow-sm);
  text-align: center;
}

.board__stat-value {
  display: block;
  font-size: 20px;
  font-weight: 700;
  color: var(--xy-text);
  line-height: 1.2;
  font-variant-numeric: tabular-nums;
}

.board__stat-label {
  font-size: 11.5px;
  color: var(--xy-text-muted);
}

.board__stat--crisis .board__stat-value {
  color: var(--xy-risk-crisis);
}

.board__stat--high .board__stat-value {
  color: var(--xy-risk-high);
}

/* ── 筛选栏 ── */
.board__filters {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  padding: 16px 20px;
  margin-bottom: 16px;
}

.board__filter {
  width: 140px;
}

.board__filter--search {
  width: 220px;
}

.board__filter--class {
  width: 180px;
}

/* ── 表格 ── */
.board__table {
  padding: 8px 20px 20px;
}

.board__table :deep(.el-table__row) {
  cursor: pointer;
}

/* 危机行加浅红底 + 左侧色条：在 10 行里要能一眼捞出来 */
.board__table :deep(.row-crisis) {
  background: var(--xy-risk-crisis-bg);
}

.board__table :deep(.row-crisis td:first-child) {
  box-shadow: inset 3px 0 0 var(--xy-risk-crisis);
}

.board__student {
  display: flex;
  flex-direction: column;
  line-height: 1.35;
}

.board__student-name {
  font-weight: 600;
  color: var(--xy-text);
}

.board__student-no {
  font-size: 11.5px;
  color: var(--xy-text-placeholder);
  font-variant-numeric: tabular-nums;
}

.board__trigger {
  font-size: 12px;
  color: var(--xy-text-muted);
}

.board__overdue {
  color: var(--xy-risk-crisis);
  font-size: 12px;
  font-weight: 600;
}

.board__ontime {
  color: var(--xy-text-placeholder);
  font-size: 12px;
}

.board__pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 16px;
}

@media (max-width: 900px) {
  .board__filter,
  .board__filter--search,
  .board__filter--class {
    width: 100%;
  }
}
</style>
