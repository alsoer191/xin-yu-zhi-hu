<script setup>
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { getClassOverview } from '@/api/counselor'
import { useUserStore } from '@/stores/user'
import EmptyState from '@/components/common/EmptyState.vue'
import { gradeText } from '@/utils/format'

/**
 * 班级总览。
 *
 * ── 为什么班级清单来自学籍库，而学生名单来自账号 ──
 * 这一页回答"我管的年级有哪些班"，下一页回答"这个班里有哪些学生"。
 * 两个问题的答案来源不同，因为**自助注册的学生没有学号**，
 * 无法与学籍行一一对应 —— 硬列学籍只会在名单里堆出一批匹配不上的孤儿行。
 * 所以这里用学籍库出班级清单（权威、且没人注册的班也算得出来），
 * 学生名单则严格只列已注册账号。
 *
 * 两者之间的落差**不藏起来**，直接摆在卡片上：
 * 「学籍 30 · 已注册 12 · 已测评 8」比一个"12 人"更有用 ——
 * 它同时告诉你覆盖了多少、以及还有多少人根本没进来。
 */

const router = useRouter()
const userStore = useUserStore()

const loading = ref(false)
const classes = ref([])

const scopeText = computed(() => {
  const { college, grade } = userStore.scope
  return [college, grade ? `${grade} 级（${gradeText(grade)}）` : '全部年级']
    .filter(Boolean)
    .join(' · ')
})

/** 按年级分组：同一年级放一起，年级之间从新到旧 */
const groups = computed(() => {
  const map = new Map()
  for (const row of classes.value) {
    const key = row.grade || '未标注年级'
    if (!map.has(key)) map.set(key, [])
    map.get(key).push(row)
  }
  return [...map.entries()]
    .sort((a, b) => String(b[0]).localeCompare(String(a[0])))
    .map(([grade, items]) => ({ grade, items }))
})

const summary = computed(() => {
  const sum = (key) => classes.value.reduce((acc, r) => acc + (r[key] || 0), 0)
  return {
    classCount: classes.value.length,
    roster: sum('rosterCount'),
    registered: sum('registeredCount'),
    assessed: sum('assessedCount'),
  }
})

async function load() {
  loading.value = true
  try {
    classes.value = (await getClassOverview()) || []
  } catch {
    classes.value = []
  } finally {
    loading.value = false
  }
}

onMounted(load)

function openClass(row) {
  // 用 query 传班级名，由学生名单页自己读并显示为可清除的筛选条件 ——
  // 比"记住上次点的班"更符合直觉：刷新后仍在同一个班，
  // 而清掉筛选条件（✕）就能回到全班视图
  router.push({ name: 'counselor-students', query: { className: row.className } })
}

/** 覆盖率取"已测评 / 学籍"，而不是"已测评 / 已注册" */
function assessedPercent(row) {
  if (!row.rosterCount) return 0
  return Math.round(((row.assessedCount || 0) / row.rosterCount) * 100)
}

function notRegistered(row) {
  return Math.max((row.rosterCount || 0) - (row.registeredCount || 0), 0)
}
</script>

