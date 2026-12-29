<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import {
  completeBooking,
  confirmBooking,
  getPsychBookings,
  markNoShow,
} from '@/api/booking'
import EmptyState from '@/components/common/EmptyState.vue'
import { formatDate } from '@/utils/format'
import { ElMessage } from 'element-plus'

/**
 * 预约管理（任务10）。
 *
 * ── 只有一张列表，没有"日历视图" ──
 * 排班（开放哪些时段）在「我的排班」页做；这一页回答的是
 * "谁约了我、我要不要确认/记完成/记爽约"。
 * 把两者混在一张日历上，会让"我要做的动作"藏在格子里，
 * 而心理老师一整天下来最不想做的事就是在格子里找按钮。
 *
 * ── 三个动作的含义必须写清楚 ──
 * 确认 / 完成 / 爽约 看起来都是"改个状态"，但对学生端的含义完全不同：
 *   - 确认  → 学生看到"已确认"，会真的来；
 *   - 完成  → 这次谈完了，时段释放（记录的是"这次发生了"）；
 *   - 爽约  → 学生没来。**千万不要和取消混在一起**，
 *             爽约是事实记录，取消是学生主动放弃，两者在统计里的意义相反。
 * 所以按钮文案不用"标记"这类含糊词，直接用动词。
 */

const loading = ref(false)
const rows = ref([])
const tab = ref('active')

/**
 * 手机端（< 640px）用卡片列表替代表格。
 *
 * ⚠️ 为什么不用 el-table 自己横向滚动：
 *    表格有 6 列、并且左右两列都 `fixed`，「学生」那列里有姓名 + 学院年级班级 +
 *    学号电话三行文字，横向滚动时 fixed 列会把可视区挤到只剩一百多像素，
 *    操作按钮永远在屏幕外 —— 老师在手机上根本点不到"确认"。
 *    卡片列表把这些信息竖着摞起来，一屏一张，拇指就能点到按钮。
 *
 * 判据是 matchMedia 而不是 reactive 的 innerWidth：
 * 这段只影响渲染形态，用一次性的媒体查询监听即可，不需要跟着每个像素重算。
 */
const isPhone = ref(false)
let mql = null
function onMql(e) {
  isPhone.value = e.matches
}
onMounted(() => {
  mql = window.matchMedia('(max-width: 640px)')
  isPhone.value = mql.matches
  mql.addEventListener('change', onMql)
})
onBeforeUnmount(() => {
  mql?.removeEventListener('change', onMql)
})

/** 活跃单（待确认 + 已确认）；结案的历史单另一个 tab */
const active = computed(() => rows.value.filter((r) => r.status === 0 || r.status === 1))
const history = computed(() => rows.value.filter((r) => r.status >= 2))

const shown = computed(() => (tab.value === 'active' ? active.value : history.value))

const pendingCount = computed(() => rows.value.filter((r) => r.status === 0).length)

onMounted(load)

async function load() {
  loading.value = true
  try {
    rows.value = (await getPsychBookings()) ?? []
  } finally {
    loading.value = false
  }
}

async function act(fn, row, text) {
  try {
    await fn(row.id)
    ElMessage.success(text)
    load()
  } catch (e) {
    /* 接口层已提示 */
  }
}

function statusType(status) {
  if (status === 0) return 'warning'
  if (status === 1) return 'success'
  if (status === 2) return 'info'
  if (status === 3) return 'info'
  return 'danger'
}
</script>

