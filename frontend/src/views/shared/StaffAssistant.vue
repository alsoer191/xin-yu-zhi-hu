<script setup>
/**
 * 老师端「总智能体助手」（用户 2026-11-16：「做一个总智能体助手配合服务」）。
 *
 * <h3>为什么是一个入口，而不是三个标签页</h3>
 * <p>上一版是"数据助手"一页、"个案会诊"一页 —— 老师得先想清楚"我这个问题算哪种"，
 * 再点到对的页面去。这个判断本该由系统做：问"我这届有几个高危"是统计，
 * 问"张明最近怎么样"是个案，两者对学生数据的<b>访问边界完全不同</b>，
 * 但对老师来说只是"问一句话"。
 *
 * <p>所以这里只留一个输入框：前端把话原样发给 {@code /ai/hub/ask}，
 * 后端判定该交给谁，回来时带上 {@code source}，气泡上方标出"数据助手"或"个案会诊 · 张明"。
 *
 * <h3>为什么还要保留独立的会诊页</h3>
 * <p>总助手是为了"突然想起一句话"；会诊页是为了"坐下来把一个学生看透"——
 * 那里能翻全部材料、能带 focus、能反复生成。两条路都留着，入口不同而已。
 *
 * <p>⚠️ 助手只回答你管辖范围内的数据。问别人的学生、问全校但你没权限的院系，
 * 后端会拒绝或返回空 —— 这不是没做完，是数据范围校验在起作用。
 */
import { ref, nextTick, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { askHub } from '@/api/staffHub'
import RiskTag from '@/components/common/RiskTag.vue'

const messages = ref([])
const draft = ref('')
const asking = ref(false)
const listRef = ref(null)

/**
 * 常见问法分两类：面上统计的、某个学生的。
 * 混着给是有意的 —— 老师自己就能看到"原来这两类都能问"，
 * 不用先读一段说明才知道边界在哪。
 */
const SUGGESTIONS = [
  '我这里现在有几个高危学生？',
  '13 个维度里哪个问题最集中？',
  '待处理的工单有多少？',
  '张明最近怎么样？',
]

async function scrollToBottom() {
  await nextTick()
  const el = listRef.value
  if (el) el.scrollTop = el.scrollHeight
}

/** 历史只带由人/助手说出口的内容，会诊的材料不进历史（太长，而且每次都重算） */
function historyPayload() {
  return messages.value
    .filter((m) => m.role === 'user' || (m.role === 'assistant' && m.content))
    .map((m) => ({ role: m.role, content: m.content }))
}

async function send(text) {
  const question = (text ?? draft.value).trim()
  if (!question || asking.value) return
  draft.value = ''
  // 先塞进去再问：老师按了回车就该立刻看到自己那条，而不是等模型回来才出现
  const history = historyPayload()
  messages.value.push({ role: 'user', content: question })
  await scrollToBottom()

  asking.value = true
  try {
    const data = await askHub(question, history)
    const source = data?.source || 'stats'
    messages.value.push({
      role: 'assistant',
      source,
      sourceLabel: data?.sourceLabel || '',
      content: data?.answer || '',
      counsel: source === 'counsel' ? data?.counsel : null,
    })
  } catch (e) {
    // request.js 已经把错误文案弹过了，这里补一条留在对话里，方便老师回看时知道断在哪
    messages.value.push({
      role: 'assistant',
      content: '这次没问到（网络或服务暂时不可用）。可以再试一次，或者直接看数据大屏。',
      failed: true,
    })
    ElMessage.closeAll()
  } finally {
    asking.value = false
    await scrollToBottom()
  }
}

function reset() {
  messages.value = []
  draft.value = ''
}

onMounted(scrollToBottom)
</script>

<template>
  <div class="sa">
    <header class="sa__head">
      <div>
        <h3 class="sa__title">总助手</h3>
        <p class="sa__sub">
          人数、风险分布、维度排行这类问题它查统计；提到某位同学，它会转去做个案会诊。
          只读你管辖范围内的数据，不做诊断。
        </p>
      </div>
      <el-button v-if="messages.length" text size="small" @click="reset">清空</el-button>
    </header>

    <div ref="listRef" class="sa__list">
      <div v-if="!messages.length" class="sa__empty">
        <p class="sa__empty-tip">不知道问什么？试试这几句：</p>
        <div class="sa__chips">
          <button
            v-for="s in SUGGESTIONS"
            :key="s"
            type="button"
            class="sa__chip"
            @click="send(s)"
          >
            {{ s }}
          </button>
        </div>
      </div>

      <div
        v-for="(m, i) in messages"
        :key="i"
        class="sa__msg"
        :class="[`sa__msg--${m.role}`, { 'sa__msg--failed': m.failed }]"
      >
        <!-- 说这句话的是谁：数据助手 / 个案会诊 · 张明 / 总助手。
             同一句话出自"全校统计"还是"针对一个人的会诊"，老师对它的信任方式不一样 -->
        <span class="sa__who">{{ m.role === 'user' ? '我' : m.sourceLabel || '助手' }}</span>

        <div v-if="m.counsel" class="sa__bubble sa__bubble--counsel">
          <!-- 个案会诊：先给系统记录的事实，再给 AI 整理的三节 -->
          <div v-if="m.counsel.studentName" class="sa__c-student">
            <strong>{{ m.counsel.studentName }}</strong>
            <span class="sa__c-meta">
              {{ m.counsel.college }} · {{ m.counsel.grade }} 级 · {{ m.counsel.className }}
            </span>
            <RiskTag v-if="m.counsel.riskLevel" :level="m.counsel.riskLevel" />
          </div>

          <dl v-if="m.counsel.materials?.length" class="sa__facts">
            <template v-for="(f, k) in m.counsel.materials" :key="k">
              <dt>{{ f.label }}</dt>
              <dd>{{ f.value }}</dd>
            </template>
          </dl>

          <div v-for="(s, k) in m.counsel.sections || []" :key="k" class="sa__c-section">
            <h4>{{ s.title }}</h4>
            <p>{{ s.content }}</p>
          </div>

          <p class="sa__c-foot">
            以上由 AI 根据系统记录生成，供参考；最终判断由你自己决定。
          </p>
        </div>

        <div v-else class="sa__bubble">{{ m.content }}</div>
      </div>

      <div v-if="asking" class="sa__msg sa__msg--assistant">
        <span class="sa__who">助手</span>
        <div class="sa__bubble sa__bubble--typing">
          <span class="sa__dot" /><span class="sa__dot" /><span class="sa__dot" />
        </div>
      </div>
    </div>

    <div class="sa__input">
      <el-input
        v-model="draft"
        type="textarea"
        :rows="2"
        resize="none"
        maxlength="500"
        placeholder="问点什么，回车发送（Shift+回车换行）"
        @keydown.enter.exact.prevent="send()"
      />
      <el-button type="primary" :loading="asking" @click="send()">发送</el-button>
    </div>
  </div>
</template>

<style scoped>
.sa {
  display: flex;
  flex-direction: column;
  height: 100%;
  min-height: 420px;
}

.sa__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  padding-bottom: 10px;
  border-bottom: 1px solid var(--xy-border);
}

