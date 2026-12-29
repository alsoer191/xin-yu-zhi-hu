<script setup>
import { computed } from 'vue'
import { ALERT_STATUS_TEXT, ALERT_STATUS_TAG_TYPE, LOG_TYPE_TEXT } from '@/utils/constants'
import { formatDateTime, fromNow } from '@/utils/format'

/**
 * 干预记录时间轴。
 *
 * 每条记录同时显示 `fromStatus → toStatus`：这是这套系统里"可追溯"的落点——
 * 工单什么时候从待处理变成干预中、是谁改的、依据是哪条记录，全部有时间戳。
 * 答辩时被问"怎么证明干预真的发生了"，这一屏就是答案。
 */

const props = defineProps({
  logs: { type: Array, default: () => [] },
  /** 是否显示记录类型标签 */
  showType: { type: Boolean, default: true },
})

const sorted = computed(() =>
  [...props.logs].sort((a, b) => new Date(b.createTime) - new Date(a.createTime)),
)

function statusText(s) {
  return ALERT_STATUS_TEXT[s] || s
}

function statusType(s) {
  return ALERT_STATUS_TAG_TYPE[s] || 'info'
}
</script>

<template>
  <div class="timeline">
    <el-timeline v-if="sorted.length">
      <el-timeline-item
        v-for="log in sorted"
        :key="log.id"
        :timestamp="formatDateTime(log.createTime)"
        placement="top"
        :type="log.toStatus === 'closed' ? 'success' : 'primary'"
        :hollow="log.toStatus !== 'closed'"
      >
        <div class="timeline__item">
          <div class="timeline__head">
            <span class="timeline__author">{{ log.counselorName }}</span>
            <el-tag v-if="showType" size="small" effect="plain" round>
              {{ LOG_TYPE_TEXT[log.logType] || log.logType }}
            </el-tag>
            <!-- 状态变化才显示流转标签：没变化时显示"待处理 → 待处理"是噪音 -->
            <template v-if="log.fromStatus !== log.toStatus">
              <el-tag size="small" :type="statusType(log.fromStatus)" effect="plain">
                {{ statusText(log.fromStatus) }}
              </el-tag>
              <el-icon :size="12" class="timeline__arrow"><ArrowRight /></el-icon>
              <el-tag size="small" :type="statusType(log.toStatus)" effect="dark">
                {{ statusText(log.toStatus) }}
              </el-tag>
            </template>
            <span class="timeline__ago">{{ fromNow(log.createTime) }}</span>
          </div>

          <p class="timeline__content">{{ log.content }}</p>

          <p v-if="log.target" class="timeline__target">
            沟通对象：{{ log.target }}
          </p>
        </div>
      </el-timeline-item>
    </el-timeline>

    <el-empty v-else description="尚未填写干预记录" :image-size="80" />
  </div>
</template>

<style scoped>
.timeline__item {
  background: var(--xy-surface-2);
  border-radius: var(--xy-radius);
  padding: 12px 14px;
}

.timeline__head {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  margin-bottom: 8px;
}

.timeline__author {
  font-size: 13px;
  font-weight: 600;
  color: var(--xy-text);
}

.timeline__arrow {
  color: var(--xy-text-placeholder);
}

.timeline__ago {
  margin-left: auto;
  font-size: 11px;
  color: var(--xy-text-placeholder);
}

.timeline__content {
  font-size: 13px;
  line-height: 1.75;
  color: var(--xy-text-regular);
  white-space: pre-wrap;
}

.timeline__target {
  margin-top: 6px;
  font-size: 12px;
  color: var(--xy-text-muted);
}
</style>