<template>
  <div class="xy-page">
    <div class="pbk__head">
      <div>
        <h1 class="xy-page-title">预约管理</h1>
        <p class="xy-page-desc">
          学生约的时段需要你确认；确认之后学生端会显示「已确认」。
        </p>
      </div>
      <el-button plain @click="load">
        <el-icon><Refresh /></el-icon>刷新
      </el-button>
    </div>

    <div class="pbk__tabs">
      <el-radio-group v-model="tab">
        <el-radio-button value="active">
          待处理
          <span v-if="pendingCount" class="pbk__badge">{{ pendingCount }}</span>
        </el-radio-button>
        <el-radio-button value="history">历史（{{ history.length }}）</el-radio-button>
      </el-radio-group>
    </div>

    <div v-if="!isPhone" class="xy-card">
      <el-table v-loading="loading" :data="shown" row-key="id">
        <el-table-column label="时间" width="180" fixed="left">
          <template #default="{ row }">
            <div class="pbk__when">
              <span class="pbk__date">{{ row.date }}</span>
              <span class="pbk__time">{{ row.label?.replace(/^周.\s*/, '') }}</span>
            </div>
          </template>
        </el-table-column>

        <el-table-column label="学生" min-width="240">
          <template #default="{ row }">
            <div class="pbk__stu">
              <span class="xy-bold">{{ row.studentName }}</span>
              <el-tag v-if="row.warningId" size="small" type="danger" effect="plain">
                来自高危推送
              </el-tag>
            </div>
            <div class="pbk__meta">
              {{ row.studentCollege }} · {{ row.studentGrade }} 级 · {{ row.studentClassName }}
            </div>
            <!-- 优化12：老师要能在见面前认出是谁。学号与电话只在老师端下发 -->
            <div v-if="row.studentNo || row.studentPhone" class="pbk__meta pbk__contact">
              <span v-if="row.studentNo">学号 {{ row.studentNo }}</span>
              <span v-if="row.studentPhone">{{ row.studentNo ? ' · ' : '' }}{{ row.studentPhone }}</span>
            </div>
          </template>
        </el-table-column>

        <el-table-column label="想聊的事" min-width="220">
          <template #default="{ row }">
            <span v-if="row.topic">「{{ row.topic }}」</span>
            <span v-else class="xy-text-muted">没写</span>
          </template>
        </el-table-column>

        <el-table-column label="状态" width="110" align="center">
          <template #default="{ row }">
            <el-tag size="small" effect="plain" :type="statusType(row.status)">
              {{ row.statusText }}
            </el-tag>
          </template>
        </el-table-column>

        <el-table-column label="下单时间" width="120">
          <template #default="{ row }">{{ formatDate(row.createTime) }}</template>
        </el-table-column>

        <el-table-column label="操作" width="230" align="right" fixed="right">
          <template #default="{ row }">
            <el-button
              v-if="row.canConfirm"
              size="small"
              type="primary"
              plain
              @click="act(confirmBooking, row, '已确认')"
            >
              确认
            </el-button>
            <el-button
              v-if="row.canComplete"
              size="small"
              type="success"
              plain
              @click="act(completeBooking, row, '已记为完成')"
            >
              完成
            </el-button>
            <el-button
              v-if="row.canNoShow"
              size="small"
              type="warning"
              plain
              @click="act(markNoShow, row, '已记为爽约')"
            >
              爽约
            </el-button>
            <span
              v-if="!row.canConfirm && !row.canComplete && !row.canNoShow"
              class="xy-text-muted xy-text-sm"
            >
              —
            </span>
          </template>
        </el-table-column>

        <template #empty>
          <EmptyState
            compact
            :title="tab === 'active' ? '没有待处理的预约' : '还没有历史记录'"
            description="学生端「预约老师」里看到你开放的时段就能下单。"
          />
        </template>
      </el-table>
    </div>

    <!-- 手机端卡片列表：一屏一张，不需要横向滚动 -->
    <div v-else v-loading="loading" class="pbk__cards">
      <EmptyState
        v-if="!shown.length"
        :title="tab === 'active' ? '没有待处理的预约' : '还没有历史记录'"
        description="学生端「预约老师」里看到你开放的时段就能下单。"
      />
      <div v-for="row in shown" :key="row.id" class="pbk__card xy-card">
        <div class="pbk__card-head">
          <div class="pbk__when">
            <span class="pbk__date">{{ row.date }}</span>
            <span class="pbk__time">{{ row.label?.replace(/^周.\s*/, '') }}</span>
          </div>
          <el-tag size="small" effect="plain" :type="statusType(row.status)">
            {{ row.statusText }}
          </el-tag>
        </div>

        <div class="pbk__card-stu">
          <span class="xy-bold">{{ row.studentName }}</span>
          <el-tag v-if="row.warningId" size="small" type="danger" effect="plain">
            来自高危推送
          </el-tag>
        </div>
        <div class="pbk__meta">
          {{ row.studentCollege }} · {{ row.studentGrade }} 级 · {{ row.studentClassName }}
        </div>
        <div v-if="row.studentNo || row.studentPhone" class="pbk__meta pbk__contact">
          <span v-if="row.studentNo">学号 {{ row.studentNo }}</span>
          <span v-if="row.studentPhone">{{ row.studentNo ? ' · ' : '' }}{{ row.studentPhone }}</span>
        </div>

        <div class="pbk__card-topic">
          <span v-if="row.topic">「{{ row.topic }}」</span>
          <span v-else class="xy-text-muted">没写想聊的事</span>
        </div>

        <!-- 动作按钮铺满整行，拇指够得到 -->
        <div v-if="row.canConfirm || row.canComplete || row.canNoShow" class="pbk__card-actions">
          <el-button
            v-if="row.canConfirm"
            size="small"
            type="primary"
            plain
            @click="act(confirmBooking, row, '已确认')"
          >
            确认
          </el-button>
          <el-button
            v-if="row.canComplete"
            size="small"
            type="success"
            plain
            @click="act(completeBooking, row, '已记为完成')"
          >
            完成
          </el-button>
          <el-button
            v-if="row.canNoShow"
            size="small"
            type="info"
            plain
            @click="act(markNoShow, row, '已记为爽约')"
          >
            爽约
          </el-button>
        </div>
        <div v-else class="pbk__card-actions">
          <span class="xy-text-muted xy-text-sm">—</span>
        </div>
      </div>
    </div>

    <div class="pbk__legend xy-card">
      <h3 class="pbk__legend-title">几个动作的区别</h3>
      <ul class="pbk__legend-list">
        <li><strong>确认</strong>：学生端变成「已确认」，说明这次一定会来。</li>
        <li><strong>完成</strong>：谈完了，记一次完成，时段自动释放给下一位。</li>
        <li>
          <strong>爽约</strong>：学生没来。它和「学生自己取消」在统计里不是一回事 ——
          爽约记录的是事实，取消是学生的选择，两者请分开记。
        </li>
      </ul>
    </div>
  </div>
