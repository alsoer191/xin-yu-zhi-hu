<script setup>
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { FAQ_BY_ID, FAQ_GROUPS } from '@/utils/faq'

/**
 * 常见问题页 —— 结果页尾部那些提示词的落点。
 *
 * 关键的一点是**带着问题进来**：结果页的提示词跳转时会带上 `?q=<id>`，
 * 这里据此把那条展开、高亮、滚到视野中间。否则学生点「PHQ-9 得多少分算严重？」
 * 进来看到一屏折叠着的问题列表，还得自己再找一遍——那和直接给一份文档没区别。
 *
 * 全部内容都是静态的（`utils/faq.js`），不请求接口：这些答案不该依赖后端可用性，
 * 报告页在断网/服务异常时至少还能把"该怎么办"讲清楚。
 */

const route = useRoute()
const router = useRouter()

/** 展开的条目 id 列表（el-collapse 的 v-model，三组共用一份） */
const active = ref([])

/** 命中态滚动用：id → 折叠项根元素 */
const itemEls = {}
const setItemRef = (id) => (el) => {
  const node = el?.$el || el
  if (node) itemEls[id] = node
}

/** route.query.q 可能是数组（?q=a&q=b），统一成数组；不认识的 id 直接丢掉 */
const hitIds = computed(() => {
  const raw = route.query.q
  return (Array.isArray(raw) ? raw : raw ? [raw] : []).filter((id) => FAQ_BY_ID[id])
})

const hitTip = computed(() => (hitIds.value.length ? FAQ_BY_ID[hitIds.value[0]].q : ''))

function reveal() {
  if (!hitIds.value.length) return
  // 展开而不是只高亮：进来第一眼就要看到答案，不该再点一次
  active.value = [...new Set([...active.value, ...hitIds.value])]
  nextTick(() => {
    itemEls[hitIds.value[0]]?.scrollIntoView({ behavior: 'smooth', block: 'center' })
  })
}

onMounted(reveal)
watch(hitIds, reveal)

function openAll() {
  active.value = Object.keys(FAQ_BY_ID)
}

function closeAll() {
  active.value = []
}
</script>

<template>
  <div class="xy-page faq">
    <div class="xy-card faq__head">
      <div class="faq__head-main">
        <div class="faq__icon">
          <el-icon :size="22"><QuestionFilled /></el-icon>
        </div>
        <div>
          <h1 class="faq__title">常见问题</h1>
          <p class="faq__subtitle">
            关于分数区间、隐私与下一步。测评报告尾部的问题都会跳到这里。
          </p>
        </div>
      </div>
      <div class="faq__head-actions">
        <el-button text size="small" @click="openAll">展开全部</el-button>
        <el-button text size="small" @click="closeAll">收起全部</el-button>
      </div>
    </div>

    <el-alert v-if="hitTip" type="success" :closable="false" class="faq__tip">
      <template #title>已定位到报告里的问题「{{ hitTip }}」</template>
    </el-alert>

    <div v-for="g in FAQ_GROUPS" :key="g.group" class="xy-card faq__group">
      <div class="xy-card-title">{{ g.group }}</div>

      <el-collapse v-model="active" class="faq__list">
        <el-collapse-item
          v-for="item in g.items"
          :key="item.id"
          :ref="setItemRef(item.id)"
          :name="item.id"
          :class="{ 'faq__item--hit': hitIds.includes(item.id) }"
        >
          <template #title>
            <span class="faq__q">{{ item.q }}</span>
          </template>

          <p class="faq__a">{{ item.a }}</p>

          <el-button
            v-if="item.action"
            type="primary"
            plain
            size="small"
            class="faq__action"
            @click="router.push({ name: item.action.to })"
          >
            {{ item.action.text }}
          </el-button>
        </el-collapse-item>
      </el-collapse>
    </div>
  </div>
</template>

<style scoped>
.faq__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 16px;
}

.faq__head-main {
  display: flex;
  align-items: center;
  gap: 12px;
}

.faq__icon {
  flex: none;
  width: 42px;
  height: 42px;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 12px;
  background: linear-gradient(135deg, #2e8b7a 0%, #4aa896 100%);
  color: #fff;
}

.faq__title {
  font-size: 19px;
  font-weight: 700;
  color: var(--xy-text);
  margin-bottom: 4px;
}

.faq__subtitle {
  font-size: 12.5px;
  color: var(--xy-text-muted);
}

.faq__head-actions {
  flex: none;
}

.faq__tip {
  margin-bottom: 16px;
  border-radius: var(--xy-radius);
}

.faq__group {
  margin-bottom: 16px;
}

.faq__list :deep(.el-collapse) {
  border: none;
}

.faq__q {
  font-size: 14px;
  font-weight: 600;
  color: var(--xy-text);
}

.faq__a {
  font-size: 13.5px;
  line-height: 1.95;
  color: var(--xy-text-regular);
}

.faq__action {
  margin-top: 12px;
}

/* 从报告跳进来的那一条：左侧竖条 + 底色，滚到视野里时一眼能认出 */
.faq__item--hit :deep(.el-collapse-item__header) {
  padding-left: 10px;
  border-left: 3px solid var(--xy-primary);
  background: var(--xy-primary-lighter);
}

.faq__item--hit :deep(.el-collapse-item__content) {
  padding-left: 10px;
  border-left: 3px solid var(--xy-primary-light);
}
</style>
