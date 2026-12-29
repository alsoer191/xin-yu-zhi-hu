<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { changePassword, getSettings, updateSettings } from '@/api/settings'

/**
 * 基础配置（任务12）。
 *
 * 六项里五项是**偏好**（存在 user_settings），一项是**操作**（改密码）。
 *
 * ── 为什么改密码不叫"密码配置" ──
 *
 * 任务书写的是"密码的重置问题"。它不是可以"设为开/关"的状态，而是一次动作：
 * 输入旧密码 → 校验 → 换新的。如果真做成一个开关，代价是有人把开关打开、
 * 以为密码已经重置了，实际什么都没发生。所以这里做成一整块表单，点按钮才生效。
 *
 * ── 为什么每个开关改完立刻提交，而不是攒起来点"保存" ──
 *
 * 这六项**没有互相依赖**：调大桌宠不影响记忆策略，关掉语音不影响密码。
 * 攒着提交只会多出"改了但忘了点保存"这种可以避免的失败，还会让"存没存成功"
 * 变得不可见 —— 立刻提交才有"点了就是生效了"的确定性。
 * 失败时把开关拨回去，不让界面和真实状态分叉。
 *
 * ── 桌宠 / 语音这两项的落点是"偏好"，不是"能力" ──
 *
 * 后端不因为有这个开关就放行或拒绝任何请求。桌宠是否渲染、语音输入是否自动开麦，
 * 都在前端读取这个偏好来决定。把它想成"我的默认设置"，而不是"权限"。
 */

/**
 * variant：学生端（默认）与老师端（psych/counselor）共用同一套偏好字段，
 * 但**该看的东西不同**：
 *   · 学生端：桌宠 + 语音（树洞要用）+ 对话记忆 + 密码
 *   · 老师端：桌宠 + 密码。老师不用 AI 树洞，放"朗读音色/语速""对话记忆"
 *     只会让人疑惑"我什么时候用过这些"，而对话记忆那段还写着"树洞里的聊天"。
 * 用 prop 而不是拆两个页面：字段与保存逻辑完全一致，
 * 拆开会变成两份要同步的表单（改一个默认值要改两处，必然漂移）。
 */
const props = defineProps({
  variant: { type: String, default: 'student' },
})

const isStudent = computed(() => props.variant === 'student')

const loading = ref(true)

/** 后端下发的完整配置；两个 *Turns 是只读的轮数上限，用于文案 */
const store = ref(null)

const saving = reactive({})

/** 表单模型的默认值——与后端 UserSettingsVO 的默认值一致，避免首屏闪一下 */
const form = reactive({
  petEnabled: true,
  petScale: 1.0,
  aiVoice: '',
  aiVoiceRate: 1.0,
  contextLongTerm: true,
  speechEnabled: true,
})

async function load() {
  loading.value = true
  try {
    const data = await getSettings()
    store.value = data
    Object.assign(form, {
      petEnabled: data.petEnabled !== false,
      petScale: Number(data.petScale ?? 1),
      aiVoice: data.aiVoice || '',
      aiVoiceRate: Number(data.aiVoiceRate ?? 1),
      contextLongTerm: data.contextLongTerm !== false,
      speechEnabled: data.speechEnabled !== false,
    })
  } catch {
    ElMessage.error('配置读取失败，请稍后重试')
  } finally {
    loading.value = false
  }
}

onMounted(load)

/**
 * 提交一个字段。
 *
 * 只发**改动的那个字段**（后端是部分更新语义）：如果把整个 form 都发上去，
 * 并发期间在另一台设备改过的字段会被这里的旧值覆盖掉。
 * 失败时回滚到上一个值，保证"界面显示"与"服务端状态"一致。
 */
async function save(key, next) {
  const prev = store.value ? store.value[key] : undefined
  form[key] = next
  saving[key] = true
  try {
    const data = await updateSettings({ [key]: next })
    store.value = data
    Object.assign(form, {
      petEnabled: data.petEnabled !== false,
      petScale: Number(data.petScale ?? 1),
      aiVoice: data.aiVoice || '',
      aiVoiceRate: Number(data.aiVoiceRate ?? 1),
      contextLongTerm: data.contextLongTerm !== false,
      speechEnabled: data.speechEnabled !== false,
    })
    ElMessage.success('已保存')
    // 桌宠那两个字段直接广播出去：左右/上下不同组件、不经过任何 store，
    // 桌面助手收到就立刻按新尺寸重新落位，不必等刷新
    if (key === 'petEnabled' || key === 'petScale') {
      window.dispatchEvent(new Event('xinyu:pet-scale'))
    }
  } catch {
    form[key] = prev
  } finally {
    saving[key] = false
  }
}

/** 滑块停下再发请求，拖动过程中不要每个像素都调一次接口 */
function saveScale(v) {
  if (Math.abs(Number(store.value?.petScale ?? 1) - v) < 0.001) return
  save('petScale', v)
}

function saveRate(v) {
  if (Math.abs(Number(store.value?.aiVoiceRate ?? 1) - v) < 0.001) return
  save('aiVoiceRate', v)
}

