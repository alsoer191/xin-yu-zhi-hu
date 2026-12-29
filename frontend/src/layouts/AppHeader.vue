<script setup>
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useUserStore } from '@/stores/user'
import { useUiStore } from '@/stores/ui'
import { ROLE_TEXT } from '@/utils/constants'

/**
 * 顶栏。
 *
 * 「值班通道」铃铛只对辅导员显示：需求里值班通道是危机干预的响应入口，
 * 学生看到自己触发了多少条高危工单既无意义，也会造成二次压力。
 */

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()
const uiStore = useUiStore()

const pageTitle = computed(() => route.meta?.title || '')

const roleText = computed(() => ROLE_TEXT[userStore.role] || '')

/** 辅导员显示管辖范围，"计算机学院 · 全部年级"比一个光秃秃的名字更能说明他能看到什么 */
const scopeText = computed(() => {
  if (!userStore.isCounselor) return userStore.userInfo?.className || ''
  const { college, grade } = userStore.scope
  return [college, grade ? `${grade} 级` : '全部年级'].filter(Boolean).join(' · ')
})

function goDuty() {
  router.push({ name: 'counselor-alerts', query: { risk: 'CRISIS', status: 'pending' } })
}

async function onCommand(command) {
  if (command === 'logout') {
    try {
      await ElMessageBox.confirm('确定要退出登录吗？', '提示', {
        confirmButtonText: '退出',
        cancelButtonText: '取消',
        type: 'warning',
      })
    } catch {
      return // 用户点了取消
    }
    await userStore.logout()
    ElMessage.success('已退出登录')
    router.replace({ name: 'login' })
    return
  }

  if (command === 'profile') {
    router.push(userStore.isStudent ? { name: 'student-profile' } : { name: 'counselor-dashboard' })
  }
}
</script>

<template>
  <header class="app-header">
    <!-- 移动端：汉堡按钮开关抽屉。
         桌面端的"折叠成图标条"在手机上没有意义（64px 仍是 16% 屏宽），
         所以窄屏时把折叠按钮换成这个——两者互斥，不会同时出现两个功能相近的按钮 -->
    <button
      v-if="uiStore.isMobile"
      type="button"
      class="app-header__toggle"
      aria-label="打开菜单"
      @click="uiStore.toggleMobileNav()"
    >
      <el-icon :size="18"><Menu /></el-icon>
    </button>

    <button
      v-else
      type="button"
      class="app-header__toggle"
      :title="uiStore.sidebarCollapsed ? '展开侧边栏' : '收起侧边栏'"
      @click="uiStore.toggleSidebar()"
    >
      <el-icon :size="18">
        <component :is="uiStore.sidebarCollapsed ? 'Expand' : 'Fold'" />
      </el-icon>
    </button>

    <h2 class="app-header__title">{{ pageTitle }}</h2>

    <div class="app-header__right">
      <!-- 值班通道：危机工单待处理数 -->
      <el-badge
        v-if="userStore.isCounselor"
        :value="uiStore.dutyCount"
        :hidden="uiStore.dutyCount === 0"
        :max="99"
        class="app-header__badge"
      >
        <button type="button" class="app-header__bell" title="值班通道：待处理危机工单" @click="goDuty">
          <el-icon :size="17"><Bell /></el-icon>
        </button>
      </el-badge>

      <el-dropdown trigger="click" @command="onCommand">
        <div class="app-header__user">
          <el-avatar :size="28" class="app-header__avatar">
            {{ (userStore.displayName || '?').slice(0, 1) }}
          </el-avatar>
          <div class="app-header__user-text">
            <span class="app-header__name">{{ userStore.displayName }}</span>
            <span class="app-header__scope">{{ roleText }} · {{ scopeText }}</span>
          </div>
          <el-icon :size="12" class="app-header__caret"><ArrowRight /></el-icon>
        </div>

        <template #dropdown>
          <el-dropdown-menu>
            <el-dropdown-item command="profile">
              <el-icon><User /></el-icon>
              {{ userStore.isStudent ? '个人中心' : '我的工作台' }}
            </el-dropdown-item>
            <el-dropdown-item command="logout" divided>
              <el-icon><SwitchButton /></el-icon>退出登录
            </el-dropdown-item>
          </el-dropdown-menu>
        </template>
      </el-dropdown>
    </div>
  </header>
</template>

<style scoped>
.app-header {
  display: flex;
  align-items: center;
  gap: 12px;
  height: var(--xy-header-height);
  flex: none;
  padding: 0 20px;
  background: var(--xy-surface);
  border-bottom: 1px solid var(--xy-border);
  box-shadow: 0 4px 16px rgba(31, 42, 46, 0.04);
}

.app-header__toggle {
  width: 30px;
  height: 30px;
  display: flex;
  align-items: center;
  justify-content: center;
  border: none;
  border-radius: 6px;
  background: transparent;
  color: var(--xy-text-muted);
  cursor: pointer;
  transition: all 0.15s ease;
}

.app-header__toggle:hover {
  background: var(--xy-bg-deep);
  color: var(--xy-primary);
}

.app-header__title {
  font-size: 15px;
  font-weight: 600;
  color: var(--xy-text);
}

.app-header__right {
  margin-left: auto;
  display: flex;
  align-items: center;
  gap: 16px;
}

.app-header__bell {
  width: 32px;
  height: 32px;
  display: flex;
  align-items: center;
  justify-content: center;
  border: none;
  border-radius: 50%;
  background: var(--xy-bg-deep);
  color: var(--xy-text-muted);
  cursor: pointer;
  transition: all 0.15s ease;
}

.app-header__bell:hover {
  background: var(--xy-primary-lighter);
  color: var(--xy-primary);
}

.app-header__badge :deep(.el-badge__content) {
  border: 2px solid var(--xy-surface);
}

.app-header__user {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 4px 8px 4px 4px;
  border-radius: 999px;
  cursor: pointer;
  outline: none;
  transition: background 0.15s ease;
}

.app-header__user:hover {
  background: var(--xy-bg-deep);
}

.app-header__avatar {
  background: var(--xy-primary);
  color: #fff;
  font-size: 13px;
  flex: none;
}

.app-header__user-text {
  display: flex;
  flex-direction: column;
  line-height: 1.25;
}

.app-header__name {
  font-size: 13px;
  font-weight: 600;
  color: var(--xy-text);
}

.app-header__scope {
  font-size: 11px;
  color: var(--xy-text-placeholder);
}

.app-header__caret {
  color: var(--xy-text-placeholder);
  transform: rotate(90deg);
}

@media (max-width: 860px) {
  /* 断点与 stores/ui.js 的 MOBILE_BREAKPOINT 同值 */

  /* 顶栏内边距与间距收紧：手机上每一像素的横向空间都直接决定
     "标题会不会被挤成两行" */
  .app-header {
    padding: 0 12px;
    gap: 8px;
  }

  .app-header__right {
    gap: 10px;
  }

  /* 右侧让位：小屏上标题 + 头像 + 铃铛三者抢一行的宽度，
     标题最该让（页面标题在内容里通常还有一份） */
  .app-header__title {
    font-size: 14px;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
    min-width: 0;
  }

  /* 30px 的圆按钮在手指下偏小，放到 34px */
  .app-header__toggle,
  .app-header__bell {
    width: 34px;
    height: 34px;
  }
}

@media (max-width: 720px) {
  .app-header__user-text {
    display: none;
  }

  .app-header__title {
    font-size: 14px;
  }
}
</style>
