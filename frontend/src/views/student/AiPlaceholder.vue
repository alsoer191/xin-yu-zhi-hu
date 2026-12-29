<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { chat, clearAiSession, getAiHistory, getAiStatus } from '@/api/ai'
import { getSettings, updateSettings } from '@/api/settings'
import AmbientPlayer from '@/components/pet/AmbientPlayer.vue'
import {
  canListen,
  canSpeak,
  listVoices,
  zhVoices,
  listen,
  speak,
  stopSpeaking,
} from '@/utils/speech'

/**
 * AI 树洞。
 *
 * 已接入 DeepSeek（后端 AiService 服务端调用，key 不下发前端），做**共情陪伴**。
 *
 * ── 这一版的变化：接上上下文记忆（任务13） ──
 *
 * 上一版刻意不做多轮。现在做了，边界却要说得更清楚，否则"记忆"会变成隐私问题：
 *   1. **服务端记，前端不记**。前端只持有 sessionId，历史永远由后端按
 *      (sessionId, userId) 从 ai_chat_message 表里取 —— 历史一旦能在前端拼，
 *      模型就能被诱导扮演不受限定的角色。
 *   2. **不进任何预警判定**。树洞的前提是"可以随便说"，如果聊两句就被报送辅导员，
 *      这个功能就没人敢用了。危机词命中走的是固定话术 + 热线，不落工程单。
 *   3. **长期 / 短期只差带几轮进上下文**，不是"存不存"。两者都会落库，
 *      否则刷新一下就断片。轮数上限由后端下发（longTermTurns / shortTermTurns）。
 *
 * 页面上的开关直接写 user_settings，和「基础配置」页是同一个字段，改哪边都同步。
 */

const loading = ref(true)
const status = ref(null)
const input = ref('')
const sending = ref(false)
const messages = ref([])
const scrollEl = ref(null)

/** 当前会话号。为空 = 下一句话会新开一段会话 */
const sessionId = ref('')
/** 用户偏好（本轮只关心 contextLongTerm 与两个轮数上限） */
const settings = ref(null)

const longTerm = computed({
  get: () => settings.value?.contextLongTerm !== false,
  set: async (v) => {
    const prev = settings.value?.contextLongTerm
    settings.value = { ...(settings.value || {}), contextLongTerm: v }
    try {
      await updateSettings({ contextLongTerm: v })
      ElMessage.success(v ? '已切换为长期记忆' : '已切换为短期记忆')
    } catch {
      // 回滚：开关停在用户点之前的位置，避免"界面说改了、实际没改"
      settings.value = { ...(settings.value || {}), contextLongTerm: prev }
    }
  },
})

/** 当前策略下会带进上下文的轮数，用于文案 */
const turnsHint = computed(() => {
  if (!settings.value) return ''
  const n = longTerm.value ? settings.value.longTermTurns : settings.value.shortTermTurns
  return `当前策略最多带回最近 ${n} 轮对话`
})

async function loadStatus() {
  loading.value = true
  try {
    status.value = await getAiStatus()
  } catch {
    status.value = { enabled: false, msg: 'AI 模块状态获取失败' }
  } finally {
    loading.value = false
  }
}

/**
 * 恢复最近一段会话。
 *
 * 只在首次进入页面时调一次：用户从别的页面切回来，聊天记录不应消失。
 * 取历史失败**不打断页面**——树洞最不该出现的场景就是"打不开"，
 * 所以这里静默失败，下一页仍然可以正常开聊（后端会新开一段会话）。
 */
async function restoreLastSession() {
  try {
    // 长期记忆下直接问后端"我最近那段会话"，比前端自己存 localStorage 可靠：
    // 换设备、清缓存之后仍然接得上，也不会把会话号暴露在浏览器存储里。
    const list = await getAiHistory()
    if (Array.isArray(list) && list.length) {
      messages.value = list.map((m) => ({
        role: m.role === 'user' ? 'user' : 'ai',
        content: m.content,
        crisis: Boolean(m.crisis),
      }))
      sessionId.value = list[0].sessionId || ''
      scrollToBottom()
    }
  } catch {
    /* 静默：新会话从空白开始 */
  }
}

