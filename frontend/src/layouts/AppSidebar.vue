<script setup>
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { useUiStore } from '@/stores/ui'

/**
 * 侧边导航。
 *
 * 学生端与辅导员端共用这一个组件——两端的菜单项由各自的 layout 传进来。
 * 抽出来不只是省代码：两端的选中态、折叠行为、hover 反馈因此完全一致，
 * 不会出现"学生端点一下有动效、辅导员端没有"这种割裂感。
 */

const props = defineProps({
  /** [{ path, title, icon }] */
  items: { type: Array, default: () => [] },
  /** 品牌区副标题，用于区分两端 */
  subtitle: { type: String, default: '' },
  /**
   * 色调。两端用不同色调，好让"我换了一个工作台"这件事在菜单上就看出来。
   * 只影响氛围色（选中块、左侧竖条、hover），品牌主色仍然是原来的青绿。
   *
   * 取色刻意都很浅：侧边栏是**长时间停留**的区域，
   * 高饱和的色块会在几十分钟后变成干扰，而不是美观。
   */
  accent: {
    type: String,
    default: 'cool',
    validator: (v) => ['cool', 'warm'].includes(v),
  },
})

const route = useRoute()
const uiStore = useUiStore()

const collapsed = computed(() => uiStore.sidebarCollapsed)
const isMobile = computed(() => uiStore.isMobile)
const mobileNavOpen = computed(() => uiStore.mobileNavOpen)

/**
 * 传给 el-menu 的折叠态。
 *
 * ⚠️ 移动端必须强制 false。
 * 抽屉里如果还沿用桌面端的 sidebarCollapsed=true，el-menu 会进入折叠模式——
 * 它不只是加个窄样式，而是**把菜单文字从 DOM 里摘掉**只留图标，
 * 于是"抽屉里永远显示完整菜单"这个目标会被组件内部逻辑推翻，
 * 靠 CSS 的 !important 也救不回来（文字已经不在 DOM 里了）。
 * 抽屉要的是"完整菜单"，所以这里必须显式关掉折叠。
 */
const menuCollapse = computed(() => (isMobile.value ? false : uiStore.sidebarCollapsed))

/**
 * 移动端选中菜单项后自动关抽屉。
 *
 * 不关的话：点了"心理测评"、页面确实换了，但抽屉还盖在上面，
 * 用户以为没反应——这是移动端导航最常见的"看起来卡住了"。
 * 桌面端点菜单不需要这个动作（侧边栏本来就不遮内容）。
 */
function onSelect() {
  if (uiStore.isMobile) uiStore.closeMobileNav()
}

/** el-menu 的 default-active 用当前路径匹配，子路由（如详情页）也归属到父菜单 */
const activeMenu = computed(() => {
  const exact = props.items.find((i) => i.path === route.path)
  if (exact) return exact.path
  // 详情页（/counselor/alerts/12）应让"预警看板"保持高亮
  const prefix = props.items
    .filter((i) => route.path.startsWith(`${i.path}/`))
    .sort((a, b) => b.path.length - a.path.length)[0]
  return prefix?.path || route.path
})
</script>

<template>
  <!-- 移动端遮罩：点它关抽屉。
       放在 aside **外面**、用 Teleport 到 body 也可以，但没必要——
       aside 自身在移动端是 position: fixed，同级绝对定位的遮罩不会被它盖住。
       z-index 40 比抽屉（50）低、比内容高，保证"点空白处关闭"成立。 -->
  <div
    v-if="isMobile && mobileNavOpen"
    class="sidebar__backdrop"
    @click="uiStore.closeMobileNav()"
  ></div>

  <aside
    class="sidebar"
    :class="[
      `sidebar--${accent}`,
      {
        'sidebar--collapsed': collapsed,
        'sidebar--drawer': isMobile,
        'sidebar--open': isMobile && mobileNavOpen,
      },
    ]"
  >
    <div class="sidebar__brand">
      <div class="sidebar__logo">
        <el-icon :size="20"><FirstAidKit /></el-icon>
      </div>
      <div v-show="!menuCollapse" class="sidebar__brand-text">
        <h1>心语智护</h1>
        <p v-if="subtitle">{{ subtitle }}</p>
      </div>

      <!-- 移动端抽屉的关闭按钮。桌面端不需要：那里有顶栏的折叠按钮，
           再放一个 × 只会让人犹豫该点哪个 -->
      <button
        v-if="isMobile"
        type="button"
        class="sidebar__close"
        aria-label="关闭菜单"
        @click="uiStore.closeMobileNav()"
      >
        <el-icon :size="16"><Close /></el-icon>
      </button>
    </div>

    <el-menu
      :default-active="activeMenu"
      :collapse="menuCollapse"
      :collapse-transition="false"
      router
      class="sidebar__menu"
      @select="onSelect"
    >
      <el-menu-item v-for="item in items" :key="item.path" :index="item.path">
        <el-icon><component :is="item.icon" /></el-icon>
        <template #title>{{ item.title }}</template>
      </el-menu-item>
    </el-menu>

    <!-- 底部的合规声明不是装饰：心理健康数据属于敏感个人信息，
         这一行字说明我们意识到了这件事，答辩时也是可讲的点 -->
    <div v-show="!menuCollapse" class="sidebar__foot">
      <p>数据仅用于心理关怀</p>
      <p>全程加密 · 分级授权</p>
    </div>
  </aside>