/** 音色保存：空字符串表示"用前端默认音色"，这是合法值，不拦 */
function saveVoice() {
  save('aiVoice', (form.aiVoice || '').trim())
}

const turnHint = computed(() => {
  if (!store.value) return ''
  return form.contextLongTerm
    ? `长期记忆：最多带回最近 ${store.value.longTermTurns} 轮对话`
    : `短期记忆：最多带回最近 ${store.value.shortTermTurns} 轮对话`
})

// ── 改密码 ──
const pwd = reactive({ oldPassword: '', newPassword: '', confirm: '' })
const pwdLoading = ref(false)

/**
 * 前端只做"能不能点"的预检，真正的长度与字符集校验在后端。
 *
 * 为什么前端不在这里写"必须字母+数字"：初始密码就是纯数字 123456，
 * 强制字母+数字会让"改回原密码"这种完全合法的操作在本地就被拦下。
 */
const pwdReady = computed(
  () => pwd.oldPassword.length > 0 && pwd.newPassword.length >= 6 && pwd.confirm.length >= 6,
)
const pwdMatch = computed(() => pwd.newPassword === pwd.confirm)

async function submitPassword() {
  if (!pwdReady.value || !pwdMatch.value) return
  pwdLoading.value = true
  try {
    await changePassword({ oldPassword: pwd.oldPassword, newPassword: pwd.newPassword })
    ElMessage.success('密码已修改，下次登录请使用新密码')
    pwd.oldPassword = ''
    pwd.newPassword = ''
    pwd.confirm = ''
    if (store.value) store.value.hasPassword = true
  } catch {
    /* 后端已经给出了具体原因（原密码不正确 / 过短 / 字符不合法），message 拦截器会弹出 */
  } finally {
    pwdLoading.value = false
  }
}

const SCALE_MARKS = { 0.6: '小', 1: '默认', 1.6: '大' }
const RATE_MARKS = { 0.5: '慢', 1: '正常', 1.6: '快' }
</script>