onMounted(async () => {
  const [s] = await Promise.all([
    getSettings().catch(() => null),
    loadStatus(),
  ])
  if (s) settings.value = s
  await restoreLastSession()
  // 音色列表要等 settings 到位才知道选哪个，所以放在这里而不是独立 onMounted
  await initVoice()
})

async function scrollToBottom() {
  await nextTick()
  if (scrollEl.value) {
    scrollEl.value.scrollTop = scrollEl.value.scrollHeight
  }
}

/**
 * 语音（任务7："语言朗诵（可换音色）、语音输入"）。
 *
 * ── 三条边界 ──
 * 1. **没有能力就不显示按钮**。Firefox 没有听写、老浏览器没有合成，
 *    给一个点了没反应的按钮，比不给更伤人。
 * 2. **听写会把声音发给浏览器厂商**（Chrome 走 Google）。
 *    树洞的整个前提是"可以随便说"，所以第一次点麦克风必须先说明这一点，
 *    而不是让人以为这些话只在自己手机上转了一圈。
 * 3. **朗读的是 AI 的回复，不是学生自己的话**。学生写的字他自己认得，
 *    需要被念出来的是机器生成的那段。
 */
const speechable = canSpeak()
const listenable = canListen()
const listening = ref(false)
/** 环境音面板是否展开：点输入栏右侧的音符图标切换 */
const ambientOpen = ref(false)
const autoRead = ref(false)
const speakingIdx = ref(-1)
let recognizer = null

/** 音色列表与朗读偏好来自 settings；音色名存后端，换设备也一样 */
const voiceOptions = ref([])
const voiceName = ref('')
const voiceRate = ref(1)

async function initVoice() {
  if (!speechable) return
  const voices = zhVoices(await listVoices())
  voiceOptions.value = voices.map((v) => ({ label: v.name, value: v.name }))
  // 设置里存过就用存的；没存过就留空 = 系统默认音色
  voiceName.value = settings.value?.aiVoice || ''
  voiceRate.value = Number(settings.value?.aiVoiceRate) || 1
}

function toggleListen() {
  if (listening.value) {
    recognizer?.stop()
    listening.value = false
    return
  }
  const proceed = async () => {
    listening.value = true
    recognizer = listen({
      onResult: (text) => {
        input.value = input.value ? `${input.value} ${text}` : text
      },
      onError: (msg) => {
        listening.value = false
        ElMessage.warning(msg)
      },
    })
    // 识别结束（无论是说完了还是出错）都要把按钮状态复位
    const reset = () => {
      listening.value = false
      recognizer = null
    }
    setTimeout(() => {
      if (recognizer) {
        // 用一个轮询兜住 onend：不同浏览器对"结束"的通知不一致
        const timer = setInterval(() => {
          if (!recognizer) return clearInterval(timer)
          reset()
          clearInterval(timer)
        }, 1500)
      }
    }, 1500)
  }

  // 第一次用先说明"声音会离开本机"
  if (!localStorage.getItem('xinyu_speech_notice')) {
    ElMessageBox.confirm(
      '语音输入由浏览器自带的识别完成，你的声音会被发送到浏览器厂商的服务器转成文字（Chrome 是 Google）。' +
        '如果你介意，可以继续用打字。',
      '关于语音输入',
      { confirmButtonText: '我知道了，开始说话', cancelButtonText: '还是打字吧', type: 'info' },
    )
      .then(() => {
        localStorage.setItem('xinyu_speech_notice', '1')
        proceed()
      })
      .catch(() => {})
    return
  }
  proceed()
}

