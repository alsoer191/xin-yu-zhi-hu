<script setup>
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import BaseChart from '@/components/chart/BaseChart.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import RiskTag from '@/components/common/RiskTag.vue'
import { getAnnualReport } from '@/api/annual'

/**
 * 年度个人心理年报（任务6）。
 *
 * ── 这一页的定位 ──
 * 不是"数据看板"：辅导员那边已经有全校大屏了。这是**写给学生自己看的**，
 * 一年翻一次，回答"这一年我的状态发生了什么变化"。
 * 所以默认落在今年的数据上，但允许往回翻（学生想看去年）。
 *
 * ── 三条阅读上的取舍 ──
 * 1. **先说结论，再给证据**：顶部一句总览（做了几次、打卡几天），
 *    然后才是曲线和维度变化表。没人愿意自己在图表里找重点。
 * 2. **没打卡的月份是断的，不是 0**。折线用 connectNulls:false——
 *    某个月没记录和"那个月很糟"是两回事，画成 0 是在诬陷那个月。
 * 3. **变化用文字说，不用箭头堆**。「变轻了 / 变重了 / 基本持平」，
 *    并且明确写"这是提醒，不是判决"。
 */

const loading = ref(false)
const report = ref(null)
const year = ref(new Date().getFullYear())

const years = computed(() => {
  const now = new Date().getFullYear()
  // 只给最近 4 年：更早的学年对应关系已经没有意义了
  return [now, now - 1, now - 2, now - 3]
})

/** 打卡折线：x 轴 12 个月，y 轴倒过来（1 = 状态良好在最上面） */
const moodOption = computed(() => {
  const data = report.value?.moodByMonth || []
  return {
    grid: { left: 34, right: 16, top: 26, bottom: 26 },
    tooltip: {
      trigger: 'axis',
      formatter: (p) => {
        const item = p[0]
        if (item.value == null) return `${item.axisValue}<br/>这个月没有记录`
        return `${item.axisValue}<br/>平均 ${item.value} 级`
      },
    },
    xAxis: {
      type: 'category',
      data: ['1月', '2月', '3月', '4月', '5月', '6月', '7月', '8月', '9月', '10月', '11月', '12月'],
      axisLine: { lineStyle: { color: '#e2ded8' } },
      axisLabel: { color: '#8d867e', fontSize: 11 },
      axisTick: { show: false },
    },
    yAxis: {
      type: 'value',
      min: 1,
      max: 5,
      inverse: true,
      interval: 1,
      axisLabel: {
        color: '#8d867e',
        fontSize: 11,
        formatter: (v) => ['良好', '平稳', '烦躁', '低落', '不适'][v - 1] || '',
      },
      splitLine: { lineStyle: { color: '#f0ece7' } },
    },
    series: [
      {
        type: 'line',
        smooth: 0.3,
        symbol: 'circle',
        symbolSize: 6,
        connectNulls: false,
        data: data,
        itemStyle: { color: '#7b8fc7' },
        lineStyle: { width: 2, color: '#7b8fc7' },
        areaStyle: { color: 'rgba(123, 143, 199, 0.12)' },
      },
    ],
  }
})

async function load() {
  loading.value = true
  try {
    // 年报页不自动生成 AI 段：那是按次计费的，让学生主动点
    report.value = await getAnnualReport(year.value, false)
  } catch {
    report.value = null
  } finally {
    loading.value = false
  }
}

const aiLoading = ref(false)

/** 单独拉一次带 AI 的版本 —— 用户明确点了才花这一次额度 */
async function loadAi() {
  if (aiLoading.value) return
  aiLoading.value = true
  try {
    const r = await getAnnualReport(year.value, true)
    if (r?.aiNote) {
      report.value = { ...report.value, aiNote: r.aiNote }
    } else {
      ElMessage.info('这次没生成出来，年报里的数据都是完整的，可以稍后再试。')
    }
  } catch {
    ElMessage.warning('生成失败，不影响上面的数据。')
  } finally {
    aiLoading.value = false
  }
}

function switchYear(y) {
  year.value = y
  load()
}

onMounted(load)
</script>

