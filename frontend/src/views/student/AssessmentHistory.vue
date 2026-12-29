<script setup>
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { getHistory } from '@/api/assessment'
import RiskTag from '@/components/common/RiskTag.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import { LEVEL_BANKS } from '@/utils/scoring'
import { formatDateTime } from '@/utils/format'

/**
 * 历史测评列表。
 *
 * 按「一次测评」归组而不是按「一行记录」列：后端 assessment_record 是一行一题包，
 * 一次走完三级会落 21 行。直接把原始行铺出来，用户会看到二十多条内容相近的记录，
 * 以为自己做过了二十多次测评。
 */

const router = useRouter()

const loading = ref(true)
const list = ref([])
const total = ref(0)
const page = ref(1)
const size = ref(10)

async function load() {
  loading.value = true
  try {
    const data = await getHistory({ page: page.value, size: size.value })
    list.value = data.records || []
    total.value = data.total || 0
  } catch {
    list.value = []
    total.value = 0
  } finally {
    loading.value = false
  }
}

onMounted(load)

function onPageChange(next) {
  page.value = next
  load()
}

function goDetail(row) {
  router.push({ name: 'assessment-result', params: { sessionId: row.sessionId } })
}

function goAssessment() {
  router.push({ name: 'student-assessment' })
}

/**
 * 一次测评做了几级：题包编码是 "L2-A 焦虑与压力" 这种，取第二位的级别数字。
 * 不用「几张量表」这个说法了 —— 13 维体系下它不再是对学生有意义的单位。
 */
function levelSummary(codes) {
  const levels = new Set()
  for (const code of codes || []) {
    const lv = LEVEL_BANKS[1].includes(code) ? 1 : LEVEL_BANKS[2].includes(code) ? 2 : 3
    levels.add(lv)
  }
  if (levels.size === 0) return ''
  const top = Math.max(...levels)
  return top >= 2 ? `完成到第 ${top} 级` : '仅完成一级筛查'
}
</script>

<template>
  <div class="xy-page">
    <h1 class="xy-page-title">测评记录</h1>
    <p class="xy-page-desc">你在此平台的全部测评记录，点击任意一条可回看完整报告。</p>

    <el-skeleton v-if="loading" :rows="6" animated class="xy-card" />

    <div v-else-if="list.length === 0" class="xy-card">
      <EmptyState
        title="还没有测评记录"
        description="完成一次测评后，这里会按时间倒序列出你的全部报告。"
        action-text="去测评"
        @action="goAssessment"
      />
    </div>

    <template v-else>
      <div class="history__list">
        <article
          v-for="row in list"
          :key="row.sessionId"
          class="history__item"
          @click="goDetail(row)"
        >
          <div class="history__date">
            <span class="history__date-day">
              {{ formatDateTime(row.createTime).slice(5, 10) }}
            </span>
            <span class="history__date-time">
              {{ formatDateTime(row.createTime).slice(11) }}
            </span>
          </div>

          <div class="history__main">
            <div class="history__main-top">
              <span class="history__scales">{{ levelSummary(row.scales) }}</span>
              <RiskTag :level="row.riskLevel" size="small" />
            </div>
            <p class="history__meta">
              {{ row.scales?.length || 0 }} 个题包 ·
              {{ formatDateTime(row.createTime) }}
            </p>
          </div>

          <el-icon class="history__arrow"><ArrowRight /></el-icon>
        </article>
      </div>

      <div class="history__pager">
        <el-pagination
          layout="prev, pager, next, total"
          :total="total"
          :current-page="page"
          :page-size="size"
          background
          @current-change="onPageChange"
        />
      </div>
    </template>
  </div>
</template>

<style scoped>
.history__list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.history__item {
  display: flex;
  align-items: center;
  gap: 18px;
  padding: 16px 20px;
  background: var(--xy-surface);
  border-radius: var(--xy-radius);
  box-shadow: var(--xy-shadow-sm);
  cursor: pointer;
  border: 1px solid transparent;
  transition: all 0.18s ease;
}

.history__item:hover {
  border-color: var(--xy-primary-lighter);
  box-shadow: var(--xy-shadow);
  transform: translateX(2px);
}

.history__date {
  flex: none;
  width: 78px;
  display: flex;
  flex-direction: column;
  align-items: center;
  padding-right: 18px;
  border-right: 1px solid var(--xy-border);
}

.history__date-day {
  font-size: 15px;
  font-weight: 600;
  color: var(--xy-text);
  font-variant-numeric: tabular-nums;
}

.history__date-time {
  font-size: 11px;
  color: var(--xy-text-placeholder);
  font-variant-numeric: tabular-nums;
}

.history__main {
  flex: 1;
  min-width: 0;
}

.history__main-top {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 4px;
}

.history__scales {
  font-size: 14px;
  font-weight: 600;
  color: var(--xy-text);
}

.history__meta {
  font-size: 12px;
  color: var(--xy-text-muted);
}

.history__arrow {
  color: var(--xy-text-placeholder);
  flex: none;
}

.history__pager {
  display: flex;
  justify-content: center;
  margin-top: 22px;
}
</style>