async function readAloud(text, idx) {
  if (!speechable) return
  if (speakingIdx.value === idx) {
    stopSpeaking()
    speakingIdx.value = -1
    return
  }
  stopSpeaking()
  speakingIdx.value = idx
  await speak(text, {
    voiceName: voiceName.value,
    rate: voiceRate.value,
    onEnd: () => {
      speakingIdx.value = -1
    },
  })
}

async function saveVoice(next) {
  const prev = { aiVoice: voiceName.value, aiVoiceRate: voiceRate.value }
  voiceName.value = next.aiVoice ?? voiceName.value
  voiceRate.value = next.aiVoiceRate ?? voiceRate.value
  try {
    await updateSettings(next)
  } catch {
    voiceName.value = prev.aiVoice
    voiceRate.value = prev.aiVoiceRate
  }
}

onBeforeUnmount(() => {
  stopSpeaking()
  recognizer?.stop()
})
async function send() {
  const text = input.value.trim()
  if (!text || sending.value) return

  messages.value.push({ role: 'user', content: text })
  input.value = ''
  sending.value = true
  scrollToBottom()

  try {
    const data = await chat({
      message: text,
      // 上一轮拿到的会话号带回去 → 后端据此把历史拼进上下文。
      // 首轮留空，后端新开一段并下发 sessionId。
      sessionId: sessionId.value || undefined,
    })
    if (data.sessionId) sessionId.value = data.sessionId
    messages.value.push({ role: 'ai', content: data.reply, crisis: Boolean(data.crisis) })
    // 开着自动朗读就把这条念出来。
    // 危机回复不自动念：那段话是"请立刻联系真人"，用机器声音念出来
    // 会削弱它的分量，而且可能盖住学生正在读的文字。
    if (autoRead.value && !data.crisis) {
      await nextTick()
      readAloud(data.reply, messages.value.length - 1)
    }
  } catch {
    messages.value.push({
      role: 'ai',
      content: '请求失败。如果你现在需要有人陪伴，可以拨打全国心理援助热线 12356。',
      crisis: false,
    })
  } finally {
    sending.value = false
    scrollToBottom()
  }
}

/** 换个话题：清空这段会话，下一句从零开始 */
async function restart() {
  if (!sessionId.value) return
  try {
    await clearAiSession(sessionId.value)
  } catch {
    /* 即便清空失败也要把本地清掉，否则用户会以为"没说清" */
  }
  messages.value = []
  sessionId.value = ''
  ElMessage.success('已开始新的一段对话')
}

const HOTLINES = [
  { name: '全国心理援助热线', number: '12356' },
  { name: '希望 24 热线', number: '400-161-9995' },
]
</script>

