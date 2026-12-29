<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import {
  SEASON,
  SEASON_LABEL,
  SEASON_ORDER,
  SEASON_PARTICLE,
} from './seasons'

/**
 * 四季氛围背景层。
 *
 * 定位：**纯装饰**，不持有任何业务数据，也不碰全局 DOM。
 * 它被用在两个地方——
 *   - 登录页：作为整页背景（palette="all"），四季轮转
 *   - 学生端布局：作为内容区的氛围底（palette="all"，但学生端只保留暖色季）
 * 两边共用同一份粒子/渐变实现，避免"登录页会飘花瓣、学生页不会"的割裂。
 *
 * 三条刻意的设计约束：
 *
 * 1. **不写 document.body**。原始实现把鼠标位置打到 body 的 backgroundPosition 上，
 *    这在单页应用里是全局污染：用户切到别的路由，body 上那道位移还在。
 *    改成组件内的事件绑定 + 卸载时清理。
 *
 * 2. **粒子是 DOM 元素，不是 canvas**。数量固定 22 个、尺寸 3~18px，
 *    DOM 开销可以忽略；换来的是能用 CSS @keyframes 描述"花瓣旋转飘落"
 *    "萤火明暗浮动"这类很难手写的运动曲线，而且天然走 prefers-reduced-motion。
 *
 * 3. **降级到无动效**。系统开启"减少动效"时，上面那个全局 @media 会把
 *    animation-duration 压到 0.01ms、迭代 1 次——粒子会瞬间落完然后停在原地。
 *    所以这里在 JS 侧再挡一道：检测到 reduce 就干脆不生成粒子，
 *    只留静态渐变和柔光，页面上不会出现一堆静止的"假雪花"。
 */

const props = defineProps({
  /**
   * 参与轮转的季节集合。
   * - 'all'：四季全上（登录页）
   * - Array：指定季节（学生端只给暖色的春/秋，避免夏天偏冷的蓝调压掉"温馨"）
   */
  palette: {
    type: [String, Array],
    default: 'all',
    validator: (v) => v === 'all' || Array.isArray(v),
  },
  /** 每季停留时长（毫秒） */
  stayTime: { type: Number, default: 60000 },
  /** 单季粒子数量 */
  count: { type: Number, default: 22 },
  /** 固定某一季、不轮转。传 SEASON.* 之一 */
  fixed: { type: String, default: '' },
  /** 粒子生长是否错峰（true 时粒子逐个出现，像自然飘入） */
  stagger: { type: Boolean, default: true },
})

/** 当前季节名。父组件可用 v-model 之外的 watch 监听，也可直接读 provide 的值 */
const current = ref(SEASON.SPRING)
const switching = ref(false)

/** 参与轮转的季节列表 */
const pool = computed(() => {
  const list =
    props.palette === 'all'
      ? SEASON_ORDER
      : SEASON_ORDER.filter((s) => props.palette.includes(s))
  return list.length ? list : SEASON_ORDER
})

const classNames = computed(() => ({
  [current.value]: true,
  switching: switching.value,
}))

const label = computed(() => SEASON_LABEL[current.value] || '')

const box = ref(null)

/**
 * 粒子登记表。每项持有 { el, tail }——
 * tail 是"开始消失"的延时（毫秒），用来让粒子在切季时错峰退场：
 * 一次性移除 22 个带动画的元素，视觉上会像画面被"抽走"了一下。
 */
let particles = []
let switchTimer = null
let loopTimer = null

/**
 * 系统是否要求减少动效。
 * 这个媒体查询在 base.css 里被用来把所有动画压成瞬时；
 * 这里必须主动读一次，否则会生成 22 个"落下即定格"的粒子贴在屏幕上。
 */
function prefersReducedMotion() {
  return (
    typeof window !== 'undefined' &&
    window.matchMedia &&
    window.matchMedia('(prefers-reduced-motion: reduce)').matches
  )
}

