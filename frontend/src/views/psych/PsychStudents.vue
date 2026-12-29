<script setup>
import { computed, onMounted, ref } from 'vue'
import {
  claimReferral,
  getMyReferrals,
  progressReferral,
  rejectReferral,
  resolveReferral,
} from '@/api/referral'
import RiskTag from '@/components/common/RiskTag.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import { formatDate, fromNow } from '@/utils/format'
import { ElMessage } from 'element-plus'

/**
 * 学生状态（任务11："实时看被推送学生状态 + 任务进度"）。
 *
 * ── 为什么是"一个人一张卡"，不是一张表 ──
 * 辅导员端是表格（几十上百条，要扫）。心理老师这边是**几个到十几个学生**，
 * 每个人有来龙去脉（谁推的、为什么推、我跟到哪了、他约了几点），
 * 表格把这些压成一行，反而要来回点开。所以用卡片：左栏状态、右栏时间线。
 *
 * ── "实时"到什么程度 ──
 * 这一页每 60 秒自动刷新一次（见 POLL_MS），但**不显示转圈的加载条**：
 * 老师正在写跟进记录时，如果整页突然闪一下、输入框失焦，是不可接受的。
 * 所以刷新时只更新数据，不打断任何正在进行的输入。
 * 另外"状态"这个词在这里有两层意思：推送单的状态（接单/跟进/结案）
 * 和学生的预约是否已确认。两张卡里都显示，因为它们决定老师下一步做什么。
 */

const POLL_MS = 60000

const loading = ref(true)
const rows = ref([])
const filter = ref('active')

/**
 * 学院筛选（用户 2026-11-19：「心理老师可以按照学院筛选对应学生」）。
 *
 * 放在前端做而不是加后端参数：数据源是「推给我的单」，一个老师手里
 * 就几个到几十条，全量已经在内存里了。加后端参数会让"进行中里筛某学院"
 * 和"已结案里筛某学院"变成两次请求，而两次请求之间数据还可能变（60 秒轮询）。
 */
const college = ref('')
let timer = null

/** 下拉选项只来自真实存在的单，不列一堆永远是 0 的学院 */
const collegeOptions = computed(() => {
  const set = new Set()
  for (const r of rows.value) {
    if (r.college) set.add(r.college)
  }
  return [...set].sort((a, b) => a.localeCompare(b, 'zh-CN'))
})

const shown = computed(() => {
  let list
  if (filter.value === 'active') list = rows.value.filter((r) => r.status === 'pending' || r.status === 'following')
  else if (filter.value === 'done') list = rows.value.filter((r) => r.status === 'resolved')
  else list = rows.value.filter((r) => r.status === 'rejected')
  return college.value ? list.filter((r) => r.college === college.value) : list
})

const counts = computed(() => ({
  active: rows.value.filter((r) => r.status === 'pending' || r.status === 'following').length,
  done: rows.value.filter((r) => r.status === 'resolved').length,
  rejected: rows.value.filter((r) => r.status === 'rejected').length,
}))

/** 每条单自己的输入草稿，key=referral.id，刷新时不覆盖已输入内容 */
const drafts = ref({})
const busy = ref({})

onMounted(async () => {
  await load(true)
  timer = setInterval(() => load(false), POLL_MS)
})

function draftOf(id) {
  if (!drafts.value[id]) drafts.value[id] = { progress: '', note: '' }
  return drafts.value[id]
}

/** silent=true 时不显示骨架屏（首屏才显示） */
async function load(silent) {
  if (!silent) {
    // 静默刷新：只拉数据，不动 loading
  } else {
    loading.value = true
  }
  try {
    const list = (await getMyReferrals()) ?? []
    // 静默刷新时把正在输入的草稿按 id 合并回去 —— 绝不能因为轮询把老师写了一半的话冲掉
    const keep = { ...drafts.value }
    rows.value = list.map((r) => {
      if (keep[r.id]) {
        keep[r.id] = {
          progress: keep[r.id].progress || r.progress || '',
          note: keep[r.id].note || r.handleNote || '',
        }
      }
      return r
    })
    drafts.value = keep
  } finally {
    loading.value = false
  }
}

async function claim(row) {
  busy.value[row.id] = true
  try {
    await claimReferral(row.id)
    ElMessage.success('已接单')
    await load(false)
  } catch (e) {
    /* 接口层已提示 */
  } finally {
    busy.value[row.id] = false
  }
}

async function saveProgress(row) {
  const d = draftOf(row.id)
  if (!d.progress.trim()) {
    ElMessage.warning('先写一句进展，比如"已电话联系，约了周四面谈"')
    return
  }
  busy.value[row.id] = true
  try {
    await progressReferral(row.id, { progress: d.progress.trim() })
    ElMessage.success('已记录')
    await load(false)
  } catch (e) {
    /* 接口层已提示 */
  } finally {
    busy.value[row.id] = false
  }
}

