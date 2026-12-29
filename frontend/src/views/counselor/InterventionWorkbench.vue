<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { addLog, closeAlert, getWorkbench } from '@/api/intervention'
import { getReferralOfWarning, pushReferral } from '@/api/referral'
import { getTieredDetail } from '@/api/alert'
import RiskTag from '@/components/common/RiskTag.vue'
import TieredDetail from '@/components/alert/TieredDetail.vue'
import StatusTimeline from '@/components/alert/StatusTimeline.vue'
import { ALERT_STATUS, LOG_TYPE, RISK, RISK_RANK } from '@/utils/constants'
import { alertStatusText, formatDateTime } from '@/utils/format'
import { SHOW_DEMO } from '@/utils/env'

/**
 * 干预工作台。
 *
 * ── 这个页面是"闭环"两个字的落点 ──
 *
 * 业务闭环是「筛查—预警—干预—结案」，前面三步都是系统自动完成的，
 * 只有干预这一步必须由人来做。所以这一页的设计目标是：
 * 让辅导员在**一个屏幕内**看到"这个学生是谁、有多严重、之前做过什么、现在该做什么"。
 *
 * ── 状态流转的合法性 ──
 *
 * `nextStatuses` 由服务端下发，前端只渲染。这里所有的按钮禁用都只是**提示**，
 * 真正的拦截在后端 RiskAlertService。答辩演示点：对一个危机工单直接点"结案"，
 * 后端会抛业务异常拒绝——前端禁用态是让人少走弯路，不是安全边界。
 */

const route = useRoute()
const router = useRouter()

const loading = ref(true)
const submitting = ref(false)
const closing = ref(false)
const data = ref(null)
const detail = ref(null)

const logForm = reactive({
  logType: LOG_TYPE.TALK,
  content: '',
  target: '',
})

const warning = computed(() => data.value?.warning || null)
const logs = computed(() => data.value?.logs || [])
const nextStatuses = computed(() => data.value?.nextStatuses || [])

const isClosed = computed(() => warning.value?.status === ALERT_STATUS.CLOSED)

/** 高危不允许从"待处理"直接结案——前端把按钮禁掉，避免点了才被拒 */
const closeDisabled = computed(() => {
  if (!warning.value || isClosed.value) return true
  if (!nextStatuses.value.includes(ALERT_STATUS.CLOSED)) return true
  return false
})

const closeDisabledReason = computed(() => {
  if (!warning.value) return ''
  if (isClosed.value) return '工单已结案'
  if (
    warning.value.status === ALERT_STATUS.PENDING &&
    RISK_RANK[warning.value.riskLevel] >= RISK_RANK[RISK.HIGH]
  ) {
    return '高危工单必须先填写干预记录（状态进入"干预中"）后才能结案'
  }
  if (!nextStatuses.value.includes(ALERT_STATUS.CLOSED)) {
    return '当前状态不允许直接结案'
  }
  return ''
})

/** 转介记录会把状态推进到"已转介"，这里给个提示 */
const willRefer = computed(
  () => logForm.logType === LOG_TYPE.REFERRAL && warning.value?.status === ALERT_STATUS.FOLLOWING,
)

/* ───────────────── 推给心理老师（任务11） ─────────────────
 *
 * 只有危机/高危工单能推（后端也会拦）。这里判断一次，
 * 是为了让"普通预警"上看不到一个点了就报错的按钮。
 *
 * referral 为 null = 还没推过；有值 = 推过了，按钮变成"已推送"的状态条。
 * 推送是**不可撤销**的（一条工单只推一次，uk_warning），
 * 所以点击时用 confirm 再问一次：推错了没有撤回按钮，
 * 只能等心理老师那边"退回"。
 */
const referral = ref(null)
const pushing = ref(false)

const canRefer = computed(
  () =>
    !referral.value &&
    warning.value &&
    (warning.value.riskLevel === RISK.CRISIS || warning.value.riskLevel === RISK.HIGH),
)

async function loadReferral() {
  try {
    referral.value = await getReferralOfWarning(route.params.id)
  } catch {
    // 推送状态拿不到不影响处置主流程，静默
    referral.value = null
  }
}