<template>
  <div class="xy-page">
    <h1 class="xy-page-title">AI 树洞</h1>
    <p class="xy-page-desc">一个可以匿名说说话的地方。我会认真听，但不判断、不诊断。</p>

    <div class="ai">
      <!-- 左：状态与边界说明 -->
      <div class="ai__left">
        <div class="ai__status xy-card">
          <div class="ai__status-head">
            <el-icon :size="18"><MagicStick /></el-icon>
            <span>模块状态</span>
            <el-tag
              size="small"
              :type="status?.enabled ? 'success' : 'warning'"
              effect="plain"
              round
            >
              {{ status?.enabled ? '在线' : '开发中' }}
            </el-tag>
          </div>

          <el-skeleton v-if="loading" :rows="2" animated />

          <template v-else>
            <p class="ai__status-msg">{{ status?.msg }}</p>
            <p class="ai__status-meta">
              由 {{ status?.provider || 'DeepSeek' }} 提供对话能力，回复由 AI 生成，
              仅作情绪陪伴，不代表任何诊断结论。
            </p>
          </template>
        </div>

        <!--
          环境音（任务7 "音乐播放"）以前放在这一栏，现在挪到右边输入栏下方的折叠面板：
          它的心流是"边聊边听"，放在左栏要来回看两处。左栏这格改为一句入口提示，
          让不知道有一个环境音的人也知道它在右边。
        -->

        <div class="ai__ambient-tip xy-card">
          <el-icon :size="16"><Headset /></el-icon>
          <p>
            想有点声音陪着的话，点对话输入框右边的
            <b>耳机图标</b>，可以开细雨、炉火、呼吸三段环境音，不会盖住聊天。
          </p>
        </div>

        <div class="ai__boundary xy-card">
          <div class="xy-card-title">树洞能做什么、不能做什么</div>
          <ul class="ai__boundary-list">
            <li><b>能</b>：听你说说最近的心情，陪你梳理情绪，给一些通用的放松、作息建议。</li>
            <li><b>不能</b>：不做诊断、不判断你有没有问题、不推荐药物。</li>
            <li><b>危机时刻</b>：如果你提到想伤害自己，我会停下来，先陪你找到真人帮忙，而不是继续聊下去。</li>
          </ul>
        </div>

        <!--
          记忆开关（任务13）。

          为什么放在树洞页而不是只在「基础配置」里：这是**影响当前这段对话质量**的设置，
          用户在这里调完下一句就能感受到差别；藏进设置页的话，没人会为了"让 AI 记住"
          专门去翻设置。
          两边写的是同一个 user_settings 字段，所以在哪边改都同步。
        -->
        <div class="ai__memory xy-card">
          <div class="ai__memory-head">
            <el-icon :size="16"><Timer /></el-icon>
            <span>上下文记忆</span>
            <el-switch
              v-model="longTerm"
              size="small"
              active-text="长期"
              inactive-text="短期"
              inline-prompt
              style="margin-left: auto"
            />
          </div>
          <p class="ai__memory-tip">
            {{ longTerm ? '长期记忆：下次打开还能接着聊。' : '短期记忆：每次打开都从头开始。' }}
            <span v-if="turnsHint">{{ turnsHint }}。</span>
          </p>

          <el-collapse class="ai__memory-more">
            <el-collapse-item title="记忆到底存在哪、会不会被看到？" name="1">
              <p class="ai__memory-body">
                存在本系统自己的对话表里，只和你这个账号绑定，只用来把上下文发给模型；
                <b>不参与任何预警判定</b>——你在这里说的话不会变成辅导员那边的工单。
                想彻底清掉，点下面的「重新开始」，那段对话会从库里删掉。
              </p>
            </el-collapse-item>
          </el-collapse>

          <el-button
            v-if="sessionId"
            size="small"
            plain
            class="ai__memory-reset"
            @click="restart"
          >
            换个话题（清空这段对话）
          </el-button>
        </div>

        <div class="ai__hotline xy-card">
          <div class="xy-card-title">此刻就能用到的资源</div>
          <a v-for="h in HOTLINES" :key="h.number" class="ai__hotline-item" :href="`tel:${h.number.replace(/-/g, '')}`">
            <span>{{ h.name }}</span>
            <b>{{ h.number }}</b>
          </a>
          <p class="ai__hotline-tip">
            也可以在「心理测评」页完成一次筛查，结果页会给出针对你的调适方案。
          </p>
        </div>
      </div>

      <!-- 右：对话区 -->
      <div class="ai__chat xy-card">
        <div ref="scrollEl" class="ai__chat-messages">
          <div v-if="messages.length === 0" class="ai__chat-hint">
            <el-icon :size="26"><ChatDotRound /></el-icon>
            <p>和树洞说点什么</p>
            <span>我不保存你说的话，也不评价你。只是安静地听。</span>
          </div>

          <template v-for="(msg, i) in messages" :key="i">
            <div class="ai__msg" :class="`ai__msg--${msg.role}`">
              {{ msg.content }}
              <button
                v-if="speechable && msg.role === 'ai'"
                type="button"
                class="ai__read"
                :aria-label="speakingIdx === i ? '停止朗读' : '朗读这条回复'"
                @click.stop="readAloud(msg.content, i)"
              >
                {{ speakingIdx === i ? '■ 停' : '🔊 听' }}
              </button>
            </div>
            <div v-if="msg.crisis" class="ai__crisis-note">
              <el-icon :size="14"><WarningFilled /></el-icon>
              <span>如果你此刻很不好受，请优先联系真人：热线 12356，或学院值班辅导员。</span>
            </div>
          </template>

          <div v-if="sending" class="ai__msg ai__msg--ai ai__msg--typing">正在回复…</div>
        </div>

        <!--
          输入栏（任务7 语音输入 / 语音朗诵）。
          麦克风和喇叭都是**按能力出现**的：浏览器没有就不渲染，
          不给一个点了没反应的按钮。自动朗读开关默认关 ——
          在图书馆或宿舍偷偷打开这一页时，突然出声是很冒犯的事。
        -->
        <!--
          输入栏的排布变了（优化7）：
          输入框占满一行，两个圆形图标按钮与"发送"落在同一行右侧。
          原来麦克风是 el-button 的方角图标按钮，被压在输入栏里只露出一半，
          截图里那个"很丑、还被遮住"的就是它。
        -->
        <div class="ai__chat-input">
          <el-input
            v-model="input"
            placeholder="说点什么…"
            :disabled="sending"
            :maxlength="2000"
            @keyup.enter="send"
          />
          <div class="ai__chat-actions">
            <!-- 麦克风：收音时换成"停止"并在外面套一圈呼吸环。
                 这比单纯把图标变红更能说明"它正在听"——学生按住说话时
                 最怕的就是不确定到底录上了没有。 -->
            <el-tooltip v-if="listenable" :content="listening ? '点击停止' : '语音输入'" placement="top">
              <button
                type="button"
                class="ai__icon-btn ai__icon-btn--mic"
                :class="{ 'ai__icon-btn--live': listening, 'ai__icon-btn--pulse': listening }"
                :aria-label="listening ? '停止录音' : '语音输入'"
                :aria-pressed="listening"
                @click="toggleListen"
              >
                <el-icon :size="18">
                  <component :is="listening ? 'Mute' : 'Microphone'" />
                </el-icon>
              </button>
            </el-tooltip>
            <!-- 环境音：Element Plus 的图标集里没有音符（只有 Headset/VideoPlay 这类），
                 所以这一个用内联 SVG 画，跟旁边的线性图标保持同一笔画粗细。
                 耳机图标表达的是"戴耳机听课"，而这里是"放点背景声音"，
                 音符才说得清。 -->
            <el-tooltip :content="ambientOpen ? '收起环境音' : '环境音'" placement="top">
              <button
                type="button"
                class="ai__icon-btn"
                :class="{ 'ai__icon-btn--live': ambientOpen }"
                :aria-label="ambientOpen ? '收起环境音' : '打开环境音'"
                :aria-pressed="ambientOpen"
                @click="ambientOpen = !ambientOpen"
              >
                <svg
                  class="ai__icon-music"
                  viewBox="0 0 24 24"
                  width="18"
                  height="18"
                  fill="none"
                  stroke="currentColor"
                  stroke-width="1.8"
                  stroke-linecap="round"
                  stroke-linejoin="round"
                  aria-hidden="true"
                >
                  <!-- 一个八分音符：符头 + 符干 + 符尾 -->
                  <circle cx="8" cy="17" r="2.6" />
                  <path d="M10.6 17V5.2" />
                  <path d="M10.6 5.2c2.6.6 4.2 1.8 4.6 3.9" />
                </svg>
              </button>
            </el-tooltip>
            <el-button type="primary" :loading="sending" @click="send">发送</el-button>
          </div>
        </div>

        <!-- 环境音：点音符图标从下面展开。用的是现成的 AmbientPlayer（Web Audio 实时合成），
             不接任何外部音乐 API —— 宿舍断网时它照样能响。
             注意用 v-show 不用 v-if：v-if 每次收起都会把 AudioContext 销毁重建，
             耳机会"咔"一声，而学生正是在反复开合这个面板。 -->
        <transition name="ai-slide">
          <div v-show="ambientOpen" class="ai__ambient">
            <AmbientPlayer />
          </div>
        </transition>

        <div v-if="speechable" class="ai__voice">
          <button
            type="button"
            class="ai__voice-auto"
            :class="{ 'ai__voice-auto--on': autoRead }"
            @click="autoRead = !autoRead; autoRead && messages.length && readAloud(messages[messages.length - 1].content, messages.length - 1)"
          >
            <el-icon :size="13"><Headset /></el-icon>
            {{ autoRead ? '正在自动朗读' : '自动朗读回复' }}
          </button>

          <el-select
            v-if="autoRead || voiceOptions.length"
            v-model="voiceName"
            size="small"
            clearable
            filterable
            placeholder="系统默认音色"
            class="ai__voice-pick"
            @change="(v) => saveVoice({ aiVoice: v || '' })"
          >
            <el-option v-for="v in voiceOptions" :key="v.value" :label="v.label" :value="v.value" />
          </el-select>

          <el-slider
            v-if="autoRead"
            v-model="voiceRate"
            :min="0.6"
            :max="1.6"
            :step="0.1"
            size="small"
            class="ai__voice-rate"
            @change="(v) => saveVoice({ aiVoiceRate: v })"
          />
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.ai {
  display: grid;
  grid-template-columns: minmax(320px, 1fr) minmax(340px, 1.2fr);
  gap: 16px;
  align-items: start;
}

