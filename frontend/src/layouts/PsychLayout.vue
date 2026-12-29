<script setup>
import AppHeader from './AppHeader.vue'
import AppSidebar from './AppSidebar.vue'
import AmbientScene from '@/components/scene/AmbientScene.vue'
import psychRoutes from '@/router/routes.psych'
import StaffDeskPet from '@/components/pet/StaffDeskPet.vue'

/**
 * 心理老师端布局。
 *
 * 与辅导员端布局的三点不同，都是有意为之：
 *
 * 1. **不启动值班轮询（duty）**。辅导员是"接到工单要 24 小时内处置"的角色，
 *    所以他的角标必须自己变。心理老师的入口是**排班 + 被推来的工单**，
 *    他不是被叫醒的那个人——给他加一个不停闪的角标，
 *    只会让"今天没排班"这件事看起来像失误。
 *
 * 2. **accent 用暖调（warm）**。学生端四季淡雅、辅导员端流光青蓝；
 *    心理老师这一端换成暖色。这不是装饰：这一端的学生带着情绪进来，
 *    冷色（尤其青蓝）在长时间对话的场景里会把人推远。
 *
 * 3. **侧边栏副标题写"心理中心"而不是"心理老师端"**。
 *    这一端在组织上就是心理中心的一个工作面，"老师"是个人，
 *    "中心"是学生真正要去的那个地方——学生看到的预约说明里也是这么写的。
 */

const menuItems = psychRoutes
  .find((r) => r.path === '/psych')
  .children
  // 只把带 icon 的放进菜单（与另外两端同一规则：无 icon = 只能从别处点开的页面）
  .filter((child) => child.meta?.icon)
  .map((child) => ({
    path: `/psych/${child.path}`,
    title: child.meta.title,
    icon: child.meta.icon,
  }))
</script>

<template>
  <div class="layout">
    <AppSidebar :items="menuItems" subtitle="心理中心" accent="warm" />

    <div class="layout__main">
      <AppHeader />
      <main class="layout__content">
        <!-- AmbientScene 的 tone 只有 deep/soft 两档（它的调色板在组件内部固定），
             所以这里用 soft。暖调差异由侧边栏 accent="warm" 与下面的纱层色温承担 ——
             硬塞一个 'warm' 会触发 props validator 警告，且组件并不知道怎么渲染它。 -->
        <AmbientScene class="layout__scene" tone="soft" />
        <div class="layout__veil" aria-hidden="true"></div>

        <div class="layout__stage" data-xy-stagger>
          <router-view v-slot="{ Component, route }">
            <transition name="fade-slide" mode="out-in">
              <component :is="Component" :variant="route.meta?.variant || undefined" />
            </transition>
          </router-view>
        </div>
      </main>
    </div>

    <!-- 心理老师端桌宠（任务11）：右键查预约与任务进度。
         只在老师端挂载——学生端那只内容是聊天，两者不是同一件东西。 -->
    <StaffDeskPet />
  </div>
</template>

<style scoped>
.layout {
  display: flex;
  height: 100vh;
  overflow: hidden;
}

.layout__main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
}

.layout__content {
  flex: 1;
  overflow-y: auto;
  background: transparent;
  position: relative;
}

.layout__scene {
  position: absolute;
  inset: 0;
}

.layout__veil {
  position: absolute;
  inset: 0;
  /* 比辅导员端多掺一点暖（最后一段混入极淡的米色）。
     刻意做得很轻：这一端承载的是高频阅读与表单，
     底色一旦有存在感，长时间看就会累 */
  background: linear-gradient(
    180deg,
    rgba(255, 253, 250, 0.52) 0%,
    rgba(255, 252, 248, 0.72) 42%,
    rgba(253, 250, 246, 0.82) 100%
  );
}

.layout__stage {
  position: relative;
  z-index: 1;
  min-height: 100%;
}

.layout__stage :deep(.xy-card:not(.el-skeleton):not(.el-card):not(.is-loading)) {
  transition:
    transform 0.2s ease,
    box-shadow 0.2s ease,
    border-color 0.2s ease;
}

.layout__stage :deep(.xy-card:not(.el-skeleton):not(.el-card):not(.is-loading):hover) {
  transform: translateY(-2px);
  box-shadow: var(--xy-shadow);
  border-color: var(--xy-border-strong);
}

.fade-slide-enter-active,
.fade-slide-leave-active {
  transition:
    opacity 0.18s ease,
    transform 0.18s ease;
}

.fade-slide-enter-from {
  opacity: 0;
  transform: translateY(6px);
}

.fade-slide-leave-to {
  opacity: 0;
}

@media print {
  .layout__scene,
  .layout__veil {
    display: none !important;
  }
}
</style>