</template>

<style scoped>
/**
 * 侧边栏配色说明。
 *
 * 这个组件被学生端和辅导员端共用，所以"色调"由 accent 属性传入：
 * warm（学生端，暖沙）/ cool（辅导员端，青绿）。
 *
 * 三处刻意的克制：
 *
 * 1. **不用 :root 里那套 --xy-primary**。主色是品牌色，选中态如果也是主色，
 *    整条侧边栏会和页面里的主按钮抢注意力。这里用更浅的独立色。
 * 2. **不用高饱和背景**。侧边栏是长时间停留的区域，浓色块几十分钟后
 *    会从"好看"变成"干扰"。所以全部走低透明度叠加。
 * 3. **不写 left 竖条做选中标识**。折叠态宽度只有 64px，
 *    竖条会和图标挤在一起；改用 inset box-shadow，贴在 1px 边缘上，
 *    展开与折叠的表现完全一致，也不需要额外的伪元素。
 */
.sidebar {
  width: var(--xy-sidebar-width);
  flex: none;
  display: flex;
  flex-direction: column;
  /* 极淡的纵向渐变：底部比顶部略深一点，让整块面板有"立着"的重量感 */
  background: linear-gradient(
    180deg,
    var(--xy-surface) 0%,
    var(--xy-surface) 62%,
    var(--xy-surface-2) 100%
  );
  border-right: 1px solid var(--xy-border);
  position: relative;
  overflow: hidden;
  transition: width 0.22s ease;
}

/* 顶部微光：一团极淡的主色径向光，给大面积白加一点温度。
   放在 50% 高度以上、透明度 0.07 —— 目标是"感觉不出来但去掉会变平"。 */
.sidebar::before {
  content: '';
  position: absolute;
  inset: 0 0 auto;
  height: 260px;
  background: radial-gradient(
    220px 160px at 22% 0%,
    rgba(46, 139, 122, 0.1),
    transparent 72%
  );
  pointer-events: none;
}

/* 选中态用的三个色：浅底、竖条、hover */
.sidebar--cool {
  --side-tint: rgba(46, 139, 122, 0.14);
  --side-bar: #4aa896;
  --side-hover: rgba(46, 139, 122, 0.07);
}

.sidebar--warm {
  --side-tint: rgba(232, 165, 92, 0.17);
  --side-bar: #e0a05c;
  --side-hover: rgba(232, 165, 92, 0.09);
}

.sidebar--collapsed {
  width: var(--xy-sidebar-width-collapsed);
}

.sidebar__brand {
  display: flex;
  align-items: center;
  gap: 10px;
  height: var(--xy-header-height);
  padding: 0 16px;
  border-bottom: 1px solid var(--xy-border);
  overflow: hidden;
}