async function onRefer() {
  try {
    await ElMessageBox.confirm(
      '推送后心理中心会看到这位同学的风险等级与班级信息，并开始跟进。一条工单只能推一次，推出去之后不能撤回。',
      '推给心理老师',
      {
        type: 'warning',
        confirmButtonText: '确认推送',
        cancelButtonText: '再想想',
      },
    )
  } catch {
    return
  }
  pushing.value = true
  try {
    referral.value = await pushReferral(route.params.id)
    ElMessage.success('已推送给心理中心，他们会尽快接手')
  } catch {
    // 接口层已提示（比如重复推送）
  } finally {
    pushing.value = false
  }
}

const REFERRAL_STATUS_TEXT = {
  pending: '心理中心待接单',
  following: '心理老师跟进中',
  resolved: '已结案',
  rejected: '已退回，由你继续跟进',
}

async function load() {
  loading.value = true
  try {
    const wb = await getWorkbench(route.params.id)
    data.value = wb
    // 分级详情单独取：它按风险等级裁剪字段，与工作台的基础信息是两条路径
    detail.value = await getTieredDetail(route.params.id)
    await loadReferral()
  } catch {
    data.value = null
  } finally {
    loading.value = false
  }
}

onMounted(load)

async function onSubmitLog() {
  if (!logForm.content.trim()) {
    ElMessage.warning('请填写干预记录内容')
    return
  }

  submitting.value = true
  try {
    await addLog({
      warningId: route.params.id,
      logType: logForm.logType,
      content: logForm.content,
      target: logForm.target || undefined,
    })
    ElMessage.success('干预记录已保存，工单状态已更新')
    logForm.content = ''
    logForm.target = ''
    await load()
  } catch {
    // 业务异常（如工单已结案）由拦截器提示
  } finally {
    submitting.value = false
  }
}

async function onClose() {
  try {
    await ElMessageBox.confirm(
      '结案后该工单将归档，无法再添加干预记录。请确认学生情况已稳定、或已完成转介并回访。',
      '结案归档',
      { confirmButtonText: '确认结案', cancelButtonText: '再想想', type: 'warning' },
    )
  } catch {
    return
  }

  closing.value = true
  try {
    await closeAlert({ warningId: route.params.id })
    ElMessage.success('已结案归档')
    await load()
  } catch {
    // 非法流转会被后端拒绝
  } finally {
    closing.value = false
  }
}

function goBack() {
  router.push({ name: 'counselor-alerts' })
}

/**
 * 演示用：故意绕过前端禁用直接请求结案，用来看后端的拦截。
 * 正式环境不会存在这个入口——保留它是因为答辩时需要"证明后端也拦得住"。
 */
async function tryIllegalClose() {
  console.log('[demo] 直接请求结案，观察后端拦截：', route.params.id)
  try {
    await closeAlert({ warningId: route.params.id })
    ElMessage.warning('后端未拦截——请检查状态机实现')
  } catch {
    ElMessage.success('后端已拒绝该非法流转（见上方错误提示）')
  }
}

const LOG_TYPE_OPTIONS = [
  { value: LOG_TYPE.TALK, label: '谈心谈话' },
  { value: LOG_TYPE.FAMILY, label: '家校沟通' },
  { value: LOG_TYPE.REFERRAL, label: '转介至专业机构' },
  { value: LOG_TYPE.FOLLOWUP, label: '回访' },
]

const showDemoTools = SHOW_DEMO
</script>