async function finish(row, resolved) {
  const d = draftOf(row.id)
  busy.value[row.id] = true
  try {
    if (resolved) {
      await resolveReferral(row.id, { note: d.note.trim() })
      ElMessage.success('已结案')
    } else {
      await rejectReferral(row.id, { note: d.note.trim() })
      ElMessage.success('已退回给辅导员')
    }
    await load(false)
  } catch (e) {
    /* 接口层已提示 */
  } finally {
    busy.value[row.id] = false
  }
}

function statusType(status) {
  if (status === 'pending') return 'danger'
  if (status === 'following') return 'warning'
  if (status === 'resolved') return 'success'
  return 'info'
}
</script>

<template>
  <div class="xy-page">
    <div class="pst__head">
      <div>
        <h1 class="xy-page-title">学生状态</h1>
        <p class="xy-page-desc">
          辅导员推给你的高危学生都在这里。接单后你可以记录进展，直到结案或退回。
        </p>
      </div>
      <div class="pst__filters">
        <el-select
          v-if="collegeOptions.length > 1"
          v-model="college"
          clearable
          placeholder="全部学院"
          class="pst__college"
        >
          <el-option v-for="c in collegeOptions" :key="c" :label="c" :value="c" />
        </el-select>
        <el-radio-group v-model="filter">
          <el-radio-button value="active">进行中（{{ counts.active }}）</el-radio-button>
          <el-radio-button value="done">已结案（{{ counts.done }}）</el-radio-button>
          <el-radio-button value="rejected">已退回（{{ counts.rejected }}）</el-radio-button>
        </el-radio-group>
      </div>
    </div>

    <div v-loading="loading && rows.length === 0" class="pst__list">
      <article v-for="row in shown" :key="row.id" class="pst__card xy-card">
        <!-- 左栏：这个人是谁、什么情况 -->
        <div class="pst__left">
          <div class="pst__who">
            <span class="pst__name">{{ row.studentName }}</span>
            <RiskTag :level="row.riskLevel" size="small" />
            <el-tag size="small" effect="plain" :type="statusType(row.status)">
              {{ row.statusText }}
            </el-tag>
          </div>
          <p class="pst__meta">
            {{ row.college }} · {{ row.grade }} 级 · {{ row.className }}
          </p>

          <dl class="pst__facts">
            <dt>推送人</dt>
            <dd>
              {{ row.counselorName || '—' }}
              <!-- 用户 2026-11-19：心理老师要能看到推过来的这位学生的老师信息。
                   只给姓名时，想确认"这孩子是不是他班上的""他之前怎么跟进的"
                   还得回辅导员列表里搜人 —— 一条推送单本来就该自带"该找谁问" -->
              <span v-if="row.counselorCollege" class="pst__sub">· {{ row.counselorCollege }}</span>
              <a
                v-if="row.counselorPhone"
                class="pst__phone"
                :href="`tel:${row.counselorPhone}`"
              >{{ row.counselorPhone }}</a>
            </dd>
            <dt>推送时间</dt>
            <dd>{{ formatDate(row.createTime) }}</dd>
            <dt v-if="row.reason">推送说明</dt>
            <dd v-if="row.reason" class="pst__words">「{{ row.reason }}」</dd>
            <dt v-if="row.bookingLabel">学生已约</dt>
            <dd v-if="row.bookingLabel">
              {{ row.bookingLabel }}
              <span class="pst__sub">· {{ row.bookingStatusText }}</span>
            </dd>
          </dl>

          <p v-if="row.waitingDays > 0 && row.status === 'pending'" class="pst__wait">
            已等待 {{ row.waitingDays }} 天
          </p>
        </div>

        <!-- 右栏：我做了什么 -->
        <div class="pst__right">
          <div v-if="row.status === 'pending'" class="pst__action-row">
            <p class="pst__hint">这条还没有人接。接单后它就出现在你的名下。</p>
            <el-button
              type="primary"
              :loading="busy[row.id]"
              @click="claim(row)"
            >
              接单
            </el-button>
          </div>

          <template v-else>
            <label class="pst__label">跟进进展</label>
            <el-input
              v-model="draftOf(row.id).progress"
              type="textarea"
              :rows="2"
              maxlength="500"
              show-word-limit
              placeholder="例如：已电话联系，约了周四下午面谈"
              :disabled="row.status !== 'following'"
            />
            <div v-if="row.status === 'following'" class="pst__action-row pst__action-row--tight">
              <el-button size="small" :loading="busy[row.id]" @click="saveProgress(row)">
                记录进展
              </el-button>
            </div>

            <label class="pst__label pst__label--gap">结案 / 退回说明</label>
            <el-input
              v-model="draftOf(row.id).note"
              type="textarea"
              :rows="2"
              maxlength="500"
              show-word-limit
              placeholder="结案写结论；退回写为什么不需要中心介入"
              :disabled="row.status !== 'following'"
            />
            <div v-if="row.status === 'following'" class="pst__action-row pst__action-row--tight">
              <el-button
                size="small"
                type="success"
                plain
                :loading="busy[row.id]"
                @click="finish(row, true)"
              >
                结案
              </el-button>
              <el-button
                size="small"
                plain
                :loading="busy[row.id]"
                @click="finish(row, false)"
              >
                退回给辅导员
              </el-button>
            </div>

            <div v-if="row.status !== 'following'" class="pst__closed">
              <p v-if="row.handleNote" class="pst__words">「{{ row.handleNote }}」</p>
              <p class="pst__meta">
                处理时间 {{ formatDate(row.handleTime) }} · 距今 {{ fromNow(row.handleTime) }}
              </p>
            </div>
          </template>
        </div>
      </article>

      <EmptyState
        v-if="!loading && shown.length === 0"
        :title="filter === 'active' ? '没有进行中的学生' : '这一栏是空的'"
        description="辅导员推送高危学生后，这里会出现他们的卡片。"
      />
    </div>
  </div>
