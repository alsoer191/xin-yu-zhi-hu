<script setup>
import { onBeforeUnmount, onMounted, ref } from 'vue'

/**
 * 流光氛围背景。
 *
 * 定位：**纯装饰**。底色是缓慢流动的青蓝渐变，上面扫过一道柔光带，
 * 鼠标移动时整片底色会轻微位移，产生"幕布被推开一点"的纵深。
 * 辅导员端用它做内容区背景——那一端页面信息密度高、字号小，
 * 一块有呼吸感的底比纯灰白更能让人愿意长时间盯着看。
 *
 * 三条刻意约束：
 *
 * 1. **不写 document.body**。原始实现把位移打到 body.backgroundPosition 上，
 *    SPA 里切路由后那道偏移会留在 body 上污染其他页面。
 *    这里全部通过组件根元素的 CSS 变量传递，卸载即失效。
 *
 * 2. **位移只在 rAF 里读**。pointermove 只记录坐标，真正的写入放进
 *    requestAnimationFrame——鼠标每秒能触发上百次事件，直接写样式会造成
 *    "每帧多次样式失效"，滚动时会明显掉帧。
 *
 * 3. **尊重 prefers-reduced-motion**。开启减少动效时不跟随鼠标，
 *    只剩一层静态渐变。全局 @media 会把流光带的 animation 一起压平。
 */

const props = defineProps({
  /**
   * 底色强度。
   * - 'deep'：饱和的青蓝，适合做整屏/整区背景
   * - 'soft'：同色但降饱和，配浅色卡片时用它
   */
  tone: {
    type: String,
    default: 'soft',
    validator: (v) => ['deep', 'soft'].includes(v),
  },
  /** 是否启用鼠标视差 */
  parallax: { type: Boolean, default: true },
})

const root = ref(null)

let rafId = null
let observer = null
/** 鼠标归一化坐标（0~1），pointermove 只更新这里 */
let pointer = { x: 0.5, y: 0.5 }
/** 缓动后的实际值，逐帧逼近 pointer，避免鼠标一动画面就"跳" */
let eased = { x: 0.5, y: 0.5 }

function lerp(from, to, t) {
  return from + (to - from) * t
}

function onPointerMove(e) {
  pointer.x = e.clientX / window.innerWidth
  pointer.y = e.clientY / window.innerHeight
}

function tick() {
  eased.x = lerp(eased.x, pointer.x, 0.06)
  eased.y = lerp(eased.y, pointer.y, 0.06)

  const el = root.value
  if (el) {
    // 30%/22% 的位移幅度：再大就开始显得"画面在晃"而不是"有纵深"
    el.style.setProperty('--amb-x', `${eased.x * 30}%`)
    el.style.setProperty('--amb-y', `${eased.y * 22}%`)
  }

  rafId = requestAnimationFrame(tick)
}

function start() {
  if (rafId) return
  rafId = requestAnimationFrame(tick)
}

function stop() {
  if (rafId) {
    cancelAnimationFrame(rafId)
    rafId = null
  }
}

function prefersReducedMotion() {
  return (
    typeof window !== 'undefined' &&
    window.matchMedia &&
    window.matchMedia('(prefers-reduced-motion: reduce)').matches
  )
}

onMounted(() => {
  if (!props.parallax || prefersReducedMotion()) return

  document.addEventListener('pointermove', onPointerMove)
  start()

  // 不可见就停：辅导员端可能挂着大屏页，背景空转没必要
  if (typeof IntersectionObserver !== 'undefined' && root.value) {
    observer = new IntersectionObserver(
      ([entry]) => (entry.isIntersecting ? start() : stop()),
      { threshold: 0 },
    )
    observer.observe(root.value)
  }
})

onBeforeUnmount(() => {
  document.removeEventListener('pointermove', onPointerMove)
  stop()
  observer?.disconnect()
  observer = null
})
</script>

<template>
  <div
    ref="root"
    class="ambient"
    :class="`ambient--${tone}`"
    role="presentation"
    aria-hidden="true"
  >
    <!-- 流光带：一条半透明白色斜带从左扫到右，给静止的渐变加一个"时间感" -->
    <div class="ambient__stream"></div>
    <!-- 指针处的柔光：跟着鼠标走，制造光源在画面外的错觉 -->
    <div class="ambient__glow"></div>
  </div>
</template>

<style scoped>
.ambient {
  position: absolute;
  inset: 0;
  overflow: hidden;
  pointer-events: none;
  /* 初始位置放在中间，避免鼠标还没动时位移量是 0% 的"死角度" */
  --amb-x: 50%;
  --amb-y: 50%;
  transition: background 0.6s ease;
}

/* --xy-ambient-* 由 base.css 提供，让"氛围色"和品牌令牌同源；
   万一令牌缺失，var() 的兜底值保证这里不会变成透明 */
.ambient {
  background: linear-gradient(
    -45deg,
    var(--xy-ambient-1, #40c9c6),
    var(--xy-ambient-2, #48b9d0),
    var(--xy-ambient-3, #36a8cc),
    var(--xy-ambient-4, #42c8c2)
  );
  background-size: 400% 400%;
  background-position: var(--amb-x) var(--amb-y);
  animation: xy-ambient-flow 15s ease infinite;
}

/* deep 只是把同一组色提到更饱和，用在需要"整块颜色"的场合 */
.ambient--deep {
  filter: saturate(1.15);
}

.ambient__stream {
  position: absolute;
  top: 0;
  left: -150%;
  width: 100%;
  height: 100%;
  background: linear-gradient(
    90deg,
    transparent,
    rgba(255, 255, 255, 0.25),
    transparent
  );
  animation: xy-ambient-stream 7s linear infinite;
}

.ambient__glow {
  position: absolute;
  inset: 0;
  background: radial-gradient(
    520px 520px at var(--amb-x) var(--amb-y),
    rgba(255, 255, 255, 0.22),
    transparent 68%
  );
}
</style>

<style>
/* 全局 keyframes：见 SeasonScene 里同样的说明——
   JS/内联样式引用的动画名不会被 scoped 编译，必须放全局 */
@keyframes xy-ambient-flow {
  0% {
    background-position: 0% 50%;
  }
  50% {
    background-position: 100% 50%;
  }
  100% {
    background-position: 0% 50%;
  }
}

@keyframes xy-ambient-stream {
  0% {
    transform: translateX(0);
  }
  100% {
    transform: translateX(300%);
  }
}
</style>
