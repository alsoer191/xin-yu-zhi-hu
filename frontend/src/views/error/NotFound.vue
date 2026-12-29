<script setup>
import { computed } from 'vue'
import { useRouter } from 'vue-router'
import { useUserStore } from '@/stores/user'

/**
 * 404。
 *
 * 「返回首页」按钮必须按当前角色送回对应的首页，而不是硬编码 /student/home——
 * 辅导员点到死链后被送到学生首页，会立刻看到一路的角色重定向，观感很差。
 */

const router = useRouter()
const userStore = useUserStore()

const homePath = computed(() => {
  if (!userStore.isLogin) return '/login'
  return userStore.isCounselor ? '/counselor/dashboard' : '/student/home'
})
</script>

<template>
  <div class="nf">
    <div class="nf__inner">
      <div class="nf__code">404</div>
      <h1 class="nf__title">页面不存在</h1>
      <p class="nf__desc">
        你访问的地址可能已被移除，或者链接输入有误。
      </p>
      <div class="nf__actions">
        <el-button @click="router.back()">返回上一页</el-button>
        <el-button type="primary" @click="router.replace(homePath)">回到首页</el-button>
      </div>
    </div>
  </div>
</template>

<style scoped>
.nf {
  min-height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  background: linear-gradient(160deg, #eaf1ef 0%, #f4f7f6 50%, #f7f3ec 100%);
  padding: 40px 20px;
}

.nf__inner {
  text-align: center;
  max-width: 400px;
}

.nf__code {
  font-size: 76px;
  font-weight: 800;
  line-height: 1;
  letter-spacing: 2px;
  background: linear-gradient(135deg, #2e8b7a 0%, #7cc0b2 100%);
  -webkit-background-clip: text;
  background-clip: text;
  color: transparent;
  margin-bottom: 14px;
}

.nf__title {
  font-size: 20px;
  font-weight: 700;
  color: var(--xy-text);
  margin-bottom: 8px;
}

.nf__desc {
  font-size: 13px;
  line-height: 1.8;
  color: var(--xy-text-muted);
  margin-bottom: 26px;
}

.nf__actions {
  display: flex;
  gap: 8px;
  justify-content: center;
}
</style>
