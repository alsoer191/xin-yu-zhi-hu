<script setup>
import { computed, onMounted, ref } from 'vue'
import { counselStudent, getCounselStudents } from '@/api/ai'
import EmptyState from '@/components/common/EmptyState.vue'
import { ElMessage } from 'element-plus'

/**
 * 老师端「AI 管理」——个案会诊。
 *
 * 心理老师端与辅导员端**共用这一个组件**，因为要的东西是同一套：
 * 左边挑人、右边看会诊。差别只在"挑人的范围"（老师=推给我的 + 约过我；
 * 辅导员=我管辖的学生），而那个范围由后端 `/ai/counsel/students` 按角色分流，
 * 前端不需要知道。复制成两份的话，AI 提示词一改就得改两处，迟早走偏。
 *
 * ── 三个刻意的"不做" ──
 * 1. **不做成聊天框**。老师要的是"这次谈之前我心里有数"，不是陪 AI 聊。
 *    聊天框会诱使人反复追问，最后变成让 AI 给诊断。这里一次生成、一次呈现。
 * 2. **不显示置信度/评分**。AI 输出里没有哪句更可信的标记，
 *    加个百分比只是让人误以为它是量化的。
 * 3. **AI 挂了不报错**。后端会返回材料 + 一句话说明，这里就只显示材料。
 *    老师至少还能看到这个人的数据，比一个"生成失败"有用。
 *
 * ── 责任边界（页面上要写出来）──
 * AI 读的是**系统记录的客观数据**（测评、工单、情绪打卡），**不读学生的树洞对话**。
 * 这句话必须让老师看到，否则他会以为 AI 什么都"看过"了。
 */

const loading = ref(true)
const generating = ref(false)
const keyword = ref('')
const students = ref([])
const activeId = ref(null)
const result = ref(null)

const active = computed(() => students.value.find((s) => s.studentId === activeId.value) || null)

onMounted(async () => {
  await loadStudents()
  if (students.value.length) {
    activeId.value = students.value[0].studentId
  }
  loading.value = false
})

async function loadStudents() {
  try {
    students.value = (await getCounselStudents(keyword.value || undefined)) || []
  } catch {
    students.value = []
  }
}

function pick(student) {
  if (activeId.value === student.studentId) return
  activeId.value = student.studentId
  result.value = null
}

async function generate() {
  if (!active.value || generating.value) return
  generating.value = true
  try {
    result.value = await counselStudent(active.value.studentId)
  } catch {
    // request.js 已经弹过错误提示（比如越权 403），这里不再叠一条
  } finally {
    generating.value = false
  }
}

function sourceType(source) {
  if (source === '高危推送') return 'danger'
  if (source === '预约') return 'warning'
  return 'info'
}
</script>

<template>
  <div class="xy-page">
    <div class="ac__head">
      <div>
        <h1 class="xy-page-title">AI 管理</h1>
        <p class="xy-page-desc">
          把一个人的测评、工单、情绪记录放在一起，让 AI 帮你理一遍——谈之前先有个底。
        </p>
      </div>
    </div>

    <el-alert type="info" :closable="false" class="ac__boundary">
      <template #title>
        AI 只看得到系统里的客观记录，<strong>看不到学生在树洞里说过的话</strong>。
      </template>
      会诊是给你看的沟通建议，不是诊断。学生的树洞对话不参与这里，也不参与任何预警判定。
    </el-alert>

    <div v-loading="loading" class="ac__body">
      <!-- 左：挑人 -->
      <aside class="ac__side">
        <el-input
          v-model="keyword"
          placeholder="按姓名 / 学号 / 班级筛选"
          clearable
          class="ac__search"
          @input="loadStudents"
        />
        <div v-if="students.length" class="ac__list">
          <button
            v-for="s in students"
            :key="s.studentId"
            type="button"
            class="ac__item"
            :class="{ 'ac__item--on': s.studentId === activeId }"
            @click="pick(s)"
          >
            <span class="ac__name">{{ s.studentName }}</span>
            <el-tag size="small" effect="plain" :type="sourceType(s.source)">{{ s.source }}</el-tag>
            <span class="ac__meta">{{ s.className }}</span>
          </button>
        </div>
        <EmptyState v-else description="暂时没有需要会诊的学生" />
      </aside>

      <!-- 右：会诊 -->
      <section class="ac__main">
        <template v-if="active">
          <div class="ac__who">
            <h2 class="ac__who-name">{{ active.studentName }}</h2>
            <span class="ac__who-meta">
              {{ active.college }} · {{ active.grade }} 级 · {{ active.className }}
            </span>
            <el-button
              type="primary"
              :loading="generating"
              :disabled="generating"
              @click="generate"
            >
              {{ result ? '重新生成' : '生成会诊' }}
            </el-button>
          </div>

          <div v-if="!result && !generating" class="ac__hint">
            <p>点「生成会诊」，AI 会把下面这些整理成一段话：</p>
            <ul>
              <li>最近几次测评里哪些维度在往上走</li>
              <li>工单开在哪个环节、卡了多久</li>
              <li>最近两周的情绪打卡是什么样子</li>
            </ul>
            <p class="ac__hint-note">大约需要 5 秒。</p>
          </div>

          <template v-if="result">
            <!-- 材料：系统算的事实，AI 挂了也有 -->
            <div v-if="result.materials && result.materials.length" class="ac__card xy-card">
              <h3 class="ac__card-title">系统记录的事实</h3>
              <dl class="ac__facts">
                <template v-for="(m, i) in result.materials" :key="i">
                  <dt>{{ m.label }}</dt>
                  <dd>{{ m.value }}</dd>
                </template>
              </dl>
            </div>

            <div v-if="result.note" class="ac__note">{{ result.note }}</div>

            <!-- 建议：AI 生成，可能为空 -->
            <div
              v-for="(s, i) in result.sections"
              :key="i"
              class="ac__card xy-card"
            >
              <h3 class="ac__card-title">{{ s.title }}</h3>
              <p class="ac__text">{{ s.content }}</p>
            </div>

            <p v-if="result.sections && result.sections.length" class="ac__foot">
              以上由 AI 根据系统记录生成，供参考；最终判断和沟通方式由你自己决定。
              <span v-if="result.elapsedMs">（耗时 {{ (result.elapsedMs / 1000).toFixed(1) }} 秒）</span>
            </p>
          </template>
        </template>

        <EmptyState v-else description="从左边选一个学生" />
      </section>
    </div>
  </div>