<template>
  <div class="xy-page">
    <el-skeleton v-if="loading" :rows="8" animated class="xy-card" />

    <el-empty v-else-if="!warning" description="预警工单不存在或不在你的管辖范围内">
      <el-button type="primary" @click="goBack">返回预警看板</el-button>
    </el-empty>

    <template v-else>
      <!-- 顶部：学生信息 + 状态 + 操作 -->
      <div class="wb__head xy-card" :class="`wb__head--${warning.riskLevel}`">
        <button type="button" class="wb__back" @click="goBack">
          <el-icon><ArrowLeft /></el-icon>返回看板
        </button>

        <div class="wb__head-main">
          <div class="wb__head-left">
            <h1 class="wb__name">
              {{ warning.realName }}
              <span class="wb__no">{{ warning.studentNo }}</span>
            </h1>
            <p class="wb__class">
              {{ warning.college }} · {{ warning.grade }} 级 · {{ warning.className }}
            </p>
            <div class="wb__tags">
              <RiskTag :level="warning.riskLevel" size="small" />
              <el-tag size="small" effect="plain" round>{{ alertStatusText(warning.status) }}</el-tag>
              <el-tag size="small" type="info" effect="plain" round>
                {{ warning.triggerType }}
              </el-tag>
            </div>
          </div>

          <div class="wb__head-right">
            <div class="wb__fact">
              <span class="wb__fact-label">工单编号</span>
              <span class="wb__fact-value">{{ warning.warningNo }}</span>
            </div>
            <div class="wb__fact">
              <span class="wb__fact-label">生成时间</span>
              <span class="wb__fact-value">{{ formatDateTime(warning.createTime) }}</span>
            </div>
            <div class="wb__fact">
              <span class="wb__fact-label">处置时限</span>
              <span class="wb__fact-value" :class="{ 'is-overdue': warning.overdueHours }">
                {{ warning.overdueHours ? `已超时 ${warning.overdueHours} 小时` : '24 小时内' }}
              </span>
            </div>
          </div>
        </div>

        <div class="wb__head-actions">
          <el-button
            v-if="canRefer"
            type="danger"
            plain
            :loading="pushing"
            @click="onRefer"
          >
            <el-icon><Promotion /></el-icon>推给心理老师
          </el-button>
          <el-tag
            v-else-if="referral"
            size="large"
            effect="plain"
            :type="referral.status === 'rejected' ? 'info' : 'success'"
            class="wb__referral-tag"
          >
            已推送 · {{ REFERRAL_STATUS_TEXT[referral.status] || referral.statusText }}
          </el-tag>
          <el-tooltip :content="closeDisabledReason" :disabled="!closeDisabledReason" placement="top">
            <span>
              <el-button :disabled="closeDisabled" :loading="closing" @click="onClose">
                <el-icon><CircleCheck /></el-icon>结案归档
              </el-button>
            </span>
          </el-tooltip>
        </div>
      </div>

      <div class="wb__grid">
        <!-- 左：分级披露信息 -->
        <div class="wb__left">
          <div class="xy-card">
            <div class="xy-card-title">
              评估详情
              <span class="xy-text-muted xy-text-sm">按风险等级分级展示</span>
            </div>
            <TieredDetail v-if="detail" :detail="detail" />
            <el-empty v-else description="详情加载失败" :image-size="70" />
          </div>
        </div>

        <!-- 右：干预记录 -->
        <div class="wb__right">
          <!-- 填写记录 -->
          <div v-if="!isClosed" class="xy-card wb__form">
            <div class="xy-card-title">填写干预记录</div>

            <el-form label-position="top">
              <el-form-item label="记录类型">
                <el-radio-group v-model="logForm.logType">
                  <el-radio-button
                    v-for="opt in LOG_TYPE_OPTIONS"
                    :key="opt.value"
                    :value="opt.value"
                  >
                    {{ opt.label }}
                  </el-radio-button>
                </el-radio-group>
              </el-form-item>

              <el-form-item v-if="logForm.logType === LOG_TYPE.FAMILY" label="沟通对象">
                <el-input v-model="logForm.target" placeholder="例如：学生母亲 / 辅导员助理" />
              </el-form-item>

              <el-form-item label="记录内容">
                <el-input
                  v-model="logForm.content"
                  type="textarea"
                  :rows="5"
                  maxlength="1000"
                  show-word-limit
                  placeholder="记录本次干预的具体情况：学生当前状态、沟通要点、下一步安排。&#10;这份记录会写入工单时间轴，作为干预过程的可追溯依据。"
                />
              </el-form-item>

              <el-alert
                v-if="willRefer"
                type="info"
                :closable="false"
                show-icon
                class="wb__form-tip"
              >
                保存后工单状态将自动流转为「已转介」。
              </el-alert>

              <el-button
                type="primary"
                :loading="submitting"
                class="wb__submit"
                @click="onSubmitLog"
              >
                保存记录
              </el-button>
            </el-form>
          </div>

          <el-alert v-else type="success" :closable="false" show-icon class="wb__closed">
            该工单已于 {{ formatDateTime(warning.closeTime) }} 结案归档，不可再添加记录。
          </el-alert>

          <!-- 时间轴 -->
          <div class="xy-card">
            <div class="xy-card-title">
              干预过程
              <span class="xy-text-muted xy-text-sm">共 {{ logs.length }} 条记录</span>
            </div>
            <StatusTimeline :logs="logs" />
          </div>

          <!-- 后端拦截演示 -->
          <div v-if="showDemoTools && !isClosed" class="wb__demo xy-card">
            <div>
              <strong>状态机拦截验证（演示用）</strong>
              <p>
                绕过前端禁用，直接请求结案。若当前状态非法，后端会拒绝并返回业务异常——
                这说明权限与流转校验不在前端。
              </p>
            </div>
            <el-button plain type="danger" @click="tryIllegalClose">直接请求结案</el-button>
          </div>
        </div>
      </div>
    </template>
  </div>