<template>
  <div class="xy-page annual">
    <div class="annual__head">
      <div>
        <h1 class="xy-page-title">{{ year }} 年度心理年报</h1>
        <p class="xy-page-desc">这一年你记录下的状态变化。年报只陈述数据，不做诊断。</p>
      </div>
      <div class="annual__years">
        <button
          v-for="y in years"
          :key="y"
          type="button"
          class="annual__year"
          :class="{ 'annual__year--on': y === year }"
          @click="switchYear(y)"
        >
          {{ y }}
        </button>
      </div>
    </div>

    <el-skeleton v-if="loading" :rows="6" animated />

    <template v-else-if="report && !report.hasData">
      <!-- EmptyState 只支持单个按钮（actionText + @action），
           两个入口就直接放在它下面，不去改这个公共组件 -->
      <EmptyState
        :title="`${year} 年还没有留下记录`"
        description="做一次心理测评，或者从今天开始打卡，这一年就会有痕迹了。"
      />
      <div class="annual__empty-actions">
        <el-button type="primary" @click="$router.push('/student/assessment')">去做测评</el-button>
        <el-button @click="$router.push('/student/mood')">去打卡</el-button>
      </div>
    </template>

    <template v-else-if="report">
      <!-- 总览 -->
      <div class="annual__summary xy-card">
        <p class="annual__summary-text">{{ report.summary }}</p>
        <div class="annual__stats">
          <div class="annual__stat">
            <b>{{ report.assessmentCount }}</b>
            <span>次测评</span>
          </div>
          <div class="annual__stat">
            <b>{{ report.moodDays }}</b>
            <span>天打卡</span>
          </div>
          <div class="annual__stat">
            <b>{{ report.moodStreak }}</b>
            <span>天最长连续</span>
          </div>
        </div>
        <div v-if="report.riskFlow?.length" class="annual__risk">
          <span class="annual__risk-label">测评结果分布</span>
          <span v-for="r in report.riskFlow" :key="r.level" class="annual__risk-item">
            <RiskTag :level="r.level" />
            <em>{{ r.count }} 次</em>
          </span>
        </div>
      </div>

      <!-- 观察 -->
      <div v-if="report.highlights?.length" class="annual__notes xy-card">
        <div class="xy-card-title">这一年，记录里写着</div>
        <ul class="annual__notes-list">
          <li v-for="(h, i) in report.highlights" :key="i">{{ h }}</li>
        </ul>
      </div>

      <!-- 情绪曲线 -->
      <div class="annual__block xy-card">
        <div class="annual__block-head">
          <span class="xy-card-title">日常打卡的十二个月</span>
          <span class="annual__block-hint">没有记录的月份是断开的，不代表那一月状态差</span>
        </div>
        <BaseChart :option="moodOption" height="240px" />
      </div>

      <!-- 维度变化 -->
      <div v-if="report.changes?.length" class="annual__block xy-card">
        <div class="annual__block-head">
          <span class="xy-card-title">13 维度的年度变化</span>
          <span class="annual__block-hint">数值是「困扰度」，越低越轻松；变化按幅度排序</span>
        </div>
        <el-table :data="report.changes" size="small" class="annual__table">
          <el-table-column prop="label" label="维度" min-width="110" />
          <el-table-column label="年初" width="80" align="center">
            <template #default="{ row }">{{ row.first ?? '—' }}</template>
          </el-table-column>
          <el-table-column label="年末" width="80" align="center">
            <template #default="{ row }">{{ row.last ?? '—' }}</template>
          </el-table-column>
          <el-table-column label="变化" width="96" align="center">
            <template #default="{ row }">
              <span v-if="row.delta == null" class="annual__delta annual__delta--unknown">记录不足</span>
              <span
                v-else
                class="annual__delta"
                :class="{
                  'annual__delta--better': row.trend === 'better',
                  'annual__delta--worse': row.trend === 'worse',
                  'annual__delta--steady': row.trend === 'steady',
                }"
              >
                {{ report.trendLabels?.[row.trend] }}
                <em v-if="row.delta !== 0">{{ row.delta > 0 ? '+' : '' }}{{ row.delta }}</em>
              </span>
            </template>
          </el-table-column>
          <el-table-column label="全年区间" width="120" align="center">
            <template #default="{ row }">{{ row.min }} ~ {{ row.max }}</template>
          </el-table-column>
          <el-table-column prop="samples" label="测到次数" width="90" align="center" />
        </el-table>
        <p class="annual__footnote">
          变化幅度小于 5 分的记为「基本持平」——问卷本身就有测量误差，小幅波动不用当成变化。
        </p>
      </div>

      <!-- AI 段 -->
      <div class="annual__ai xy-card">
        <div class="xy-card-title">写给你的一段话</div>
        <template v-if="report.aiNote">
          <p v-for="(p, i) in report.aiNote.split(/\n+/).filter(Boolean)" :key="i" class="annual__ai-text">
            {{ p }}
          </p>
        </template>
        <template v-else>
          <p class="annual__ai-empty">
            这段由 AI 根据上面这些数据写，不会编造没有的事情，也不会给你下诊断。
          </p>
          <el-button size="small" :loading="aiLoading" @click="loadAi">生成这一段</el-button>
        </template>
      </div>

      <p class="annual__disclaimer">
        年报里的所有数字都来自你自己填过的问卷和打卡。它不构成任何诊断；
        如果这一年里有让你难受的事，找个人说说会比一个人扛着轻松。
      </p>
    </template>

    <EmptyState v-else title="没有拿到年报" description="稍后再试试，或者刷新页面。" />
  </div>
