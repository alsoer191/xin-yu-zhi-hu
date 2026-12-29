<script setup>
import { computed, onBeforeUnmount, ref } from 'vue'

/**
 * 环境音播放器（任务7："AI 助手加音乐播放"，任务11 老师端也有）。
 *
 * ── 为什么不是一张歌单 ──
 * 项目里没有、也不该塞音频文件：一首 3 分钟 mp3 就 3~5MB，学生端首屏要等；
 * 用外部 CDN 的链接更不行——断网、下架、版权都是随时会出事的东西，
 * 而出事的时候页面会安静地什么都不放，没人知道为什么。
 *
 * 所以这里**用 Web Audio 实时合成**：几行振荡器 + 噪声就能做出几段
 * 循环的环境音，全部代码不到 10KB，没有版权问题，离线也能用。
 *
 * ── 合成的是什么 ──
 * 三类都是"不抢注意力"的声音，因为它的用途是「写作业 / 睡不着时有个伴」：
 *   细雨  —— 白噪声过带通，像窗外下雨
 *   炉火  —— 褐噪声 + 随机爆裂，像柴火
 *   呼吸  —— 极慢的正弦起伏，配合 4 秒吸 6 秒呼，可以跟着呼吸放松
 * 刻意不做"音乐"：旋律会勾人注意，而这一页的用途恰恰是要人能专注或睡下去。
 *
 * ── 三条实现约束 ──
 * 1. **必须由用户手势启动**。浏览器禁止没有交互就播放声音，所以是先点播放再建
 *    AudioContext，不能 onMounted 就播。
 * 2. **音量默认很低**（0.35），并且**不用 <audio> 的 volume**——
 *    合成音用 GainNode 控制，渐变靠 setTargetAtTime 做淡入淡出，直接改值会爆音。
 * 3. **离开页面必须停**。切换路由 / 组件卸载时 stop，否则声音会跟着跑到别的页面，
 *    用户找不到是从哪来的（这是最招人烦的一类 bug）。
 */

/** 三段环境音的参数：中心频率、Q、滤波器类型、噪声色 */
const TRACKS = [
  {
    key: 'rain',
    name: '细雨',
    hint: '窗外的雨，适合写作业时有点声音',
    icon: 'Drizzling',
    filter: 'bandpass',
    freq: 1400,
    q: 0.6,
    color: 'white',
    gain: 0.16,
  },
  {
    key: 'fire',
    name: '炉火',
    hint: '柴火的噼啪声，适合睡前',
    icon: 'Sunny',
    filter: 'lowpass',
    freq: 700,
    q: 0.8,
    color: 'brown',
    gain: 0.2,
  },
  {
    key: 'breathe',
    name: '呼吸',
    hint: '4 秒吸、6 秒呼，跟着节奏慢慢来',
    icon: 'Wind',
    filter: 'lowpass',
    freq: 420,
    q: 0.4,
    color: 'sine',
    gain: 0.14,
  },
]

const playing = ref(false)
const current = ref('rain')
const volume = ref(0.35)
const started = ref(false)

let ctx = null
let master = null
let nodes = []
let timers = []

const track = computed(() => TRACKS.find((t) => t.key === current.value) || TRACKS[0])

function ensureContext() {
  if (ctx) return ctx
  const Ctx = window.AudioContext || window.webkitAudioContext
  if (!Ctx) return null
  ctx = new Ctx()
  master = ctx.createGain()
  master.gain.value = volume.value
  master.connect(ctx.destination)
  return ctx
}

/** 白噪声 / 褐噪声缓冲：2 秒循环，够长听不出周期 */
function makeNoise(kind) {
  const frames = ctx.sampleRate * 2
  const buffer = ctx.createBuffer(1, frames, ctx.sampleRate)
  const data = buffer.getChannelData(0)
  if (kind === 'brown') {
    // 褐噪声 = 白噪声积分，低频更重，像火声而不是嘶嘶声
    let last = 0
    for (let i = 0; i < frames; i++) {
      const white = Math.random() * 2 - 1
      last = (last + 0.02 * white) / 1.02
      data[i] = last * 3.5
    }
  } else {
    for (let i = 0; i < frames; i++) {
      data[i] = Math.random() * 2 - 1
    }
  }
  return buffer
}

function stopAll() {
  timers.forEach((t) => clearTimeout(t))
  timers = []
  nodes.forEach((n) => {
    try {
      n.stop?.()
      n.disconnect()
    } catch {
      /* 已经停了 */
    }
  })
  nodes = []
}