.sa__title {
  margin: 0;
  font-size: 15px;
  font-weight: 600;
  color: var(--xy-text);
}

.sa__sub {
  margin: 4px 0 0;
  font-size: 12px;
  color: var(--xy-text-muted);
  line-height: 1.6;
}

.sa__list {
  flex: 1;
  overflow-y: auto;
  padding: 14px 2px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.sa__empty {
  padding: 8px 0;
}

.sa__empty-tip {
  margin: 0 0 10px;
  font-size: 12.5px;
  color: var(--xy-text-muted);
}

.sa__chips {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.sa__chip {
  padding: 6px 12px;
  font-size: 12.5px;
  font-family: inherit;
  color: var(--xy-primary);
  background: var(--xy-primary-bg);
  border: 1px solid var(--xy-primary-lighter);
  border-radius: 999px;
  cursor: pointer;
  transition: all 0.15s ease;
}

.sa__chip:hover {
  background: #fff;
  border-color: var(--xy-primary);
}

.sa__msg {
  display: flex;
  flex-direction: column;
  gap: 4px;
  max-width: 92%;
}

.sa__msg--user {
  align-self: flex-end;
  align-items: flex-end;
}

.sa__who {
  font-size: 11.5px;
  color: var(--xy-text-muted);
}

.sa__bubble {
  padding: 10px 13px;
  font-size: 13.5px;
  line-height: 1.75;
  color: var(--xy-text);
  background: #fff;
  border: 1px solid var(--xy-border);
  border-radius: 12px;
  white-space: pre-wrap;
  word-break: break-word;
}

.sa__msg--user .sa__bubble {
  color: #fff;
  background: var(--xy-primary);
  border-color: var(--xy-primary);
}

.sa__msg--failed .sa__bubble {
  color: var(--xy-text-muted);
  background: #fdf6f6;
  border-color: var(--xy-risk-high-bg, #fdeceb);
}

.sa__bubble--typing {
  display: inline-flex;
  gap: 4px;
  align-items: center;
  padding: 14px 16px;
}

.sa__dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--xy-text-muted);
  animation: sa-blink 1.2s infinite;
}

.sa__dot:nth-child(2) {
  animation-delay: 0.2s;
}

.sa__dot:nth-child(3) {
  animation-delay: 0.4s;
}

@keyframes sa-blink {
  0%, 60%, 100% { opacity: 0.25; }
  30% { opacity: 1; }
}

/* ── 个案会诊气泡 ──
   比普通气泡宽、内部有自己的小节结构：这里放的是一个人完整的材料，
   用聊天气泡的样式硬塞会把事实和建议揉成一段 */
.sa__bubble--counsel {
  width: 100%;
  max-width: 640px;
  white-space: normal;
}

.sa__c-student {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-bottom: 10px;
  font-size: 13.5px;
}

.sa__c-meta {
  font-size: 12px;
  color: var(--xy-text-muted);
}

.sa__facts {
  display: grid;
  grid-template-columns: 92px 1fr;
  gap: 4px 10px;
  margin: 0 0 12px;
  padding: 10px 12px;
  font-size: 12.5px;
  background: var(--xy-bg, #f8f9fb);
  border-radius: 8px;
}

.sa__facts dt {
  color: var(--xy-text-muted);
}

.sa__facts dd {
  margin: 0;
  color: var(--xy-text);
  word-break: break-word;
}

.sa__c-section {
  margin-top: 10px;
}

.sa__c-section h4 {
  margin: 0 0 4px;
  font-size: 13px;
  font-weight: 600;
  color: var(--xy-text);
}

.sa__c-section p {
  margin: 0;
  font-size: 13px;
  line-height: 1.8;
  color: var(--xy-text);
}

.sa__c-foot {
  margin: 12px 0 0;
  font-size: 11.5px;
  color: var(--xy-text-muted);
}

.sa__input {
  display: flex;
  gap: 8px;
  align-items: flex-end;
  padding-top: 10px;
  border-top: 1px solid var(--xy-border);
}

@media (max-width: 640px) {
  .sa__msg {
    max-width: 100%;
  }
}
</style>