</template>

<style scoped>
.wb__head {
  margin-bottom: 16px;
  border-left: 4px solid var(--xy-risk-low);
}

.wb__head--MEDIUM {
  border-left-color: var(--xy-risk-medium);
}

.wb__head--HIGH {
  border-left-color: var(--xy-risk-high);
}

.wb__head--CRISIS {
  border-left-color: var(--xy-risk-crisis);
}

.wb__back {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  border: none;
  background: transparent;
  color: var(--xy-text-muted);
  font-size: 12.5px;
  cursor: pointer;
  padding: 0 0 12px;
}

.wb__back:hover {
  color: var(--xy-primary);
}

.wb__head-main {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 28px;
  flex-wrap: wrap;
}

.wb__name {
  font-size: 20px;
  font-weight: 700;
  color: var(--xy-text);
  margin-bottom: 4px;
}

.wb__no {
  font-size: 13px;
  font-weight: 400;
  color: var(--xy-text-placeholder);
  font-variant-numeric: tabular-nums;
  margin-left: 6px;
}

.wb__class {
  font-size: 13px;
  color: var(--xy-text-muted);
  margin-bottom: 10px;
}

.wb__tags {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}

.wb__head-right {
  display: flex;
  gap: 28px;
  flex-wrap: wrap;
}

.wb__fact {
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.wb__fact-label {
  font-size: 11.5px;
  color: var(--xy-text-placeholder);
}

.wb__fact-value {
  font-size: 13px;
  color: var(--xy-text);
  font-variant-numeric: tabular-nums;
}

.wb__fact-value.is-overdue {
  color: var(--xy-risk-crisis);
  font-weight: 600;
}

.wb__head-actions {
  margin-top: 18px;
  padding-top: 16px;
  border-top: 1px dashed var(--xy-border);
  display: flex;
  justify-content: flex-end;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

/* 已推送的状态条：比按钮矮、比普通 tag 重一点，
   因为它替代的是一个**不可再点的动作**，需要一眼看出"这件事已经交出去了" */
.wb__referral-tag {
  font-variant-numeric: tabular-nums;
}

.wb__grid {
  display: grid;
  grid-template-columns: minmax(360px, 1fr) minmax(400px, 1.15fr);
  gap: 16px;
  align-items: start;
}

.wb__left,
.wb__right {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.wb__form-tip {
  margin-bottom: 14px;
  border-radius: var(--xy-radius-sm);
}

.wb__submit {
  width: 100%;
}

.wb__closed {
  border-radius: var(--xy-radius);
}

.wb__demo {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20px;
  border: 1px dashed var(--xy-border-strong);
  background: var(--xy-surface-2);
}

.wb__demo strong {
  display: block;
  font-size: 13px;
  color: var(--xy-text);
  margin-bottom: 4px;
}

.wb__demo p {
  font-size: 12px;
  line-height: 1.7;
  color: var(--xy-text-muted);
  max-width: 420px;
}

@media (max-width: 1000px) {
  .wb__grid {
    grid-template-columns: 1fr;
  }
}
</style>