</template>

<style scoped>
.pbk__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 18px;
  flex-wrap: wrap;
}

.pbk__tabs {
  margin-bottom: 12px;
}

.pbk__badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 16px;
  height: 16px;
  margin-left: 4px;
  padding: 0 4px;
  border-radius: 8px;
  background: var(--xy-risk-crisis);
  color: #fff;
  font-size: 11px;
  line-height: 1;
}

.pbk__when {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.pbk__date {
  font-size: 13px;
  font-variant-numeric: tabular-nums;
  color: var(--xy-text);
}

.pbk__time {
  font-size: 12px;
  color: var(--xy-text-muted);
  font-variant-numeric: tabular-nums;
}

.pbk__stu {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.pbk__meta {
  margin-top: 2px;
  font-size: 11.5px;
  color: var(--xy-text-muted);
}

/* 学号/电话：老师见面前用来认人，比院系班级更具体，所以给它更实的颜色 */
.pbk__contact {
  font-variant-numeric: tabular-nums;
  color: var(--xy-text);
}

.pbk__legend {
  margin-top: 16px;
}

.pbk__legend-title {
  margin: 0 0 8px;
  font-size: 13.5px;
  font-weight: 600;
  color: var(--xy-text);
}

.pbk__legend-list {
  margin: 0;
  padding-left: 18px;
  font-size: 12.5px;
  line-height: 1.9;
  color: var(--xy-text-secondary);
}

/**
 * 手机端预约管理。
 *
 * 这张表有六列（时间 180 + 学生 240 + 聊的事 220 + 状态 110 + 下单 120 + 操作 230），
 * 在 390px 屏上横着要滑将近三屏。模板里已经把"时间"和"操作"两列 fixed 住
 * （左边知道是哪个时段，右边随时能点确认），这里再把切换按钮铺满一行。
 *
 * 不改成卡片流：这一页的核心动作是"批量确认/完成"，表格比卡片适合扫读；
 * 而且课程设计里老师会一次看十几个预约，滚动比翻卡片快。
 */
@media (max-width: 860px) {
  .pbk__head {
    flex-direction: column;
    align-items: stretch;
    gap: 12px;
  }

  .pbk__head :deep(.el-radio-group) {
    width: 100%;
    display: flex;
  }

  .pbk__head :deep(.el-radio-button) {
    flex: 1;
  }

  .pbk__head :deep(.el-radio-button__inner) {
    width: 100%;
    padding-inline: 4px;
  }
}

/* ── 手机端卡片列表（< 640px） ── */
.pbk__cards {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.pbk__card {
  padding: 14px 16px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.pbk__card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding-bottom: 8px;
  border-bottom: 1px solid var(--xy-border, #eef1f5);
}

.pbk__card-stu {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 15px;
}

.pbk__card-topic {
  font-size: 13px;
  line-height: 1.7;
  color: var(--xy-text);
}

.pbk__card-actions {
  display: flex;
  gap: 8px;
  padding-top: 4px;
}

/* 三个按钮等宽铺满：手机上拇指够得到，不用来回瞄 */
.pbk__card-actions :deep(.el-button) {
  flex: 1;
  margin-left: 0;
}
</style>