</template>

<style scoped>
.pst__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 18px;
  flex-wrap: wrap;
}

/* 筛选区：学院下拉 + 状态切换挤在一起。
   860px 以下换行时它们仍要保持成组，否则下拉会单独占一行、离标题很远 */
.pst__filters {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.pst__college {
  width: 150px;
}

.pst__list {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

/* 一卡两栏：左边是"情况"，右边是"我做什么"。
   用 grid 而不是 flex 是因为左栏宽度要固定些（1.1fr），
   否则长名字会把右栏的输入框挤窄 */
.pst__card {
  display: grid;
  grid-template-columns: minmax(0, 1.05fr) minmax(0, 1fr);
  gap: 24px;
}

@media (max-width: 860px) {
  .pst__card {
    grid-template-columns: 1fr;
    gap: 14px;
  }
}

.pst__left {
  min-width: 0;
}

.pst__who {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 4px;
}

.pst__name {
  font-size: 15px;
  font-weight: 600;
  color: var(--xy-text);
}

.pst__meta {
  margin: 0;
  font-size: 12px;
  color: var(--xy-text-muted);
  line-height: 1.7;
}

.pst__facts {
  display: grid;
  grid-template-columns: 72px 1fr;
  gap: 6px 10px;
  margin: 12px 0 0;
  font-size: 12.5px;
}

.pst__facts dt {
  color: var(--xy-text-placeholder);
}

.pst__facts dd {
  margin: 0;
  color: var(--xy-text-secondary);
  min-width: 0;
}

/* 别人写的原话：引号 + 稍深一档，和系统元信息区分开 */
.pst__words {
  color: var(--xy-text) !important;
  line-height: 1.65;
}

.pst__sub {
  color: var(--xy-text-placeholder);
}

/* 辅导员电话：手机上点一下直接拨号（tel: 链接），
   桌面端就是个普通可点的号码 —— 心理老师最常见的下一步是打过去问两句 */
.pst__phone {
  margin-left: 6px;
  color: var(--xy-primary);
  text-decoration: none;
  font-variant-numeric: tabular-nums;
}

.pst__phone:hover {
  text-decoration: underline;
}

.pst__wait {
  margin: 10px 0 0;
  font-size: 12px;
  color: var(--xy-risk-crisis);
  font-weight: 600;
}

/* 右栏顶部对齐、内部间距统一；border-left 把"情况"和"动作"分开 */
.pst__right {
  min-width: 0;
  padding-left: 24px;
  border-left: 1px solid var(--xy-border);
}

@media (max-width: 860px) {
  .pst__right {
    padding-left: 0;
    border-left: none;
    border-top: 1px solid var(--xy-border);
    padding-top: 14px;
  }
}

.pst__label {
  display: block;
  margin-bottom: 6px;
  font-size: 12.5px;
  font-weight: 600;
  color: var(--xy-text-secondary);
}

.pst__label--gap {
  margin-top: 14px;
}

.pst__action-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-top: 8px;
  flex-wrap: wrap;
}

.pst__action-row--tight {
  justify-content: flex-start;
  margin-top: 8px;
}

.pst__hint {
  margin: 0;
  font-size: 12.5px;
  color: var(--xy-text-muted);
  line-height: 1.7;
}

.pst__closed {
  margin-top: 4px;
  padding-top: 12px;
  border-top: 1px dashed var(--xy-border);
}

.pst__closed p {
  margin: 0 0 4px;
  font-size: 12.5px;
  line-height: 1.7;
}
</style>