</template>

<style scoped>
.annual__empty-actions {
  display: flex;
  justify-content: center;
  gap: 10px;
  margin-top: -16px;
}

.annual__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
}

.annual__years {
  display: flex;
  gap: 6px;
}

.annual__year {
  padding: 5px 13px;
  border-radius: 999px;
  border: 1px solid var(--xy-border, #e8e4de);
  background: transparent;
  font-size: 12.5px;
  color: var(--xy-text-muted, #7d766e);
  cursor: pointer;
  font-family: inherit;
}

.annual__year--on {
  border-color: var(--xy-accent, #7b8fc7);
  background: var(--xy-accent-soft, #eef2fb);
  color: var(--xy-accent, #5a6ea8);
  font-weight: 600;
}

.annual__summary {
  padding: 18px 20px;
  margin-bottom: 16px;
}

.annual__summary-text {
  margin: 0;
  font-size: 15px;
  line-height: 1.7;
  color: var(--xy-text, #3a3632);
}

.annual__stats {
  display: flex;
  gap: 26px;
  margin-top: 14px;
  flex-wrap: wrap;
}

.annual__stat {
  display: flex;
  align-items: baseline;
  gap: 5px;
}

.annual__stat b {
  font-size: 22px;
  font-weight: 650;
  color: var(--xy-accent, #5a6ea8);
}

.annual__stat span {
  font-size: 12px;
  color: var(--xy-text-placeholder, #a09a92);
}

.annual__risk {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 14px;
  padding-top: 12px;
  border-top: 1px dashed var(--xy-border, #ece8e2);
  flex-wrap: wrap;
}

.annual__risk-label {
  font-size: 12px;
  color: var(--xy-text-muted, #7d766e);
}

.annual__risk-item {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}

.annual__risk-item em {
  font-style: normal;
  font-size: 11.5px;
  color: var(--xy-text-placeholder, #a09a92);
}

.annual__notes {
  padding: 16px 20px;
  margin-bottom: 16px;
}

.annual__notes-list {
  margin: 10px 0 0;
  padding-left: 18px;
}

.annual__notes-list li {
  margin-bottom: 8px;
  font-size: 13.5px;
  line-height: 1.75;
  color: var(--xy-text, #4a4540);
}

.annual__block {
  padding: 16px 20px;
  margin-bottom: 16px;
}

.annual__block-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 6px;
}

.annual__block-hint {
  font-size: 11.5px;
  color: var(--xy-text-placeholder, #a09a92);
}

.annual__table {
  margin-top: 10px;
}

/**
 * 手机端（< 640px）：13 维表有 6 列，硬宽度合计约 540px，在 375px 屏幕上
 * 会出现"维度"列被压成两三个字、数字挤成一团。这里不换成卡片 ——
 * 年报是一次性读的东西，表格"一排一维度"比卡片更容易上下比较，
 * 所以只做两件事：字号与内边距收窄、表头不折行。
 */
@media (max-width: 640px) {
  .annual__table :deep(.el-table) {
    font-size: 12.5px;
  }

  .annual__table :deep(.el-table .cell) {
    padding: 0 4px;
  }

  .annual__table :deep(.el-table th > .cell) {
    font-size: 12px;
    white-space: nowrap;
  }
}

.annual__delta {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  font-size: 12px;
}

.annual__delta em {
  font-style: normal;
  font-size: 11px;
  opacity: 0.8;
}

.annual__delta--better {
  color: #4e8a63;
}

.annual__delta--worse {
  color: #b8663c;
}

.annual__delta--steady,
.annual__delta--unknown {
  color: var(--xy-text-placeholder, #a09a92);
}

.annual__footnote {
  margin: 10px 0 0;
  font-size: 11.5px;
  color: var(--xy-text-placeholder, #a09a92);
}

.annual__ai {
  padding: 16px 20px;
  margin-bottom: 16px;
}

.annual__ai-text {
  margin: 10px 0 0;
  font-size: 13.5px;
  line-height: 1.85;
  color: var(--xy-text, #4a4540);
}

.annual__ai-empty {
  margin: 10px 0 12px;
  font-size: 12.5px;
  line-height: 1.7;
  color: var(--xy-text-muted, #7d766e);
}

.annual__disclaimer {
  margin: 0;
  font-size: 11.5px;
  line-height: 1.8;
  color: var(--xy-text-placeholder, #a09a92);
}

@media print {
  .annual__years,
  .annual__ai :deep(.el-button) {
    display: none;
  }
}
</style>