.ai__left {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.ai__status-head {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 14px;
  font-weight: 600;
  color: var(--xy-text);
  margin-bottom: 14px;
}

.ai__status-head :deep(.el-icon) {
  color: var(--xy-accent);
}

.ai__status-head :deep(.el-tag) {
  margin-left: auto;
}

.ai__status-msg {
  font-size: 13.5px;
  line-height: 1.8;
  color: var(--xy-text-regular);
  margin-bottom: 8px;
}

.ai__status-meta {
  font-size: 12px;
  line-height: 1.75;
  color: var(--xy-text-muted);
}

.ai__boundary-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
  font-size: 12.5px;
  line-height: 1.75;
  color: var(--xy-text-muted);
}

.ai__boundary-list li b {
  display: inline-block;
  margin-right: 6px;
  color: var(--xy-text);
  font-weight: 600;
}

.ai__hotline-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 9px 12px;
  border-radius: var(--xy-radius-sm);
  background: var(--xy-surface-2);
  font-size: 13px;
  color: var(--xy-text-regular);
  margin-bottom: 8px;
  transition: all 0.15s ease;
}

.ai__hotline-item:hover {
  background: var(--xy-primary-lighter);
}

.ai__hotline-item b {
  color: var(--xy-primary);
  font-variant-numeric: tabular-nums;
}

