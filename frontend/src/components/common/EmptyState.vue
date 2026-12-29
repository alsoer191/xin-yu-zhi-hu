<script setup>
/**
 * 空状态。
 *
 * 包一层 el-empty 而不是直接用，是为了强制带上"下一步该做什么"的引导——
 * 空状态只说"暂无数据"会让用户卡住，说"还没有测评记录，去做一次测评"才是完整的。
 * 演示时账号 A 的全部页面都走这个组件，所以它的文案质量直接影响第一印象。
 */

defineProps({
  /** 标题 */
  title: { type: String, default: '暂无数据' },
  /** 补充说明 */
  description: { type: String, default: '' },
  /** 按钮文案，留空则不显示按钮 */
  actionText: { type: String, default: '' },
  /** 是否用紧凑内边距（放在卡片里时用） */
  compact: { type: Boolean, default: false },
})

defineEmits(['action'])
</script>

<template>
  <div class="empty-state" :class="{ 'empty-state--compact': compact }">
    <el-empty :description="title">
      <template v-if="description" #description>
        <div class="empty-state__desc">
          <p class="empty-state__title">{{ title }}</p>
          <p class="empty-state__sub">{{ description }}</p>
        </div>
      </template>
      <el-button v-if="actionText" type="primary" @click="$emit('action')">
        {{ actionText }}
      </el-button>
    </el-empty>
  </div>
</template>

<style scoped>
.empty-state {
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 32px 0;
}

.empty-state--compact {
  padding: 8px 0;
}

.empty-state__desc {
  text-align: center;
}

.empty-state__title {
  font-size: 14px;
  color: var(--xy-text-regular);
  margin-bottom: 4px;
}

.empty-state__sub {
  font-size: 12px;
  color: var(--xy-text-muted);
  max-width: 320px;
  line-height: 1.7;
}
</style>