.sidebar__logo {
  flex: none;
  width: 30px;
  height: 30px;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 8px;
  background: linear-gradient(135deg, #2e8b7a 0%, #4aa896 100%);
  color: #fff;
  /* 两层阴影：一层贴边收形，一层扩散成"光晕"，
     让这个 30px 的小方块在白色侧边栏上有一点存在感 */
  box-shadow:
    0 2px 6px rgba(46, 139, 122, 0.3),
    0 6px 18px rgba(46, 139, 122, 0.18);
  transition: transform 0.25s ease;
}

.sidebar__brand:hover .sidebar__logo {
  /* 悬停时轻微转一下：3deg 刚好能被察觉，又不会显得在"晃" */
  transform: rotate(-3deg) scale(1.04);
}

.sidebar__brand-text {
  min-width: 0;
}

.sidebar__brand-text h1 {
  font-size: 15px;
  font-weight: 700;
  color: var(--xy-text);
  letter-spacing: 0.5px;
  white-space: nowrap;
}

.sidebar__brand-text p {
  font-size: 11px;
  color: var(--xy-text-placeholder);
  white-space: nowrap;
}

.sidebar__menu {
  flex: 1;
  border-right: none;
  padding: 10px 8px;
  overflow-x: hidden;
}

.sidebar__menu :deep(.el-menu-item) {
  height: 42px;
  line-height: 42px;
  border-radius: 8px;
  margin-bottom: 4px;
  font-size: 13.5px;
  color: var(--xy-text-regular);
  transition:
    background 0.18s ease,
    color 0.18s ease;
}

.sidebar__menu :deep(.el-menu-item:hover) {
  /* 用色调色而不是默认的 --xy-bg-deep：
     灰色的 hover 在暖色调侧边栏里会显得脏 */
  background: var(--side-hover);
}

.sidebar__menu :deep(.el-menu-item.is-active) {
  /* 选中态用**色调色**而不是主色的浅绿：
     学生端是暖沙、辅导员端是青绿，两端各有各的选中色，
     换角色登录的第一眼就能看出"我不在同一个工作台了" */
  background: var(--side-tint);
  color: var(--xy-primary-dark);
  font-weight: 600;
  /* 左侧竖条用 inset 阴影贴在 1px 边缘上。
     不用 border-left：那会把文字整体右推 3px，切换菜单时文字会横向跳。
     不用伪元素：折叠态只有 64px 宽，伪元素会和图标挤在一起。 */
  box-shadow: inset 3px 0 0 0 var(--side-bar);
  transition:
    background 0.18s ease,
    box-shadow 0.18s ease;
}

.sidebar__foot {
  padding: 12px 16px 16px;
  border-top: 1px solid var(--xy-border);
  font-size: 11px;
  line-height: 1.7;
  color: var(--xy-text-placeholder);
  /* 给合规声明一块极淡的色底而不是裸字：
     这两行是"我们意识到数据敏感"的声明，值得有个边界，
     但它不该抢戏——透明度压到 0.04 级别 */
  background: var(--side-tint);
  opacity: 0.92;
}

/* ─────────────────────── 移动端：抽屉式导航 ─────────────────────── */

/* 遮罩：半透明黑，点它关闭。
   ⚠️ 这里是**唯一**能用高透明度黑色的地方——遮罩必须让底下的内容
   明显暗下去，否则用户不知道"点这里能关" */
.sidebar__backdrop {
  position: fixed;
  inset: 0;
  z-index: 40;
  background: rgba(16, 26, 30, 0.42);
  backdrop-filter: blur(2px);
  -webkit-backdrop-filter: blur(2px);
  animation: xy-backdrop-in 0.2s ease both;
}

@media (max-width: 860px) {
  /**
   * 断点 860 必须与 stores/ui.js 里的 MOBILE_BREAKPOINT 同值。
   * 不同值会出现"JS 以为是手机、CSS 以为是桌面"的错位：
   * 汉堡按钮不出现，而侧边栏已经变成抽屉藏在屏幕外——导航彻底打不开。
   */
  .sidebar--drawer {
    position: fixed;
    top: 0;
    left: 0;
    bottom: 0;
    /* 比桌面端略宽：移动端要能看清菜单文字，208px 在 390px 屏上偏窄，
         但也不能超过屏宽的 80%，否则点不到遮罩关不掉 */
    width: min(280px, 82vw);
    z-index: 50;
    /* 宽度过渡在抽屉场景下没有意义（它是滑入不是变宽），改成位移 */
    transition: transform 0.24s cubic-bezier(0.22, 0.9, 0.3, 1);
    transform: translateX(-102%);
    box-shadow: none;
  }

  .sidebar--open {
    transform: translateX(0);
    box-shadow: 0 12px 48px rgba(16, 26, 30, 0.22);
  }

  /* 抽屉里永远显示完整菜单文字，不显示成图标条：
     手机上"折叠成 64px"省下的空间没有意义，但看不懂图标是硬伤 */
  .sidebar--drawer .sidebar__brand-text,
  .sidebar--drawer .sidebar__foot {
    display: block !important;
  }

  .sidebar__close {
    margin-left: auto;
    width: 30px;
    height: 30px;
    display: flex;
    align-items: center;
    justify-content: center;
    border: none;
    border-radius: 8px;
    background: transparent;
    color: var(--xy-text-muted);
    cursor: pointer;
  }

  .sidebar__close:hover {
    background: var(--xy-bg-deep);
    color: var(--xy-text);
  }

  /* 移动端菜单项加高到 46px：手指的触达面积比鼠标指针大得多，
     42px 在手机上容易点错相邻项 */
  .sidebar--drawer .sidebar__menu :deep(.el-menu-item) {
    height: 46px;
    line-height: 46px;
    margin-bottom: 2px;
  }
}

@keyframes xy-backdrop-in {
  from {
    opacity: 0;
  }
  to {
    opacity: 1;
  }
}
</style>