.ai__hotline-tip {
  font-size: 12px;
  line-height: 1.7;
  color: var(--xy-text-placeholder);
  margin-top: 10px;
}

/* ── 记忆开关 ── */
.ai__memory-head {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 14px;
  font-weight: 600;
  color: var(--xy-text);
}

.ai__memory-head :deep(.el-icon) {
  color: var(--xy-accent);
}

.ai__memory-tip {
  margin-top: 10px;
  font-size: 12.5px;
  line-height: 1.75;
  color: var(--xy-text-muted);
}

.ai__memory-more {
  margin-top: 6px;
  border-top: none;
}

.ai__memory-more :deep(.el-collapse-item__header) {
  height: 30px;
  font-size: 12px;
  color: var(--xy-text-placeholder);
  background: transparent;
  border-bottom: none;
}

.ai__memory-more :deep(.el-collapse-item__wrap) {
  background: transparent;
  border-bottom: none;
}

.ai__memory-more :deep(.el-collapse-item__content) {
  padding-bottom: 4px;
}

.ai__memory-body {
  font-size: 12px;
  line-height: 1.8;
  color: var(--xy-text-muted);
}

.ai__memory-body b {
  color: var(--xy-text-regular);
}

.ai__memory-reset {
  margin-top: 8px;
  width: 100%;
}