/** 给一个粒子元素套上所属季节的尺寸、颜色与动画 */
function decorate(el, type) {
  // 尺寸分层：七成小粒子打底，三成大粒子做点缀，避免整屏一个节奏
  const size =
    Math.random() < 0.7 ? Math.random() * 6 + 3 : Math.random() * 10 + 8
  el.style.width = `${size}px`
  el.style.height = `${size}px`
  el.style.left = `${Math.random() * 100}%`
  el.style.top = '-5%'

  const duration = 3 + Math.random() * 4
  const delay = Math.random() * 4

  switch (type) {
    case SEASON_PARTICLE[SEASON.SPRING]:
      el.style.background = '#d9eecb'
      el.style.borderRadius = '50% 0 50% 0'
      el.style.animation = `xy-fall-petal ${duration}s linear ${delay}s infinite`
      break
    case SEASON_PARTICLE[SEASON.SUMMER]:
      el.style.background = '#fff8bc'
      el.style.borderRadius = '50%'
      el.style.boxShadow = '0 0 8px #fff299'
      el.style.animation = `xy-float-firefly ${duration}s ease-in-out ${delay}s infinite`
      break
    case SEASON_PARTICLE[SEASON.AUTUMN]:
      el.style.background = '#e6c39c'
      el.style.borderRadius = '30% 70%'
      el.style.animation = `xy-fall-leaf ${duration}s linear ${delay}s infinite`
      break
    default:
      el.style.background = '#ffffff'
      el.style.borderRadius = '50%'
      el.style.boxShadow = '0 0 3px #eef2f7'
      el.style.animation = `xy-fall-snow ${duration}s linear ${delay}s infinite`
  }
}

/** 销毁单个粒子（先淡出再移除，避免硬切） */
function retire(el, delay = 0) {
  const kill = () => {
    el.style.transition = 'opacity 0.6s ease'
    el.style.opacity = '0'
    setTimeout(() => el.remove(), 620)
  }
  if (delay > 0) setTimeout(kill, delay)
  else kill()
}

/** 清空全部粒子；staggered=true 时错峰退场（切季用），false 时立即清（卸载用） */
function clearParticles(staggered) {
  particles.forEach(({ el, tail }, i) => {
    if (staggered) retire(el, tail + i * 12)
    else el.remove()
  })
  particles = []
}

/** 按当前季节生成粒子 */
function spawnParticles(type) {
  const host = box.value
  if (!host || prefersReducedMotion()) return

  for (let i = 0; i < props.count; i++) {
    const el = document.createElement('span')
    decorate(el, type)

    // 错峰出现：每颗延后 120ms 长出来，第一颗立刻出现
    const tail = i * 120
    if (props.stagger && tail > 0) {
      el.style.opacity = '0'
      setTimeout(() => {
        // 期间可能已经切季/卸载，元素已不在 DOM 上就不再改它
        if (el.isConnected) el.style.opacity = ''
      }, tail)
    }

    particles.push({ el, tail: i * 120 })
    host.appendChild(el)
  }
}

/** 切到指定季节 */
function applySeason(name, { silent = false } = {}) {
  current.value = name

  if (!silent) {
    switching.value = true
    clearTimeout(switchTimer)
    switchTimer = setTimeout(() => {
      switching.value = false
    }, 1200)
  }

  // 旧粒子错峰退场，新粒子随后进场；两者重叠约 0.3s，过渡不会出现空档
  clearParticles(!silent)
  spawnParticles(SEASON_PARTICLE[name])
}

function next() {
  const list = pool.value
  const idx = list.indexOf(current.value)
  applySeason(list[(idx + 1) % list.length])
}

function startLoop() {
  if (props.fixed || pool.value.length < 2 || props.stayTime <= 0) return
  loopTimer = setInterval(next, props.stayTime)
}

onMounted(() => {
  applySeason(props.fixed || pool.value[0], { silent: true })
  startLoop()
})

onBeforeUnmount(() => {
  clearInterval(loopTimer)
  clearTimeout(switchTimer)
  // 卸载时必须硬清：错峰退场排的定时器会打在已卸载的 DOM 上
  clearParticles(false)
})

defineExpose({ current, next, applySeason })
</script>

<template>
  <div class="season-scene" :class="classNames" role="presentation" aria-hidden="true">
    <div ref="box" class="season-scene__particles"></div>
    <span class="season-scene__sr">{{ label }}季氛围</span>
  </div>
