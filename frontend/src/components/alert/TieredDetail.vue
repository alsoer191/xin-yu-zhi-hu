<script setup>
import { computed } from 'vue'
import RiskTag from '@/components/common/RiskTag.vue'
import { DISCLOSE_TIER_DESC } from '@/utils/constants'
import { formatDateTime } from '@/utils/format'

/**
 * 分级信息披露展示（Tiered Disclosure）。
 *
 * ── 这个组件的存在本身就是设计说明 ──
 *
 * 它按 `discloseTier` 决定展示深度，但**决定"能看到什么"的是后端**：
 * 低/中风险时 `keyItemHints` 字段在响应里根本不存在，不是 null，不是空数组，
 * 是**没有被序列化**。所以这里所有的 v-if 都只是"字段有就渲染"的自然结果，
 * 而不是"用它来隐藏数据"的开关——后者是假的隐私保护，抓包就穿了。
 *
 * 三层信息披露的边界（写进答辩材料）：
 *   1 级（低风险）   总分 + 风险等级
 *   2 级（中风险）   + 维度得分 + 历史趋势
 *   3 级（高危/危机）+ 关键条目提示 + 转介建议，且本次查看写入审计日志
 *
 * 为什么低风险不展示关键条目：辅导员需要知道的是"要不要介入"，
 * 而不是"学生第几题选了什么"。最小必要原则既保护学生，也保护辅导员。
 */

const props = defineProps({
  detail: { type: Object, required: true },
})

/** 维度得分的展示口径：对象转数组并排序，避免 v-for 直接遍历对象时顺序随实现变化 */
const dimensions = computed(() => {
  const src = props.detail.dimensionScores
  if (!src) return []
  return Object.entries(src)
    .map(([name, score]) => ({ name, score }))
    .sort((a, b) => b.score - a.score)
})

const hasTier2 = computed(() => Number(props.detail.discloseTier) >= 2)
const hasTier3 = computed(() => Number(props.detail.discloseTier) >= 3)
</script>

<template>
  <div class="tiered">
    <!-- 披露层级说明：把"为什么你只能看到这些"直接讲给辅导员听，
         比让他在缺字段时自己猜要好 -->
    <div class="tiered__notice" :class="{ 'tiered__notice--high': hasTier3 }">
      <el-icon><InfoFilled /></el-icon>
      <div>
        <strong>信息披露层级 {{ detail.discloseTier }} / 3</strong>
        <span>{{ DISCLOSE_TIER_DESC[detail.discloseTier] || detail.tierDescription }}</span>
      </div>
    </div>

    <!-- 1 级：所有人可见 -->
    <el-descriptions :column="2" border class="tiered__base">
      <el-descriptions-item label="工单编号">{{ detail.warningNo }}</el-descriptions-item>
      <el-descriptions-item label="风险等级">
        <RiskTag :level="detail.riskLevel" size="small" />
      </el-descriptions-item>
      <el-descriptions-item label="学生">
        {{ detail.realName }}（{{ detail.studentNo }}）
      </el-descriptions-item>
      <el-descriptions-item label="班级">
        {{ detail.college }} · {{ detail.className }}
      </el-descriptions-item>
      <el-descriptions-item label="触发方式">{{ detail.triggerType }}</el-descriptions-item>
      <el-descriptions-item label="生成时间">
        {{ formatDateTime(detail.createTime) }}
      </el-descriptions-item>
    </el-descriptions>

    <!-- 2 级：中风险及以上 -->
    <template v-if="hasTier2">
      <div v-if="dimensions.length" class="tiered__section">
        <h4 class="tiered__section-title">维度得分</h4>
        <div class="tiered__dims">
          <div v-for="d in dimensions" :key="d.name" class="tiered__dim">
            <div class="tiered__dim-head">
              <span>{{ d.name }}</span>
              <b>{{ d.score }}</b>
            </div>
            <el-progress
              :percentage="Math.min(100, d.score)"
              :show-text="false"
              :stroke-width="6"
              color="#2e8b7a"
            />
          </div>
        </div>
      </div>

      <div v-if="detail.historyTrend?.length" class="tiered__section">
        <h4 class="tiered__section-title">历史趋势</h4>
        <el-table :data="detail.historyTrend" size="small" :border="false">
          <el-table-column prop="date" label="测评时间" width="120" />
          <el-table-column prop="SDS" label="SDS 标准分" align="center" />
          <el-table-column prop="SAS" label="SAS 标准分" align="center" />
        </el-table>
      </div>
    </template>

    <!-- 3 级：高危 / 危机。字段来自后端，不存在时整块不渲染 -->
    <template v-if="hasTier3">
      <div v-if="detail.keyItemHints?.length" class="tiered__section tiered__section--danger">
        <h4 class="tiered__section-title">
          <el-icon><WarningFilled /></el-icon>关键条目提示
        </h4>
        <ul class="tiered__hints">
          <li v-for="(hint, i) in detail.keyItemHints" :key="i">{{ hint }}</li>
        </ul>
      </div>

      <div v-if="detail.referralSuggestion" class="tiered__section">
        <h4 class="tiered__section-title">处置建议</h4>
        <p class="tiered__suggestion">{{ detail.referralSuggestion }}</p>
      </div>

      <p v-if="detail.auditNotice" class="tiered__audit">
        <el-icon><Lock /></el-icon>{{ detail.auditNotice }}
      </p>
    </template>
  </div>
</template>

<style scoped>
.tiered__notice {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  padding: 10px 14px;
  border-radius: var(--xy-radius);
  background: var(--xy-bg-deep);
  color: var(--xy-text-regular);
  font-size: 12.5px;
  margin-bottom: 16px;
}

.tiered__notice--high {
  background: var(--xy-risk-high-bg);
  color: #8a3a24;
}

.tiered__notice strong {
  display: block;
  margin-bottom: 2px;
}

.tiered__notice span {
  color: inherit;
  opacity: 0.82;
}

.tiered__base {
  margin-bottom: 4px;
}

.tiered__section {
  margin-top: 20px;
}

.tiered__section--danger {
  padding: 14px 16px;
  border-radius: var(--xy-radius);
  background: var(--xy-risk-crisis-bg);
  border-left: 3px solid var(--xy-risk-crisis);
}

.tiered__section-title {
  display: flex;
  align-items: center;
  gap: 5px;
  font-size: 13px;
  font-weight: 600;
  color: var(--xy-text);
  margin-bottom: 10px;
}

.tiered__section--danger .tiered__section-title {
  color: #8f1220;
}

.tiered__dims {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(180px, 1fr));
  gap: 14px;
}

.tiered__dim-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  font-size: 12.5px;
  color: var(--xy-text-regular);
  margin-bottom: 5px;
}

.tiered__dim-head b {
  color: var(--xy-primary);
  font-variant-numeric: tabular-nums;
}

.tiered__hints li {
  position: relative;
  padding-left: 14px;
  font-size: 13px;
  line-height: 1.8;
  color: #8f1220;
}

.tiered__hints li::before {
  content: '';
  position: absolute;
  left: 0;
  top: 10px;
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: var(--xy-risk-crisis);
}

.tiered__suggestion {
  font-size: 13px;
  line-height: 1.8;
  color: var(--xy-text-regular);
  background: var(--xy-surface-2);
  border-radius: var(--xy-radius-sm);
  padding: 12px 14px;
}

.tiered__audit {
  display: flex;
  align-items: center;
  gap: 5px;
  margin-top: 16px;
  font-size: 12px;
  color: var(--xy-text-placeholder);
}
</style>