/* ── 对话区 ── */
.ai__chat {
  display: flex;
  flex-direction: column;
  height: 520px;
  padding: 0;
  overflow: hidden;
}

.ai__chat-messages {
  flex: 1;
  overflow-y: auto;
  padding: 20px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.ai__chat-hint {
  margin: auto;
  text-align: center;
  color: var(--xy-text-placeholder);
}

.ai__chat-hint :deep(.el-icon) {
  color: var(--xy-border-strong);
  margin-bottom: 10px;
}

.ai__chat-hint p {
  font-size: 14px;
  color: var(--xy-text-muted);
  margin-bottom: 6px;
}

.ai__chat-hint span {
  font-size: 12px;
  line-height: 1.7;
  display: block;
  max-width: 240px;
  margin: 0 auto;
}

.ai__msg {
  max-width: 78%;
  padding: 10px 14px;
  border-radius: 12px;
  font-size: 13px;
  line-height: 1.75;
  white-space: pre-wrap;
}

.ai__msg--user {
  align-self: flex-end;
  background: var(--xy-primary);
  color: #fff;
  border-bottom-right-radius: 4px;
}

.ai__msg--ai {
  align-self: flex-start;
  background: var(--xy-bg-deep);
  color: var(--xy-text-regular);
  border-bottom-left-radius: 4px;
}

.ai__msg--typing {
  color: var(--xy-text-placeholder);
  font-style: italic;
}

.ai__crisis-note {
  align-self: flex-start;
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 8px 12px;
  border-radius: var(--xy-radius-sm);
  background: var(--xy-risk-high-bg, #fdeaea);
  color: var(--xy-risk-high, #c0392b);
  font-size: 12px;
  line-height: 1.6;
}

.ai__crisis-note :deep(.el-icon) {
  flex: none;
}

.ai__chat-input {
  flex: none;
  display: flex;
  gap: 8px;
  padding: 14px 16px;
  border-top: 1px solid var(--xy-border);
}

@media (max-width: 900px) {
  .ai {
    grid-template-columns: 1fr;
  }
}

/* ── 输入栏的圆形图标按钮（优化7） ──
   麦克风与环境音都做成 34px 的正圆：方角图标按钮挤在输入框右边时，
   视觉上像"三个长度不一的方块"，而圆形在圆角输入框旁边更服帖。
   悬停与"正在用"各有一套颜色，且正在用的时候描边变实——只看一眼就知道麦克风还在收音。 */
.ai__chat-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex: none;
}

.ai__icon-btn {
  display: grid;
  place-items: center;
  width: 34px;
  height: 34px;
  padding: 0;
  border-radius: 50%;
  border: 1px solid var(--xy-border);
  background: #fff;
  color: var(--xy-text-secondary);
  cursor: pointer;
  transition:
    background 0.16s ease,
    color 0.16s ease,
    border-color 0.16s ease,
    transform 0.16s ease;
}

.ai__icon-btn:hover {
  background: var(--xy-primary-lighter);
  border-color: var(--xy-primary);
  color: var(--xy-primary-dark);
  transform: translateY(-1px);
}

.ai__icon-btn:focus-visible {
  outline: 2px solid var(--xy-primary);
  outline-offset: 2px;
}

/* 正在收音 / 环境音正开着 */
.ai__icon-btn--live {
  background: var(--xy-primary);
  border-color: var(--xy-primary);
  color: #fff;
}

.ai__icon-btn--live:hover {
  background: var(--xy-primary-dark);
  border-color: var(--xy-primary-dark);
  color: #fff;
}

/*
 * 正在录音的呼吸环。
 *
 * 用 ::after 画一圈从图标边缘往外扩散、同时淡出的圆：
 * 这比让按钮本身放大更耐看（缩放会推挤旁边的按钮，一抖一抖的）。
 * 光晕用 --xy-primary 的浅色，跟"已激活"的实心底色同色系，读起来是一件事。
 */
.ai__icon-btn--pulse {
  position: relative;
}

.ai__icon-btn--pulse::after {
  content: '';
  position: absolute;
  inset: -3px;
  border-radius: 50%;
  border: 2px solid var(--xy-primary);
  animation: ai-mic-pulse 1.6s ease-out infinite;
  pointer-events: none;
}

@keyframes ai-mic-pulse {
  0% {
    transform: scale(0.92);
    opacity: 0.65;
  }
  70% {
    transform: scale(1.32);
    opacity: 0;
  }
  100% {
    transform: scale(1.32);
    opacity: 0;
  }
}

/* 系统里开了"减少动态效果"的人只需要静态的红色状态，不要一圈圈扩散 */
@media (prefers-reduced-motion: reduce) {
  .ai__icon-btn--pulse::after {
    animation: none;
    opacity: 0.4;
  }
}

.ai__icon-music {
  display: block;
}

.ai__icon-btn:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}

/* 折叠面板：环境音挂在输入栏下面，展开时不要用 v-if，
   否则每次收起都会把 AudioContext 销毁重建（耳机会"咔"一声） */
.ai__ambient {
  padding: 0 16px 12px;
  border-top: 1px dashed var(--xy-border);
}

.ai__ambient :deep(.ambient) {
  margin: 0;
  box-shadow: none;
  border: none;
  background: transparent;
}

.ai-slide-enter-active,
.ai-slide-leave-active {
  transition:
    opacity 0.18s ease,
    max-height 0.22s ease;
  overflow: hidden;
  max-height: 320px;
}

.ai-slide-enter-from,
.ai-slide-leave-to {
  opacity: 0;
  max-height: 0;
}

/* 左栏的环境音入口提示 */
.ai__ambient-tip {
  display: flex;
  gap: 10px;
  align-items: flex-start;
  background: var(--xy-primary-lighter);
  border-color: transparent;
}

.ai__ambient-tip :deep(.el-icon) {
  color: var(--xy-primary-dark);
  margin-top: 2px;
  flex: none;
}

.ai__ambient-tip p {
  font-size: 12.5px;
  line-height: 1.8;
  color: var(--xy-text-regular);
}

/* ── 语音（任务7） ── */
.ai__voice {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-top: 8px;
  padding-top: 8px;
  border-top: 1px dashed var(--xy-border, #e8e4de);
}

.ai__voice-auto {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 3px 9px;
  border-radius: 999px;
  border: 1px solid var(--xy-border, #e8e4de);
  background: transparent;
  font-size: 11.5px;
  color: var(--xy-text-muted, #7d766e);
  cursor: pointer;
  font-family: inherit;
  white-space: nowrap;
}

.ai__voice-auto--on {
  border-color: var(--xy-accent, #7b8fc7);
  background: var(--xy-accent-soft, #eef2fb);
  color: var(--xy-accent, #5a6ea8);
}

.ai__voice-pick {
  width: 150px;
}

.ai__voice-rate {
  flex: 1;
  min-width: 80px;
}

/* 每条 AI 回复右下角的「听」：不抢眼，但能看见 */
.ai__read {
  display: inline-block;
  margin-left: 8px;
  padding: 0 6px;
  border: none;
  border-radius: 6px;
  background: transparent;
  font-size: 11px;
  color: var(--xy-text-placeholder, #a8a29a);
  cursor: pointer;
  font-family: inherit;
  vertical-align: baseline;
}

.ai__read:hover {
  background: rgba(120, 110, 100, 0.08);
  color: var(--xy-text-muted, #7d766e);
}</style>
