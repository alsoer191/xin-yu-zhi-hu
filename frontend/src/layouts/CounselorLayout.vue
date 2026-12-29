<script setup>
import { onBeforeUnmount, onMounted } from 'vue'
import AppHeader from './AppHeader.vue'
import AppSidebar from './AppSidebar.vue'
import AmbientScene from '@/components/scene/AmbientScene.vue'
import counselorRoutes from '@/router/routes.counselor'
import StaffDeskPet from '@/components/pet/StaffDeskPet.vue'
import { useUiStore } from '@/stores/ui'

/**
 * 辅导员端布局。
 *
 * 比其他布局多做一件事：**进入即开始轮询值班通道**。
 * 危机工单的处置时限是 24 小时，辅导员不可能一直手动刷新看板——
 * 角标必须在没有任何操作的情况下自己变。离开布局时停掉，否则路由切换会叠加定时器。
 *
 * ── 这一版新增的只有氛围层 ──
 *
 * 内容区垫了一层流光青蓝背景。学生端是"四季淡雅 + 暖色"，这一端刻意走另一条路：
 * 同一色系但更饱和、带流动感。两端同源不同调，
 * 换角色登录的第一眼就能感觉出"我到了一个不同的工作台"，
 * 而不是两张只有菜单文字不同的同一个页面。
 */

const menuItems = counselorRoutes
  .find((r) => r.path === '/counselor')
  .children
  // 只把带 icon 的放进菜单：详情页/工作台这类"只能从别处点开"的页面
  // 不给 icon，就不该占据一级导航（学生端就因为漏了这句出现过死链菜单项）
  .filter((child) => child.meta?.icon)
  .map((child) => ({
    path: `/counselor/${child.path}`,
    title: child.meta.title,
    icon: child.meta.icon,
  }))

const uiStore = useUiStore()

onMounted(() => uiStore.startDuty())
onBeforeUnmount(() => uiStore.stopDuty())
</script>

<template>
  <div class="layout">
    <!-- accent="cool" 是默认值，这里显式写出来，让"两端色调不同"这件事在代码里可见 -->
    <AppSidebar :items="menuItems" subtitle="辅导员端" accent="cool" />

    <div class="layout__main">
      <AppHeader />
      <main class="layout__content">
        <!-- 流光青蓝氛围底。铺满内容区、不接指针事件、aria-hidden，
             滚动与点击全部穿透到上面的内容 -->
        <AmbientScene class="layout__scene" tone="soft" />

        <!-- 柔化纱层：青蓝底直接衬白卡片时，卡片边缘会"浮"得有点硬，
             而且在饱和底上长时间读小字容易累。这一层白纱把整体压亮压淡，
             保证正文对比度的同时留住底色的温度 -->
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

    <!-- 辅导员端桌宠（优化8）：点开是"今天要处理什么"，与学生端的对话框、老师端的待办都不是同一件事。
         全端都要有，否则同一个账号换了端登录会以为桌宠丢了。 -->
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
  /* 原来的 var(--xy-page-bg) 换成透明：底色由 AmbientScene 提供，
     两层不透明背景叠在一起会互相遮蔽 */
  background: transparent;
  position: relative;
}

/* 与学生端同款理由：用 absolute 跟随 flex 宽度，
   不用 fixed + 侧边栏宽度令牌（折叠时会错位） */
.layout__scene {
  position: absolute;
  inset: 0;
}

.layout__veil {
  position: absolute;
  inset: 0;
  /* 上淡下浓：顶栏附近留更多底色（那里没有正文），
     越往下正文越密，纱就越厚 */
  background: linear-gradient(
    180deg,
    rgba(255, 255, 255, 0.5) 0%,
    rgba(255, 255, 255, 0.7) 42%,
    rgba(255, 255, 255, 0.8) 100%
  );
}

.layout__stage {
  position: relative;
  z-index: 1;
  min-height: 100%;
}

/**
 * 卡片悬停抬起。与学生端同一套规则，但这一端的卡片常承载表格与图表，
 * 抬起幅度压到 2px 并只动 transform/shadow —— 表格跟着位移会让人看错行。
 * 排除 .el-card（Element Plus 自带容器，很多是纯壳）与加载态。
 */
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

/* 故意不写 :has(.screen) 之类的规则来给大屏页摘掉氛围层：
   DataScreen 的根元素 .screen 自带不透明的深色底（#08151c + 两团径向光），
   它自己就把氛围层盖住了。多写一条基于类名的选择器，等于让"大屏页叫什么名字"
   变成氛围层的隐式依赖——改个类名就静默失效，收益还是零。 */

/* 打印同理：报告背面不该印一层彩色流光 */
@media print {
  .layout__scene,
  .layout__veil {
    display: none !important;
  }
}
</style>
