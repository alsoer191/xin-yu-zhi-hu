<script setup>
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { getStudentPage, getStudentRecords } from '@/api/counselor'
import { useUserStore } from '@/stores/user'
import RiskTag from '@/components/common/RiskTag.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import { formatDateTime, gradeText, fromNow } from '@/utils/format'
import { PAPER } from '@/utils/constants'

/** 题包编码本身就是可读名字（"L2-B 焦虑与压力"），不再维护一张映射表 */
const PAPER_NAMES = Object.values(PAPER)

/**
 * 学生档案。
 *
 * ── 这是"发现学生"的入口，不是"发现预警"的入口 ──
 * 预警看板回答"谁出问题了"，这一页回答"我管的这些学生，各自是什么情况"。
 *
 * ── 名单只列**已注册账号**，不列学籍 ──
 * 自助注册的学生没有学号，无法与学籍行一一对应，硬列学籍会堆出一批匹配不上的
 * 孤儿行。覆盖率（学籍 N / 已注册 M / 已测评 K）在班级总览页表达，
 * 这一页的职责是"这批有账号的学生各自什么情况"。
 * 因此账号标识是**手机号**，不是学号（学号只在有值时显示在抽屉里）。
 *
 * ── 筛选器里有什么、没有什么 ──
 * 有：关键词（姓名/手机号/学号）、班级（从班级总览点进来时带上，可清除）。
 * 没有：学院下拉框。管辖范围（学院 + 年级）由服务端从登录凭证里取，
 * 这一页天生只包含自己学院的学生；而且后端的 /counselor/students
 * **根本不接受 college 参数**，放一个能改的下拉框是自欺欺人。
 * 班级这个筛选器是服务端真读的（作为收窄条件），所以它放在这里是成立的。
 */

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()

const loading = ref(false)
const list = ref([])
const total = ref(0)

/** 班级筛选来自路由 query，这样"进某个班"是一个可分享、刷新不丢的地址 */
const className = computed(() => route.query.className || '')

const query = reactive({ page: 1, size: 10, keyword: '' })

const scopeText = computed(() => {
  const { college, grade } = userStore.scope
  return [college, grade ? `${grade} 级（${gradeText(grade)}）` : '全部年级']
    .filter(Boolean)
    .join(' · ')
})

async function load() {
  loading.value = true
  try {
    const data = await getStudentPage({
      ...query,
      // 空串会被后端当作"没有这个条件"，但显式略掉更省事，也免得
      // 以后有人把 hasText 改成 isNotNull 时行为悄悄变化
      className: className.value || undefined,
    })
    list.value = data.records || []
    total.value = data.total || 0
  } catch {
    list.value = []
    total.value = 0
  } finally {
    loading.value = false
  }
}

/** 关键词变化回到第一页，否则会停在超出结果集的页码上看到空表 */
watch(
  () => query.keyword,
  () => {
    query.page = 1
    load()
  },
)

/** 换了班级同理：页码必须归零，否则在 2 页的新班级里看到空表 */
watch(className, () => {
  query.page = 1
  load()
})

function onPageChange(p) {
  query.page = p
  load()
}

/** 清除班级筛选：把 query 参数去掉，回到本年级全部学生 */
function clearClass() {
  const next = { ...route.query }
  delete next.className
  router.replace({ name: 'counselor-students', query: next })
}

onMounted(load)

// ─────────────────────────── 档案抽屉 ───────────────────────────

const drawerVisible = ref(false)
const detailLoading = ref(false)
const student = ref(null)
const records = ref([])

async function openProfile(row) {
  drawerVisible.value = true
  detailLoading.value = true
  student.value = row
  records.value = []
  try {
    const data = await getStudentRecords(row.id)
    student.value = data.student || row
    records.value = data.records || []
  } catch {
    records.value = []
  } finally {
    detailLoading.value = false
  }
}

/**
 * 最近一次测评的风险等级——抽屉头部的徽标用它。
 *
 * ⚠️ 用**会话级**结论（student.latestRiskLevel），不是 records[0].riskLevel。
 * 后者是"最近一行量表"的等级：一级行按阈值算出来是 LOW，
 * 但它表达的是"需要进一步查"这个分流动作，不是结论 ——
 * 用它会出现「抽屉说低风险、学生自己首页说未见异常」这种两处不一致。
 * 列表行上的 latestRiskLevel 与服务端返回的是同一个口径，所以详情加载前后
 * 徽标不会跳变。
 */
const latestRisk = computed(
  () => student.value?.latestRiskLevel || student.value?.latestSessionRiskLevel || null,
)
const hasCrisis = computed(() => records.value.some((r) => r.crisisFlag))

/**
 * 题包得分怎么读。
 *
 * 13 维体系里没有 SDS/SAS 那种"粗分 ×1.25 得标准分"的换算，
 * 一包 10 题满分 30 分，直接看原始分在不同包之间没法比 ——
 * 所以这里把原始分折成百分比，辅导员一眼能看出"这包答得多重"。
 */
function bankPercent(row) {
  const full = row.questionCount ? row.questionCount * 3 : 30
  return Math.round(((row.totalScore || 0) * 100) / full)
}