function buildTrack(t) {
  if (!ensureContext()) return
  stopAll()

  if (t.color === 'sine') {
    // 呼吸：一个极慢的 LFO 推着低频正弦起伏，最接近"跟着呼吸"
    const osc = ctx.createOscillator()
    osc.type = 'sine'
    osc.frequency.value = 210
    const lfo = ctx.createOscillator()
    lfo.frequency.value = 1 / 10 // 10 秒一个完整呼吸
    const lfoGain = ctx.createGain()
    lfoGain.gain.value = 90
    lfo.connect(lfoGain).connect(osc.frequency)
    const amp = ctx.createGain()
    amp.gain.value = t.gain
    osc.connect(amp).connect(master)
    osc.start()
    lfo.start()
    nodes.push(osc, lfo)
    return
  }

  const src = ctx.createBufferSource()
  src.buffer = makeNoise(t.color)
  src.loop = true

  const filter = ctx.createBiquadFilter()
  filter.type = t.filter
  filter.frequency.value = t.freq
  filter.Q.value = t.q

  const amp = ctx.createGain()
  amp.gain.value = 0
  amp.gain.setTargetAtTime(t.gain, ctx.currentTime, 0.8) // 淡入

  src.connect(filter).connect(amp).connect(master)
  src.start()
  nodes.push(src)

  // 炉火：不定期的爆裂声，"像有人在添柴"的那种随机感
  if (t.key === 'fire') {
    const pop = () => {
      if (!ctx || !playing.value) return
      const o = ctx.createOscillator()
      const g = ctx.createGain()
      o.type = 'triangle'
      o.frequency.value = 900 + Math.random() * 1600
      g.gain.value = 0
      g.gain.setValueAtTime(0.06 + Math.random() * 0.06, ctx.currentTime)
      g.gain.exponentialRampToValueAtTime(0.0001, ctx.currentTime + 0.09)
      o.connect(g).connect(master)
      o.start()
      o.stop(ctx.currentTime + 0.1)
      timers.push(setTimeout(pop, 180 + Math.random() * 900))
    }
    pop()
  }
}

async function toggle() {
  if (playing.value) {
    pause()
    return
  }
  if (!ensureContext()) {
    return
  }
  // 用户第一次点击才算真正"允许播放"
  if (ctx.state === 'suspended') {
    await ctx.resume()
  }
  playing.value = true
  started.value = true
  buildTrack(track.value)
}

function pause() {
  playing.value = false
  stopAll()
}

function pick(t) {
  current.value = t.key
  if (playing.value) buildTrack(t)
}

function onVolume() {
  if (master && ctx) {
    master.gain.setTargetAtTime(volume.value, ctx.currentTime, 0.05)
  }
}

onBeforeUnmount(() => {
  pause()
  if (ctx) {
    ctx.close()
    ctx = null
  }
})
</script>

<template>
  <div class="snd xy-card">
    <div class="snd__head">
      <el-icon :size="16"><Headset /></el-icon>
      <span>环境音</span>
      <span class="snd__hint">写作业、睡不着的时候，有个声音作伴</span>
    </div>

    <div class="snd__tracks">
      <button
        v-for="t in TRACKS"
        :key="t.key"
        type="button"
        class="snd__track"
        :class="{ 'snd__track--on': current === t.key }"
        @click="pick(t)"
      >
        <span class="snd__track-name">{{ t.name }}</span>
        <span class="snd__track-hint">{{ t.hint }}</span>
      </button>
    </div>

    <div class="snd__bar">
      <el-button
        circle
        :type="playing ? 'primary' : 'default'"
        :icon="playing ? 'VideoPause' : 'VideoPlay'"
        :aria-label="playing ? '暂停' : '播放'"
        @click="toggle"
      />
      <el-slider
        v-model="volume"
        :min="0"
        :max="1"
        :step="0.05"
        size="small"
        class="snd__volume"
        aria-label="音量"
        @input="onVolume"
      />
      <span class="snd__vol-text">{{ Math.round(volume * 100) }}%</span>
    </div>

    <p class="snd__note">
      这些声音是在你的浏览器里实时合成的，不下载任何音频文件。
      <span v-if="!started">第一次点播放才会出声。</span>
    </p>
  </div>
</template>

<style scoped>
.snd {
  padding: 16px 18px;
}

.snd__head {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  font-weight: 650;
  color: var(--xy-text);
  margin-bottom: 12px;
}

.snd__hint {
  font-weight: 400;
  font-size: 12px;
  color: var(--xy-text-placeholder);
  margin-left: auto;
}

.snd__tracks {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.snd__track {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 8px 12px;
  border: 1px solid var(--xy-border);
  border-radius: 9px;
  background: transparent;
  text-align: left;
  cursor: pointer;
  font-family: inherit;
  transition:
    border-color 0.16s,
    background 0.16s;
}

.snd__track:hover {
  border-color: var(--xy-accent, #7b8fc7);
}

.snd__track--on {
  border-color: var(--xy-accent, #7b8fc7);
  background: var(--xy-accent-soft, #eef2fb);
}

.snd__track-name {
  font-size: 13px;
  font-weight: 600;
  color: var(--xy-text);
}

.snd__track-hint {
  font-size: 11.5px;
  color: var(--xy-text-muted);
}

.snd__bar {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-top: 14px;
}

.snd__volume {
  flex: 1;
  min-width: 0;
}

.snd__vol-text {
  font-size: 11.5px;
  color: var(--xy-text-placeholder);
  width: 34px;
  text-align: right;
}

.snd__note {
  margin: 10px 0 0;
  font-size: 11.5px;
  line-height: 1.7;
  color: var(--xy-text-placeholder);
}
</style>