<template>
  <div class="xy-page">
    <h1 class="xy-page-title">基础配置</h1>
    <p class="xy-page-desc">
      这些设置跟着你的账号走：换一台设备登录，还是这一套。
    </p>

    <el-skeleton v-if="loading" :rows="6" animated class="xy-card" />

    <template v-else>
      <div class="cfg xy-card">
        <div class="cfg__title">桌面助手</div>

        <!-- 1. 桌宠开关 -->
        <div class="cfg__row">
          <div class="cfg__label">
            <span>显示桌宠</span>
            <p class="cfg__hint">登录后在屏幕角落陪你，可以拖动；关掉之后从侧边栏也能进 AI 树洞。</p>
          </div>
          <el-switch
            v-model="form.petEnabled"
            :loading="saving.petEnabled"
            @change="(v) => save('petEnabled', v)"
          />
        </div>

        <!-- 5. 桌宠大小 -->
        <div class="cfg__row cfg__row--block">
          <div class="cfg__label">
            <span>桌宠大小</span>
            <p class="cfg__hint">太小看不清表情，太大会挡住网页内容，默认 100%。</p>
          </div>
          <div class="cfg__slider">
            <el-slider
              v-model="form.petScale"
              :min="0.6"
              :max="1.6"
              :step="0.1"
              :marks="SCALE_MARKS"
              :disabled="!form.petEnabled || saving.petScale"
              :format-tooltip="(v) => `${Math.round(v * 100)}%`"
              @change="saveScale"
            />
          </div>
        </div>
      </div>

      <!-- AI 语音 / 对话记忆只对用 AI 树洞的学生有意义：
           老师端不需要朗读音色，也不需要"下次打开还能接着上次聊"这种树洞语境 -->
      <div v-if="isStudent" class="cfg xy-card">
        <div class="cfg__title">AI 语音</div>

        <!-- 2. AI 声音配置 -->
        <div class="cfg__row">
          <div class="cfg__label">
            <span>朗读音色</span>
            <p class="cfg__hint">
              留空就用设备自带的普通话合成音。语音只在本机合成，音色选择不会上传任何音频。
            </p>
          </div>
          <el-input
            v-model="form.aiVoice"
            placeholder="留空 = 系统默认"
            :maxlength="64"
            clearable
            class="cfg__voice"
            @blur="saveVoice"
            @keyup.enter="saveVoice"
          />
        </div>

        <div class="cfg__row cfg__row--block">
          <div class="cfg__label">
            <span>朗读语速</span>
            <p class="cfg__hint">听不清就调慢一点，赶时间可以快一点。</p>
          </div>
          <div class="cfg__slider">
            <el-slider
              v-model="form.aiVoiceRate"
              :min="0.5"
              :max="1.6"
              :step="0.1"
              :marks="RATE_MARKS"
              :disabled="saving.aiVoiceRate"
              :format-tooltip="(v) => `${v.toFixed(1)}x`"
              @change="saveRate"
            />
          </div>
        </div>

        <!-- 6. 语音识别 -->
        <div class="cfg__row">
          <div class="cfg__label">
            <span>语音输入</span>
            <p class="cfg__hint">
              说话代替打字。识别在本机浏览器里完成，不开麦克风时会一直静音，不会偷偷录音。
            </p>
          </div>
          <el-switch
            v-model="form.speechEnabled"
            :loading="saving.speechEnabled"
            @change="(v) => save('speechEnabled', v)"
          />
        </div>
      </div>

      <div v-if="isStudent" class="cfg xy-card">
        <div class="cfg__title">对话记忆</div>

        <!-- 4. 上下文记忆 -->
        <div class="cfg__row">
          <div class="cfg__label">
            <span>上下文记忆</span>
            <p class="cfg__hint">
              {{ form.contextLongTerm
                ? '长期：下次打开树洞还能接着上次聊。'
                : '短期：每次打开都是新的一段。' }}
              <br />
              <em>{{ turnHint }}</em>
            </p>
          </div>
          <el-switch
            v-model="form.contextLongTerm"
            :loading="saving.contextLongTerm"
            active-text="长期"
            inactive-text="短期"
            inline-prompt
            @change="(v) => save('contextLongTerm', v)"
          />
        </div>

        <el-alert type="info" :closable="false" class="cfg__note">
          <template #title>对话内容不会被用来判断风险</template>
          树洞里的聊天只用来让 AI 记住上下文，<b>不参与预警判定、不进辅导员工作台</b>。
          想彻底清掉某段对话，在 AI 树洞页点「换个话题」即可。
        </el-alert>
      </div>

      <div class="cfg xy-card">
        <div class="cfg__title">账号安全</div>

        <!-- 3. 密码重置 -->
        <div class="cfg__label cfg__label--plain">
          <span>修改密码</span>
          <p class="cfg__hint">
            需要先输入当前密码。改完之后，已经登录的其它设备不会被立刻踢下线
            （登录凭证是无状态的），下次登录请用新密码。
          </p>
        </div>

        <el-form label-width="88px" class="cfg__pwd" @submit.prevent="submitPassword">
          <el-form-item label="当前密码">
            <el-input
              v-model="pwd.oldPassword"
              type="password"
              show-password
              autocomplete="current-password"
              placeholder="当前密码"
            />
          </el-form-item>
          <el-form-item label="新密码">
            <el-input
              v-model="pwd.newPassword"
              type="password"
              show-password
              autocomplete="new-password"
              placeholder="6~64 位字母、数字或符号"
            />
          </el-form-item>
          <el-form-item
            label="确认新密码"
            :error="pwd.confirm && !pwdMatch ? '两次输入的密码不一致' : ''"
          >
            <el-input
              v-model="pwd.confirm"
              type="password"
              show-password
              autocomplete="new-password"
              placeholder="再输一次"
              @keyup.enter="submitPassword"
            />
          </el-form-item>
          <el-form-item>
            <el-button
              type="primary"
              :loading="pwdLoading"
              :disabled="!pwdReady || !pwdMatch"
              @click="submitPassword"
            >
              修改密码
            </el-button>
          </el-form-item>
        </el-form>
      </div>
    </template>
  </div>
</template>

<style scoped>
.cfg {
  max-width: 860px;
  margin-bottom: 16px;
}

.cfg + .cfg {
  margin-top: 0;
}

.cfg__title {
  font-size: 14px;
  font-weight: 600;
  color: var(--xy-text);
  padding-bottom: 12px;
  border-bottom: 1px solid var(--xy-border);
  margin-bottom: 4px;
}

.cfg__row {
  display: flex;
  align-items: center;
  gap: 24px;
  padding: 16px 0;
  border-bottom: 1px dashed var(--xy-border);
}

.cfg__row:last-child {
  border-bottom: none;
  padding-bottom: 4px;
}

/* 带滑块的行走两列而不是左右分栏：滑块需要足够宽度才好拖 */
.cfg__row--block {
  display: block;
}

.cfg__label {
  flex: 1;
  min-width: 0;
}

.cfg__label > span {
  font-size: 13.5px;
  font-weight: 600;
  color: var(--xy-text);
}

.cfg__label--plain {
  padding: 16px 0 4px;
}

.cfg__hint {
  margin-top: 6px;
  font-size: 12px;
  line-height: 1.75;
  color: var(--xy-text-muted);
}

.cfg__hint em {
  font-style: normal;
  color: var(--xy-accent);
}

.cfg__slider {
  padding: 0 8px;
  margin-top: 22px;
}

.cfg__voice {
  width: 220px;
  flex: none;
}

.cfg__note {
  margin-top: 12px;
  border-radius: var(--xy-radius-sm);
}

.cfg__pwd {
  margin-top: 16px;
  max-width: 460px;
}

.cfg__pwd :deep(.el-form-item) {
  margin-bottom: 16px;
}

@media (max-width: 720px) {
  .cfg__row {
    display: block;
  }

  .cfg__row > .el-switch {
    margin-top: 12px;
  }

  .cfg__voice {
    width: 100%;
    margin-top: 10px;
  }
}
</style>