function scaleName(code) {
  return PAPER_NAMES[code] || code
}
</script>

<template>
  <div class="xy-page">
    <div class="sl__head">
      <div>
        <h1 class="xy-page-title">学生档案</h1>
        <p class="xy-page-desc">管辖范围：{{ scopeText }}</p>
      </div>
      <div class="sl__count">
        <span class="sl__count-value">{{ total }}</span>
        <span class="sl__count-label">名学生</span>
      </div>
    </div>

    <div class="sl__filters xy-card">
      <!-- 班级筛选：从班级总览点进来时带上，可清除。这是服务端真读的参数 -->
      <el-tag v-if="className" type="primary" effect="plain" size="large" closable @close="clearClass">
        当前班级：{{ className }}
      </el-tag>

      <el-input
        v-model="query.keyword"
        placeholder="搜索姓名、手机号或学号"
        clearable
        class="sl__search"
      >
        <template #prefix><el-icon><Search /></el-icon></template>
      </el-input>

      <el-button v-if="query.keyword" @click="query.keyword = ''">
        <el-icon><Refresh /></el-icon>重置
      </el-button>

      <router-link v-if="className" :to="{ name: 'counselor-classes' }" class="sl__back">
        <el-icon><ArrowLeft /></el-icon>返回班级总览
      </router-link>

      <span class="sl__filter-note">
        <el-icon :size="12"><Lock /></el-icon>
        学院与年级范围由服务端按登录身份限定
      </span>
    </div>

    <div class="sl__table xy-card">
      <el-table v-loading="loading" :data="list" row-key="id" @row-click="openProfile">
        <!-- 账号标识是手机号；学号只有存量账号才有，在抽屉里显示 -->
        <el-table-column prop="phone" label="手机号" width="150" />

        <el-table-column label="姓名" width="110">
          <template #default="{ row }">
            <span class="xy-bold">{{ row.realName }}</span>
          </template>
        </el-table-column>

        <el-table-column label="学院 / 专业" min-width="190">
          <template #default="{ row }">
            <div class="sl__cell-stack">
              <span>{{ row.college }}</span>
              <span class="sl__sub">{{ row.major }}</span>
            </div>
          </template>
        </el-table-column>

        <el-table-column label="年级" width="106" align="center">
          <template #default="{ row }">{{ row.grade }} 级（{{ gradeText(row.grade) }}）</template>
        </el-table-column>

        <el-table-column prop="className" label="班级" min-width="150" />

        <el-table-column label="最近测评" width="120" align="center">
          <template #default="{ row }">
            <RiskTag v-if="row.latestRiskLevel" :level="row.latestRiskLevel" size="small" />
            <span v-else class="xy-text-muted">未测评</span>
          </template>
        </el-table-column>

        <el-table-column label="操作" width="110" align="right">
          <template #default="{ row }">
            <el-button type="primary" link @click.stop="openProfile(row)">查看档案</el-button>
          </template>
        </el-table-column>

        <template #empty>
          <EmptyState
            compact
            title="没有匹配的学生"
            description="换一个姓名、手机号或学号试试。注意：这里只列**已注册账号**的学生，学籍库里尚未注册的学生不会出现在此页，覆盖率见班级总览。"
          />
        </template>
      </el-table>

      <div class="sl__pager">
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

    <!-- 档案抽屉 -->
    <el-drawer v-model="drawerVisible" size="640px" title="学生档案">
      <template v-if="student">
        <div class="sl__profile">
          <div class="sl__profile-main">
            <h2 class="sl__name">
              {{ student.realName }}
              <!-- 详情给的是完整手机号（列表里是掩码的）：辅导员要联系高危学生时用得上 -->
              <span class="sl__no">{{ student.phone }}</span>
            </h2>
            <p class="sl__meta">
              {{ student.college }} · {{ student.major }} · {{ student.className }}
              <!-- 学号只有存量账号才有，自助注册的学生为 null，没值就不显示 -->
              <span v-if="student.studentNo" class="sl__no">学号 {{ student.studentNo }}</span>
            </p>
          </div>
          <div class="sl__profile-side">
            <RiskTag v-if="latestRisk" :level="latestRisk" size="small" />
            <el-tag v-else type="info" size="small" effect="plain" round>暂无测评</el-tag>
          </div>
        </div>

        <el-alert
          v-if="hasCrisis"
          type="error"
          :closable="false"
          show-icon
          class="sl__crisis"
          title="该生历史测评中出现过危机条目阳性"
          description="请在本页核对记录时间，并到预警看板确认对应工单是否已完成处置。"
        />

        <div class="xy-card-title sl__records-title">
          测评记录
          <span class="xy-text-muted xy-text-sm">共 {{ records.length }} 条</span>
        </div>

        <el-skeleton v-if="detailLoading" :rows="5" animated />
        <EmptyState
          v-else-if="records.length === 0"
          compact
          title="该生尚未完成过测评"
          description="没有测评记录不代表没有风险，只代表系统还没有观测数据。"
        />
        <div v-else class="sl__table">
          <el-table :data="records" size="small">
          <el-table-column label="题包" min-width="170">
            <template #default="{ row }">
              <div class="sl__cell-stack">
                <span>{{ scaleName(row.scaleCode) }}</span>
                <span class="sl__sub">第 {{ row.level }} 级题包</span>
              </div>
            </template>
          </el-table-column>

          <el-table-column label="原始分" width="110" align="center">
            <template #default="{ row }">
              <span class="sl__score">{{ bankPercent(row) }}%</span>
              <span class="sl__sub sl__score-sub">粗分 {{ row.totalScore }}</span>
            </template>
          </el-table-column>

          <el-table-column label="结果" width="96" align="center">
            <template #default="{ row }">
              <RiskTag :level="row.riskLevel" size="small" />
            </template>
          </el-table-column>

          <el-table-column label="危机条目" width="90" align="center">
            <template #default="{ row }">
              <el-tag v-if="row.crisisFlag" type="danger" size="small" effect="dark">阳性</el-tag>
              <span v-else class="xy-text-muted">—</span>
            </template>
          </el-table-column>

          <el-table-column label="测评时间" width="150">
            <template #default="{ row }">
              <el-tooltip :content="formatDateTime(row.createTime)" placement="top">
                <span class="sl__sub">{{ fromNow(row.createTime) }}</span>
              </el-tooltip>
            </template>
          </el-table-column>
        </el-table>
          </div>

        <p class="sl__disclaimer">
          此处仅展示得分与等级。更详细的分级信息（维度得分、关键条目提示）
          属于分级披露范围，请在预警看板中查看。
        </p>
      </template>

      <template #footer>
        <el-button @click="drawerVisible = false">关闭</el-button>
      </template>
    </el-drawer>
  </div>
