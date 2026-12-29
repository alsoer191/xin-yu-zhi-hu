<script setup>
import { ref } from 'vue'

/**
 * 危机响应提示。
 *
 * 这是整个产品里最需要谨慎处理的一块 UI，两条原则：
 *
 * 1. **不制造惊吓，不轻描淡写**。文案不写"你有自杀风险"，而写"我们注意到你最近的
 *    状态需要更多支持"——学生看到的第一句话不该是判定，而是回应。
 *
 * 2. **必须给出可立即执行的下一步**。只提示风险而不给渠道，等于把人留在原地。
 *    所以热线号码是常驻可点的 tel: 链接，而不是"请咨询心理老师"这种空话。
 *
 * 「已通知值班辅导员」这段也不是装饰：它兑现了知情同意书里的承诺，
 * 让学生知道"有人真的看到了"，而不是填完问卷石沉大海。
 */

defineProps({
  /** banner = 答题页顶部条；block = 结果页的完整区块 */
  variant: { type: String, default: 'banner' },
  /** 触发原因，来自后端 crisisReason */
  reason: { type: String, default: '' },
  /** 是否可关掉（答题页允许收起，结果页不允许） */
  dismissible: { type: Boolean, default: true },
})

const visible = ref(true)

/** 求助渠道。校心理中心号码在真实部署时应从配置读取，这里按演示值写死。 */
const HOTLINES = [
  { name: '全国心理援助热线', number: '12356', desc: '24 小时 · 免费' },
  { name: '希望 24 热线', number: '400-161-9995', desc: '24 小时 · 危机干预' },
  { name: '校心理健康教育中心', number: '0731-8888XXXX', desc: '工作日 8:30–17:30' },
]
</script>

<template>
  <div v-if="visible" class="crisis" :class="`crisis--${variant}`">
    <div class="crisis__icon">
      <el-icon :size="22"><FirstAidKit /></el-icon>
    </div>

    <div class="crisis__body">
      <h3 class="crisis__title">我们注意到你最近的状态需要更多支持</h3>

      <p class="crisis__desc">
        你刚才的作答中有一项提示可能需要专业人员与你聊聊。这不是诊断，
        也并不代表你"有问题"——它只是一个信号，告诉我们现在值得多关心你一点。
      </p>

      <p v-if="reason" class="crisis__reason">{{ reason }}</p>

      <div class="crisis__notice">
        <el-icon><Bell /></el-icon>
        <span>已同步通知你所在学院的<strong>值班辅导员</strong>，他/她会在 24 小时内与你联系。</span>
      </div>

      <div class="crisis__hotlines">
        <span class="crisis__hotlines-label">如果你现在就想找人说话：</span>
        <a
          v-for="h in HOTLINES"
          :key="h.number"
          class="crisis__hotline"
          :href="`tel:${h.number.replace(/[^0-9]/g, '')}`"
        >
          <span class="crisis__hotline-name">{{ h.name }}</span>
          <span class="crisis__hotline-number">{{ h.number }}</span>
          <span class="crisis__hotline-desc">{{ h.desc }}</span>
        </a>
      </div>
    </div>

    <button
      v-if="dismissible"
      type="button"
      class="crisis__close"
      title="收起提示（内容仍会保留在测评报告中）"
      @click="visible = false"
    >
      <el-icon><Close /></el-icon>
    </button>
  </div>
</template>

<style scoped>
.crisis {
  position: relative;
  display: flex;
  gap: 14px;
  border-radius: var(--xy-radius);
  background: var(--xy-risk-crisis-bg);
  border: 1px solid #f3c4c8;
  border-left: 4px solid var(--xy-risk-crisis);
}

.crisis--banner {
  padding: 16px 18px;
  margin-bottom: 16px;
}

.crisis--block {
  padding: 22px 24px;
  border-radius: var(--xy-radius-lg);
}

.crisis__icon {
  flex: none;
  width: 38px;
  height: 38px;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 50%;
  background: #fff;
  color: var(--xy-risk-crisis);
}

.crisis__body {
  flex: 1;
  min-width: 0;
}

.crisis__title {
  font-size: 15px;
  font-weight: 600;
  color: #8f1220;
  margin-bottom: 8px;
}

.crisis__desc {
  font-size: 13px;
  line-height: 1.75;
  color: #7a3a41;
  margin-bottom: 10px;
}

.crisis__reason {
  font-size: 12px;
  color: #8f1220;
  background: rgba(255, 255, 255, 0.7);
  border-radius: var(--xy-radius-sm);
  padding: 7px 10px;
  margin-bottom: 12px;
}

.crisis__notice {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12.5px;
  color: #8f1220;
  margin-bottom: 14px;
}

.crisis__hotlines {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.crisis__hotlines-label {
  font-size: 12.5px;
  color: var(--xy-text-regular);
}

.crisis__hotline {
  display: inline-flex;
  align-items: baseline;
  gap: 6px;
  padding: 6px 12px;
  border-radius: 999px;
  background: #fff;
  border: 1px solid #f3c4c8;
  font-size: 12px;
  transition: all 0.15s ease;
}

.crisis__hotline:hover {
  border-color: var(--xy-risk-crisis);
  box-shadow: var(--xy-shadow-sm);
}

.crisis__hotline-name {
  color: var(--xy-text-muted);
}

.crisis__hotline-number {
  color: var(--xy-risk-crisis);
  font-weight: 700;
  font-variant-numeric: tabular-nums;
  letter-spacing: 0.3px;
}

.crisis__hotline-desc {
  color: var(--xy-text-placeholder);
}

.crisis__close {
  position: absolute;
  top: 10px;
  right: 10px;
  width: 24px;
  height: 24px;
  display: flex;
  align-items: center;
  justify-content: center;
  border: none;
  border-radius: 50%;
  background: transparent;
  color: #c98a90;
  cursor: pointer;
  transition: all 0.15s ease;
}

.crisis__close:hover {
  background: rgba(255, 255, 255, 0.8);
  color: var(--xy-risk-crisis);
}

@media (max-width: 640px) {
  .crisis__hotlines {
    flex-direction: column;
    align-items: flex-start;
  }
}
</style>