</template>

<style scoped>
.ac__head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  margin-bottom: 14px;
}

.ac__boundary {
  margin-bottom: 16px;
  line-height: 1.7;
}

.ac__body {
  display: grid;
  grid-template-columns: 260px 1fr;
  gap: 20px;
  align-items: start;
}

@media (max-width: 900px) {
  .ac__body {
    grid-template-columns: 1fr;
  }
}

.ac__side {
  min-width: 0;
}

.ac__search {
  margin-bottom: 10px;
}

.ac__list {
  display: flex;
  flex-direction: column;
  gap: 6px;
  max-height: 62vh;
  overflow-y: auto;
}

.ac__item {
  display: grid;
  grid-template-columns: 1fr auto;
  gap: 2px 8px;
  padding: 10px 12px;
  border: 1px solid var(--xy-border);
  border-radius: 10px;
  background: var(--xy-surface);
  text-align: left;
  cursor: pointer;
  font: inherit;
  transition: border-color 0.16s, background 0.16s;
}

.ac__item:hover {
  border-color: var(--xy-accent, #7b8fc7);
}

.ac__item--on {
  border-color: var(--xy-accent, #7b8fc7);
  background: var(--xy-accent-soft, #eef2fb);
}

.ac__name {
  font-size: 13.5px;
  font-weight: 600;
  color: var(--xy-text);
}

.ac__meta {
  grid-column: 1 / -1;
  font-size: 12px;
  color: var(--xy-text-muted);
}

.ac__main {
  min-width: 0;
}

.ac__who {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  padding-bottom: 12px;
  border-bottom: 1px solid var(--xy-border);
  margin-bottom: 14px;
}

.ac__who-name {
  margin: 0;
  font-size: 17px;
  font-weight: 650;
  color: var(--xy-text);
}

.ac__who-meta {
  font-size: 12.5px;
  color: var(--xy-text-muted);
  margin-right: auto;
}

.ac__hint {
  padding: 22px 24px;
  border: 1px dashed var(--xy-border);
  border-radius: 12px;
  color: var(--xy-text-secondary);
  font-size: 13px;
  line-height: 1.9;
}

.ac__hint ul {
  margin: 6px 0 10px;
  padding-left: 20px;
}

.ac__hint-note {
  color: var(--xy-text-placeholder);
  font-size: 12px;
  margin: 0;
}

.ac__card {
  padding: 16px 18px;
  margin-bottom: 12px;
}

.ac__card-title {
  margin: 0 0 10px;
  font-size: 14px;
  font-weight: 650;
  color: var(--xy-text);
}

.ac__facts {
  display: grid;
  grid-template-columns: 108px 1fr;
  gap: 8px 12px;
  margin: 0;
  font-size: 13px;
}

.ac__facts dt {
  color: var(--xy-text-placeholder);
}

.ac__facts dd {
  margin: 0;
  color: var(--xy-text-secondary);
  line-height: 1.7;
  min-width: 0;
  word-break: break-word;
}

.ac__note {
  padding: 12px 16px;
  margin-bottom: 12px;
  border-radius: 10px;
  background: var(--xy-surface-soft, #f7f5f2);
  color: var(--xy-text-secondary);
  font-size: 12.5px;
  line-height: 1.7;
}

.ac__text {
  margin: 0;
  color: var(--xy-text-secondary);
  font-size: 13.5px;
  line-height: 1.95;
  white-space: pre-wrap;
}

.ac__foot {
  margin: 6px 0 0;
  font-size: 12px;
  color: var(--xy-text-placeholder);
  line-height: 1.7;
}
</style>