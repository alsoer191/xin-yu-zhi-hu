<script setup>
import { provide, ref } from 'vue'
import AppHeader from './AppHeader.vue'
import AppSidebar from './AppSidebar.vue'
import SeasonScene from '@/components/scene/SeasonScene.vue'
import DeskPet from '@/components/pet/DeskPet.vue'
import studentRoutes from '@/router/routes.student'
import { SEASON } from '@/components/scene/seasons'

/**
 * 学生端布局。
 *
 * 菜单项**从路由配置里派生**，而不是在这里再手写一份数组——
 * 手写的那份迟早会和 routes.student.js 对不上，表现为"新加的页面点不到"。
 *
 * ── 这一版新增的只有氛围层 ──
 *
 * 内容区后面垫了一层四季背景。它**不是内容的一部分**：
 * 用 position:absolute 铺满内容区、pointer-events:none、aria-hidden，
 * 所以滚动、点击、键盘 Tab 的顺序全都不受影响。
 *
 * 学生端的季节池刻意**只给春与秋**：
 * 需求是"温馨好看"。夏天的底色偏冷蓝、冬天偏冷灰，四色轮转下来，
 * 学生有 50% 的时间看到的是一片冷调；只留春天的嫩绿与秋天的暖沙，
 * 整端就稳定在暖色区间里，和主色青绿形成冷暖互补而不是互相打架。
 *
 * 当前季节用 provide 下发给页面——学生首页的欢迎区要跟着换底色，
 * 否则"背景在过秋天、欢迎卡还是春天绿"，季节就成了纯装饰而不是一套视觉。
 */

/**
 * 侧边栏菜单 = 学生端路由里**带 icon** 的那几条。
 *
 * ⚠️ 这里的 filter 不是可选的：`routes.student.js` 明确约定
 *    "只有带 meta.icon 的才会出现在菜单里"，用来把「测评报告」这类
 *    只能从别处点开的页面排除在外。
 *    早先这里漏了 filter，结果「测评报告」被塞进菜单，
 *    而且它的 path 是 `assessment/result/:sessionId`（带路由参数），
 *    拼出来是一条永远点不进去的死链 —— 用户在一级菜单里看到它，
 *    点了没反应。所以 filter 必须与那条约定同时存在，改这里先看路由文件的头部注释。
 */
const menuItems = studentRoutes
  .find((r) => r.path === '/student')
  .children.filter((child) => child.meta?.icon)
  .map((child) => ({
    path: `/student/${child.path}`,
    title: child.meta.title,
    icon: child.meta.icon,
  }))

/** 学生端的花期：只保留暖色的两季 */
const STUDENT_SEASONS = [SEASON.SPRING, SEASON.AUTUMN]

/** 从秋天开始：入学季与"暖"的心理预期更贴，也避免一进来就是嫩绿 */
const season = ref(SEASON.AUTUMN)

/**
 * 下发季节给子页面。
 *
 * 用 provide 而不是塞进 ui store：这是**纯视觉状态**，
 * ui store 的注释里写得很清楚"不要往里塞不属于业务实体的东西"——
 * 季节没有接口、没有持久化需求，进 store 只会让它变成一个孤儿字段。
 * 页面拿不到时（比如在布局外单独渲染）用默认值兜底，不会报错。
 */
provide('studentSeason', season)
</script>

