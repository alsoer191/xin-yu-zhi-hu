<script setup>
/**
 * 老师端「心理知识」助手（用户 2026-11-19 第 2 条：
 * 「辅导员 ai 管理再加一个智能体，主要是传播相关心理知识，
 * 方便辅导员对于不是高危险学生的安抚」）。
 *
 * <h3>它和总助手的区别，写在页面上</h3>
 * 总助手回答"有几个高危""张明怎么样"—— 那些都要查库、都受数据范围限制。
 * 这个助手<b>一个学生都不查</b>：辅导员描述的是"大二男生，失恋两个月，课不上了"，
 * 它回答的是"这种话该怎么接"。所以它上面那句话说得很直白：
 * 不写姓名也行，写姓名它也不会去翻档案。
 *
 * <h3>为什么回答下面要挂知识条目</h3>
 * 一段"可以这么说"看得顺，但辅导员心里常有一个没问出口的问题：
 * "这些是你编的，还是中心真的这么讲？" —— 所以把这次真正被引用的
 * 科普条目一起列出来，点开能看到原文。可信度靠可核对，不靠语气。
 */
import { nextTick, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { askKnowledgeAssistant } from '@/api/knowledgeAssistant'

const messages = ref([])
const draft = ref('')
const asking = ref(false)
const listRef = ref(null)

/**
 * 建议问法都写成"带情境的一句话"，不是"如何安抚失恋学生"这种标题。
 * 辅导员真实的输入就是这个样子，先示范一遍能省掉他组织语言的力气。
 */
const SUGGESTIONS = [
  '大二男生，失恋两个月了，课也不去上，室友说他整天躺着，我该怎么开口',
  '学生说最近睡不着，一闭眼就想事情，白天上课发呆',
  '一个女生挂了两科，说自己很没用，我该怎么回她',
  '宿舍里有矛盾，学生说不想回寝室住',
]

async function scrollToBottom() {
  await nextTick()
  const el = listRef.value
  if (el) el.scrollTop = el.scrollHeight
}

/** 历史只带人说出口的话；条目卡不进历史（太长，而且每轮都重新挑） */
function historyPayload() {
  return messages.value
    .filter((m) => m.role === 'user' || (m.role === 'assistant' && m.content))
    .map((m) => ({ role: m.role, content: m.content }))
}

async function send(text) {
  const question = (text ?? draft.value).trim()
  if (!question || asking.value) return
  draft.value = ''
  const history = historyPayload()
  messages.value.push({ role: 'user', content: question })
  await scrollToBottom()

  asking.value = true
  try {
    const data = await askKnowledgeAssistant(question, history)
    messages.value.push({
      role: 'assistant',
      content: data?.answer || '',
      topics: data?.topics || [],
      crisis: !!data?.crisis,
      aiGenerated: data?.aiGenerated !== false,
    })
  } catch (e) {
    // request.js 已经把错误文案弹过了，这里留一条在对话里，方便回看断在哪
    messages.value.push({
      role: 'assistant',
      content: '这次没问到（网络或服务暂时不可用）。可以再试一次。',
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
  <div class="ka">
    <header class="ka__head">
      <div>
        <h3 class="ka__title">心理知识</h3>
        <p class="ka__sub">
          说说学生现在是什么情况，它会教你怎么开口、哪句话别说。
          只看你写的这段描述 —— 不填姓名也行，填了它也不会去翻档案。不做诊断。
        </p>
      </div>
      <el-button v-if="messages.length" text size="small" @click="reset">清空</el-button>
    </header>

    <div ref="listRef" class="ka__list">
      <div v-if="!messages.length" class="ka__empty">
        <p class="ka__empty-tip">不知道怎么写？照着这几句改改：</p>
        <div class="ka__chips">
          <button
            v-for="s in SUGGESTIONS"
            :key="s"
            type="button"
            class="ka__chip"
            @click="send(s)"
          >
            {{ s }}
          </button>
        </div>
      </div>

      <div
        v-for="(m, i) in messages"
        :key="i"
        class="ka__msg"
        :class="[`ka__msg--${m.role}`, { 'ka__msg--failed': m.failed }]"
      >
        <span class="ka__who">{{ m.role === 'user' ? '我' : '心理知识助手' }}</span>

        <div
          class="ka__bubble"
          :class="{ 'ka__bubble--crisis': m.crisis }"
        >
          <!-- 危机字眼命中时先站出来说清楚：这时"安抚"不是正确的动作 -->
          <p v-if="m.crisis" class="ka__crisis-tip">
            <el-icon :size="14"><WarningFilled /></el-icon>
            描述里出现了自伤/自杀相关内容。这已经超出安抚范围，请立刻联系心理中心并走高危转介流程。
          </p>
          <p class="ka__text">{{ m.content }}</p>

          <div v-if="m.topics?.length" class="ka__topics">
            <p class="ka__topics-head">
              {{ m.aiGenerated === false ? '这次模型没连上，先把相关条目挑出来给你：' : '这次用到的条目：' }}
            </p>
            <ul class="ka__topic-list">
              <li v-for="t in m.topics" :key="t.id" class="ka__topic">
                <span class="ka__topic-title">{{ t.title }}</span>
                <span v-if="t.tag || t.readMinutes" class="ka__topic-meta">
                  {{ t.tag || t.dimension }}<template v-if="t.readMinutes"> · 约 {{ t.readMinutes }} 分钟</template>
                </span>
                <p v-if="t.summary" class="ka__topic-sum">{{ t.summary }}</p>
              </li>
            </ul>
          </div>
        </div>
      </div>

      <div v-if="asking" class="ka__msg ka__msg--assistant">
        <span class="ka__who">心理知识助手</span>
        <div class="ka__bubble ka__bubble--typing">
          <span class="ka__dot" /><span class="ka__dot" /><span class="ka__dot" />
        </div>
      </div>
    </div>

    <div class="ka__input">
      <el-input
        v-model="draft"
        type="textarea"
        :rows="2"
        resize="none"
        maxlength="500"
        placeholder="描述一下学生的情况，回车发送（Shift+回车换行）"
        @keydown.enter.exact.prevent="send()"
      />
      <el-button type="primary" :loading="asking" @click="send()">发送</el-button>
    </div>
  </div>
</template>

<style scoped>
.ka {
  display: flex;
  flex-direction: column;
  height: 100%;
  min-height: 420px;
}

.ka__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  padding-bottom: 10px;
  border-bottom: 1px solid var(--xy-border);
}

.ka__title {
  margin: 0;
  font-size: 15px;
  font-weight: 600;
  color: var(--xy-text);
}

.ka__sub {
  margin: 4px 0 0;
  font-size: 12px;
  color: var(--xy-text-muted);
  line-height: 1.6;
}

.ka__list {
  flex: 1;
  overflow-y: auto;
  padding: 14px 2px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.ka__empty {
  padding: 8px 0;
}

.ka__empty-tip {
  margin: 0 0 10px;
  font-size: 12.5px;
  color: var(--xy-text-muted);
}

.ka__chips {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.ka__chip {
  max-width: 100%;
  padding: 7px 12px;
  font-size: 12.5px;
  line-height: 1.5;
  font-family: inherit;
  text-align: left;
  color: var(--xy-primary);
  background: var(--xy-primary-bg);
  border: 1px solid var(--xy-primary-lighter);
  border-radius: 10px;
  cursor: pointer;
  transition: all 0.15s ease;
}

.ka__chip:hover {
  background: #fff;
  border-color: var(--xy-primary);
}

.ka__msg {
  display: flex;
  flex-direction: column;
  gap: 4px;
  max-width: 92%;
}

.ka__msg--user {
  align-self: flex-end;
  align-items: flex-end;
}

.ka__who {
  font-size: 11.5px;
  color: var(--xy-text-muted);
}

.ka__bubble {
  padding: 10px 13px;
  font-size: 13.5px;
  line-height: 1.75;
  color: var(--xy-text);
  background: #fff;
  border: 1px solid var(--xy-border);
  border-radius: 12px;
  word-break: break-word;
}

.ka__msg--user .ka__bubble {
  color: #fff;
  background: var(--xy-primary);
  border-color: var(--xy-primary);
  white-space: pre-wrap;
}

.ka__msg--failed .ka__bubble {
  color: var(--xy-text-muted);
  background: #fdf6f6;
  border-color: var(--xy-risk-high-bg, #fdeceb);
}

.ka__bubble--crisis {
  border-color: var(--xy-risk-high-bg, #fdeceb);
  background: #fffafa;
}

.ka__crisis-tip {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  margin: 0 0 8px;
  padding: 8px 10px;
  font-size: 12.5px;
  line-height: 1.6;
  color: var(--xy-risk-high, #c45656);
  background: var(--xy-risk-high-bg, #fdeceb);
  border-radius: 8px;
}

/* 模型的三段回答里有「」小标题，行距放宽一点，念起来才像人话 */
.ka__text {
  margin: 0;
  white-space: pre-wrap;
}

.ka__topics {
  margin-top: 12px;
  padding-top: 10px;
  border-top: 1px dashed var(--xy-border);
}

.ka__topics-head {
  margin: 0 0 6px;
  font-size: 11.5px;
  color: var(--xy-text-muted);
}

.ka__topic-list {
  margin: 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.ka__topic {
  padding: 8px 10px;
  background: var(--xy-bg, #f8f9fb);
  border-radius: 8px;
}

.ka__topic-title {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--xy-text);
}

.ka__topic-meta {
  margin-left: 6px;
  font-size: 11.5px;
  color: var(--xy-text-muted);
}

.ka__topic-sum {
  margin: 4px 0 0;
  font-size: 12px;
  line-height: 1.65;
  color: var(--xy-text-muted);
}

.ka__bubble--typing {
  display: inline-flex;
  gap: 4px;
  align-items: center;
  padding: 14px 16px;
}

.ka__dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--xy-text-muted);
  animation: ka-blink 1.2s infinite;
}

.ka__dot:nth-child(2) {
  animation-delay: 0.2s;
}

.ka__dot:nth-child(3) {
  animation-delay: 0.4s;
}

@keyframes ka-blink {
  0%, 60%, 100% { opacity: 0.25; }
  30% { opacity: 1; }
}

.ka__input {
  display: flex;
  gap: 8px;
  align-items: flex-end;
  padding-top: 10px;
  border-top: 1px solid var(--xy-border);
}

@media (max-width: 640px) {
  .ka__msg {
    max-width: 100%;
  }
}
</style>