<template>
  <div class="xy-page">
    <div class="co__head">
      <div>
        <h1 class="xy-page-title">班级总览</h1>
        <p class="xy-page-desc">管辖范围：{{ scopeText }}</p>
      </div>
      <div v-if="!loading && classes.length" class="co__summary">
        <div class="co__summary-item">
          <span class="co__summary-value">{{ summary.classCount }}</span>
          <span class="co__summary-label">个班级</span>
        </div>
        <div class="co__summary-item">
          <span class="co__summary-value">{{ summary.registered }}</span>
          <span class="co__summary-label">/ {{ summary.roster }} 人已注册</span>
        </div>
        <div class="co__summary-item">
          <span class="co__summary-value">{{ summary.assessed }}</span>
          <span class="co__summary-label">人已测评</span>
        </div>
      </div>
    </div>

    <div v-loading="loading" class="co__body">
      <EmptyState
        v-if="!loading && classes.length === 0"
        title="没有可显示的班级"
        description="当前账号的管辖范围内没有匹配到班级。若你刚注册，请确认注册时选择的学院与年级是否正确。"
      />

      <section v-for="group in groups" :key="group.grade" class="co__group">
        <div class="co__group-title">
          {{ group.grade }} 级（{{ gradeText(group.grade) }}）
          <span class="xy-text-muted xy-text-sm">{{ group.items.length }} 个班</span>
        </div>

        <div class="co__grid">
          <button
            v-for="row in group.items"
            :key="row.className"
            type="button"
            class="co__card xy-card"
            @click="openClass(row)"
          >
            <div class="co__card-head">
              <span class="co__class-name">{{ row.className }}</span>
              <el-icon class="co__enter"><ArrowRight /></el-icon>
            </div>

            <p class="co__major">{{ row.major || '—' }}</p>

            <div class="co__stats">
              <div class="co__stat">
                <span class="co__stat-value">{{ row.rosterCount }}</span>
                <span class="co__stat-label">学籍</span>
              </div>
              <div class="co__stat">
                <span class="co__stat-value">{{ row.registeredCount }}</span>
                <span class="co__stat-label">已注册</span>
              </div>
              <div class="co__stat">
                <span class="co__stat-value co__stat-value--primary">{{ row.assessedCount }}</span>
                <span class="co__stat-label">已测评</span>
              </div>
            </div>

            <el-progress
              :percentage="assessedPercent(row)"
              :stroke-width="6"
              :show-text="false"
              class="co__bar"
            />

            <p class="co__hint">
              <span>测评覆盖 {{ assessedPercent(row) }}%</span>
              <!-- 这个数为 0 时藏起来：满屏的"还有 0 人没注册"是噪音 -->
              <el-tag v-if="notRegistered(row) > 0" type="warning" size="small" effect="plain">
                {{ notRegistered(row) }} 人未注册
              </el-tag>
            </p>
          </button>
        </div>
      </section>
    </div>
  </div>
</template>

<style scoped>
.co__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 20px;
  margin-bottom: 20px;
  flex-wrap: wrap;
}

.co__summary {
  display: flex;
  align-items: center;
  gap: 22px;
  padding: 10px 20px;
  background: var(--xy-surface);
  border-radius: var(--xy-radius);
  box-shadow: var(--xy-shadow-sm);
}

.co__summary-item {
  display: flex;
  align-items: baseline;
  gap: 5px;
}

.co__summary-value {
  font-size: 20px;
  font-weight: 700;
  color: var(--xy-primary-dark);
  font-variant-numeric: tabular-nums;
}

.co__summary-label {
  font-size: 12px;
  color: var(--xy-text-muted);
}

.co__group {
  margin-bottom: 26px;
}

.co__group-title {
  display: flex;
  align-items: baseline;
  gap: 8px;
  font-size: 14px;
  font-weight: 600;
  color: var(--xy-text);
  margin-bottom: 12px;
}

.co__grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(252px, 1fr));
  gap: 14px;
}

.co__card {
  display: block;
  width: 100%;
  text-align: left;
  padding: 16px 18px 14px;
  cursor: pointer;
  border: 1px solid transparent;
  transition: all 0.16s ease;
  font: inherit;
}

.co__card:hover {
  border-color: var(--xy-primary-light);
  transform: translateY(-2px);
}

.co__card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.co__class-name {
  font-size: 14.5px;
  font-weight: 600;
  color: var(--xy-text);
}

.co__enter {
  color: var(--xy-text-placeholder);
  font-size: 13px;
}

.co__card:hover .co__enter {
  color: var(--xy-primary);
}

.co__major {
  margin-top: 3px;
  font-size: 12px;
  color: var(--xy-text-muted);
}

.co__stats {
  display: flex;
  gap: 18px;
  margin: 12px 0 10px;
}

.co__stat {
  display: flex;
  flex-direction: column;
  line-height: 1.25;
}

.co__stat-value {
  font-size: 17px;
  font-weight: 700;
  color: var(--xy-text);
  font-variant-numeric: tabular-nums;
}

.co__stat-value--primary {
  color: var(--xy-primary-dark);
}

.co__stat-label {
  font-size: 11px;
  color: var(--xy-text-placeholder);
}

.co__bar {
  margin-bottom: 6px;
}

.co__hint {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: 11.5px;
  color: var(--xy-text-placeholder);
}

/* 未注册提示用 el-tag 而不是染色的文字：小字号下 Element Plus 的 tag
   自带底色与对比度，而 --xy-risk-* 那几个色值当正文色都偏浅 */
.co__hint :deep(.el-tag) {
  height: 20px;
  padding: 0 6px;
}
</style>