<template>
  <div class="layout">
    <!-- accent="warm"：学生端整体走暖色，侧边栏的选中块也跟着走暖沙色，
         和辅导员端的青绿拉开区分 -->
    <AppSidebar :items="menuItems" subtitle="学生端" accent="warm" />

    <div class="layout__main">
      <AppHeader />
      <main class="layout__content">
        <!-- 氛围底：垫在内容之下、铺满内容区、不接指针事件。
             放在 <main> 内部而不是外面，是为了让它**只覆盖内容区**——
             侧边栏和顶栏保持原有的实色，导航的可读性不参与这场视觉改动 -->
        <SeasonScene v-model="season" class="layout__scene" :palette="STUDENT_SEASONS" />

        <!-- data-xy-stagger：让本页的卡片依次淡入（见 main.css 的动效约定）。
             挂在内容容器上而不是每张卡片上，页面组件不需要知道这件事 -->
        <div class="layout__stage" data-xy-stagger>
          <router-view v-slot="{ Component }">
            <!-- 页面切换加淡入：不做横向滑动——侧边栏导航是纵向层级，
                 横向位移会暗示一个并不存在的"层级顺序" -->
            <transition name="fade-slide" mode="out-in">
              <component :is="Component" />
            </transition>
          </router-view>
        </div>
      </main>
    </div>

    <!-- 桌面助手（任务7）：只在学生端出现，老师端页面是做事的，浮个立绘只会分心。
         它自己读 user_settings 的开关与缩放，关掉就整个不渲染 -->
    <DeskPet />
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
  /* 原来这里是 var(--xy-page-bg)，现在换成透明：
     底色交给 SeasonScene，保留 page-bg 的话两层渐变会叠成一块脏色 */
  background: transparent;
  position: relative;
}

/* 氛围底垫满内容区。
   **不要用 position: fixed + left: var(--xy-sidebar-width)**：
   侧边栏折叠时宽度变成 64px，而 --xy-sidebar-width 这个令牌并不跟着变，
   背景会原地不动地盖住收起来的侧边栏。
   放在 .layout__content 里用 absolute，就自动跟随侧边栏的 flex 宽度，
   展开/折叠都不用额外处理。 */
.layout__scene {
  position: absolute;
  inset: 0;
}

/* 内容容器：撑在氛围底之上。z-index 只给这一个，避免整页出现多层堆叠上下文 */
.layout__stage {
  position: relative;
  z-index: 1;
  min-height: 100%;
}

/**
 * 学生端全站卡片走毛玻璃。
 *
 * 写在布局的 scoped 里、用 :deep() 穿透：
 * .xy-card 是 main.css 里的全局类，渲染在学生端的每个子页面里，
 * 布局这一层是不带 data-v 属性的祖先——scoped 选择器默认要求
 * 元素自己带属性，所以必须用 :deep() 才能命中。
 *
 * 放在这里而不是每个页面各写一遍：学生端有 8 个页面，
 * 逐个复制等于给自己埋 8 处以后会不一致的地方。
 */
.layout__stage :deep(.xy-card) {
  background: var(--xy-card-frost);
  backdrop-filter: var(--xy-card-frost-blur);
  -webkit-backdrop-filter: var(--xy-card-frost-blur);
  border-color: rgba(255, 255, 255, 0.7);
}

/* 骨架屏是加载占位，灰条压在透明底上会看不清，恢复实色 */
.layout__stage :deep(.el-skeleton.xy-card) {
  background: var(--xy-surface);
}

/**
 * 卡片悬停时轻微抬起 + 阴影加深。
 *
 * 排除几类不该动的卡片：
 *   - .el-skeleton：加载占位，抬起来像是已经加载好了
 *   - .el-card：Element Plus 自带卡片，很多是纯展示容器，抬起会显脏
 *   - .is-loading：加载中的卡片不要响应鼠标
 *
 * 只动 transform 与 box-shadow，且位移压到 2px——
 * 再大就会让密集页面在快速划动时"到处在跳"。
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

/**
 * 打印时必须把氛围底摘掉。
 *
 * 打印不会渲染 background-position 之类的装饰，但**会打印渐变与粒子元素**，
 * 结果是每页报告背面都印一层彩色的飘落物。
 * 这里用 !important 是因为 SeasonScene 的样式在子组件里，
 * scoped 编译后是 `.season-scene[data-v-a]`，优先级高于这里的单类选择器。
 */
@media print {
  .layout__scene {
    display: none !important;
  }
}
</style>