</template>

<style scoped>
.season-scene {
  position: absolute;
  inset: 0;
  overflow: hidden;
  /* 渐变要跟着季节走，用 transition 让换季像光线变化而不是闪一下 */
  transition: background 1.4s ease-in-out;
  /* 装饰层永远不接事件，否则会挡住底下的按钮 */
  pointer-events: none;
}

/* 呼吸柔光：两团白色径向渐变缓慢缩放，给纯渐变加一点"活气" */
.season-scene::before {
  content: '';
  position: absolute;
  inset: 0;
  background:
    radial-gradient(circle at 20% 30%, rgba(255, 255, 255, 0.35), transparent 45%),
    radial-gradient(circle at 80% 70%, rgba(255, 255, 255, 0.25), transparent 40%);
  animation: xy-bg-breath 18s ease-in-out infinite alternate;
}

/* 切季淡闪遮罩：换背景的那一瞬叠一层薄白，掩盖渐变的接缝 */
.season-scene::after {
  content: '';
  position: absolute;
  inset: 0;
  background: rgba(255, 255, 255, 0);
  transition: background 1.2s ease;
}

.season-scene.switching::after {
  background: rgba(255, 255, 255, 0.18);
}

/* ── 四季底色 ──
   全部走极浅的取色：这是"氛围底"不是背景图，
   上面的卡片要保证对比度，底色一深文字就开始发灰。 */
.spring {
  background: linear-gradient(135deg, #f8fbf3, #eef7e0);
}

.summer {
  background: linear-gradient(135deg, #f0f9fd, #e0f2f9);
}

.autumn {
  background: linear-gradient(135deg, #fcf6ef, #f7e9da);
}

.winter {
  background: linear-gradient(135deg, #f7f9fc, #eef2f7);
}

.season-scene__particles {
  position: absolute;
  inset: 0;
  overflow: hidden;
}

.season-scene__particles :deep(span) {
  position: absolute;
  opacity: 0.7;
}

/* 给屏幕阅读器留一句季节说明；装饰层本身 aria-hidden，
   这一句主要是让"季节在变"这件事在可访问性树里不是完全空白 */
.season-scene__sr {
  position: absolute;
  width: 1px;
  height: 1px;
  overflow: hidden;
  clip: rect(0 0 0 0);
  white-space: nowrap;
}
</style>

<style>
/**
 * keyframes 必须是全局的。
 * scoped 样式里的 @keyframes 会被编译成带 data-v 哈希的名字，
 * 而粒子的 animation 是 JS 用内联 style 拼字符串写上去的——
 * 它写的是 `xy-fall-petal`，编译后的名字是 `xy-fall-petal-7ba3f2`，对不上，
 * 表现就是"粒子生成了但一动不动"。前缀 xy- 用来避免和业务动画重名。
 */
@keyframes xy-bg-breath {
  0% {
    opacity: 0.5;
    transform: scale(1);
  }
  100% {
    opacity: 0.9;
    transform: scale(1.12);
  }
}

@keyframes xy-fall-petal {
  0% {
    transform: translateY(0) rotate(0deg);
    opacity: 0;
  }
  12% {
    opacity: 0.7;
  }
  100% {
    transform: translateY(110vh) rotate(720deg);
    opacity: 0;
  }
}

@keyframes xy-float-firefly {
  0% {
    transform: translate(0, 0);
    opacity: 0.2;
  }
  50% {
    transform: translate(24px, -36px);
    opacity: 1;
  }
  100% {
    transform: translate(0, 0);
    opacity: 0.2;
  }
}

@keyframes xy-fall-leaf {
  0% {
    transform: translateY(0) rotate(0deg);
    opacity: 0;
  }
  12% {
    opacity: 0.7;
  }
  100% {
    transform: translateY(110vh) rotate(-540deg);
    opacity: 0;
  }
}

@keyframes xy-fall-snow {
  0% {
    transform: translateY(0) translateX(0);
    opacity: 0;
  }
  12% {
    opacity: 0.8;
  }
  100% {
    transform: translateY(110vh) translateX(36px);
    opacity: 0;
  }
}
</style>