</template>

<style scoped>
.sl__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 20px;
  margin-bottom: 20px;
  flex-wrap: wrap;
}

.sl__count {
  display: flex;
  align-items: baseline;
  gap: 6px;
  padding: 10px 18px;
  background: var(--xy-surface);
  border-radius: var(--xy-radius);
  box-shadow: var(--xy-shadow-sm);
}

.sl__count-value {
  font-size: 22px;
  font-weight: 700;
  color: var(--xy-primary-dark);
  font-variant-numeric: tabular-nums;
}

.sl__count-label {
  font-size: 12.5px;
  color: var(--xy-text-muted);
}

.sl__filters {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  padding: 16px 20px;
  margin-bottom: 16px;
}

.sl__search {
  width: 260px;
}

.sl__filter-note {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  margin-left: auto;
  font-size: 11.5px;
  color: var(--xy-text-placeholder);
}

.sl__back {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  font-size: 12.5px;
  color: var(--xy-primary);
  text-decoration: none;
}

.sl__back:hover {
  text-decoration: underline;
}

.sl__table {
  padding: 8px 20px 20px;
}

.sl__table :deep(.el-table__row) {
  cursor: pointer;
}

.sl__cell-stack {
  display: flex;
  flex-direction: column;
  line-height: 1.4;
}

.sl__sub {
  font-size: 11.5px;
  color: var(--xy-text-placeholder);
}

.sl__pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 16px;
}

/* ── 抽屉 ── */
.sl__profile {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  padding-bottom: 16px;
  border-bottom: 1px dashed var(--xy-border);
  margin-bottom: 16px;
}

.sl__name {
  font-size: 19px;
  font-weight: 700;
  color: var(--xy-text);
  margin-bottom: 5px;
}

.sl__no {
  margin-left: 6px;
  font-size: 12.5px;
  font-weight: 400;
  color: var(--xy-text-placeholder);
  font-variant-numeric: tabular-nums;
}

.sl__meta {
  font-size: 12.5px;
  color: var(--xy-text-muted);
}

.sl__crisis {
  margin-bottom: 16px;
  border-radius: var(--xy-radius);
}

.sl__records-title {
  margin-bottom: 12px;
}

.sl__score {
  display: block;
  font-size: 15px;
  font-weight: 600;
  color: var(--xy-text);
  font-variant-numeric: tabular-nums;
}

.sl__score-sub {
  display: block;
}

.sl__disclaimer {
  margin-top: 16px;
  font-size: 11.5px;
  line-height: 1.8;
  color: var(--xy-text-placeholder);
}

@media (max-width: 900px) {
  .sl__search {
    width: 100%;
  }

  .sl__filter-note {
    margin-left: 0;
  }
}

/**
 * 手机端（< 640px）。
 *
 * 这一页有两张 el-table（未测评名单、最近测评），列数都不少。
 * 不换成卡片列表：辅导员在手机上进来基本只做"看一眼有没有漏人"，
 * 表格一行一人比卡片更省滚动。这里只把字号和内边距收窄，
 * 并让表格自己横向滚动（el-table 默认就有），避免列被压到只剩省略号。
 */
@media (max-width: 640px) {
  .sl__table :deep(.el-table) {
    font-size: 13px;
  }

  .sl__table :deep(.el-table .cell) {
    padding: 0 6px;
  }

  .sl__table :deep(.el-table th > .cell) {
    font-size: 12.5px;
    white-space: nowrap;
  }
}
</style>
