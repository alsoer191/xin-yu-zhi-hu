/**
 * 语音：朗读（TTS）与听写（ASR）。
 *
 * ── 为什么全在浏览器端做 ──
 * Web Speech API 是浏览器自带的：朗读用系统音色，听写走 Chrome/Edge 自带的识别。
 * 换成服务端方案要先解决"音频流怎么传、用谁的语音服务、按量计费多少"，
 * 对一个校园心理系统来说，这些都不用自己扛。
 *
 * ── 但它有两件必须提前处理的事 ──
 * 1. **不是所有浏览器都有**。Firefox 没有听写，Safari 的识别还不稳定。
 *    所以能力探测必须暴露给调用方，没有就**藏掉按钮**，不要给一个点了没反应的按钮。
 * 2. **识别会把声音发到浏览器厂商的服务器**（Chrome 走 Google）。
 *    这一点必须写进界面提示——学生对着树洞说的话，不能让人以为完全没出过本机。
 */

/** @returns {boolean} 能不能朗读 */
export function canSpeak() {
  return typeof window !== 'undefined' && 'speechSynthesis' in window
}

/** @returns {boolean} 能不能听写 */
export function canListen() {
  if (typeof window === 'undefined') return false
  return !!(window.SpeechRecognition || window.webkitSpeechRecognition)
}

/**
 * 取可选音色。
 *
 * ⚠️ voices 是**异步加载**的：第一次调用往往是空数组，要等 voiceschanged。
 * 所以这里返回 Promise，而不是同步返回一个可能为空的列表。
 */
export function listVoices() {
  return new Promise((resolve) => {
    if (!canSpeak()) {
      resolve([])
      return
    }
    const read = () => Array.from(window.speechSynthesis.getVoices())
    const first = read()
    if (first.length) {
      resolve(first)
      return
    }
    let done = false
    const finish = () => {
      if (done) return
      done = true
      window.speechSynthesis.removeEventListener('voiceschanged', finish)
      resolve(read())
    }
    window.speechSynthesis.addEventListener('voiceschanged', finish)
    // 某些浏览器不会触发 voiceschanged，兜底 1 秒后读一次
    setTimeout(finish, 1000)
  })
}

/** 中文音色排前面：这个系统的界面全是中文，默认念中文 */
export function zhVoices(voices) {
  const zh = voices.filter((v) => /^zh|Chinese|中文/i.test(`${v.lang} ${v.name}`))
  return zh.length ? zh : voices
}

let currentUtterance = null

/**
 * 朗读一段文字。
 *
 * @param {string} text
 * @param {{ voiceName?: string, rate?: number, onEnd?: () => void }} [opts]
 *   rate 来自设置里的"朗读语速"，voiceName 来自"朗读音色"
 */
export function speak(text, opts = {}) {
  if (!canSpeak() || !text) return Promise.resolve()
  stopSpeaking()

  return new Promise((resolve) => {
    const u = new SpeechSynthesisUtterance(text)
    u.lang = 'zh-CN'
    if (opts.rate) u.rate = Math.min(Math.max(Number(opts.rate), 0.5), 2)
    if (opts.voiceName) {
      const v = window.speechSynthesis.getVoices().find((x) => x.name === opts.voiceName)
      if (v) u.voice = v
    }
    u.onend = () => {
      currentUtterance = null
      opts.onEnd?.()
      resolve()
    }
    u.onerror = () => {
      currentUtterance = null
      opts.onEnd?.()
      resolve()
    }
    currentUtterance = u
    window.speechSynthesis.speak(u)
  })
}

/** 打断当前朗读（切页、重新发问都要调，否则两段话会叠在一起） */
export function stopSpeaking() {
  if (!canSpeak()) return
  window.speechSynthesis.cancel()
  currentUtterance = null
}

export function isSpeaking() {
  return canSpeak() && window.speechSynthesis.speaking
}

/**
 * 开一次听写。
 *
 * 只做"一次性识别"：说出话 → final 结果返回 → 自动停。
 * 不做常驻监听——那会在用户没想说话的时候也占着麦克风，
 * 心理系统里这尤其不能接受。
 *
 * @param {{ onResult?: (text: string) => void, onError?: (err: string) => void }} opts
 * @returns {{ stop: () => void }} 调用方用它做"再点一下取消"
 */
export function listen({ onResult, onError } = {}) {
  const Ctor = window.SpeechRecognition || window.webkitSpeechRecognition
  if (!Ctor) {
    onError?.('这个浏览器不支持语音输入，可以换用 Chrome 或 Edge。')
    return { stop() {} }
  }

  const rec = new Ctor()
  rec.lang = 'zh-CN'
  rec.interimResults = true
  rec.continuous = false
  rec.maxAlternatives = 1

  let finished = false
  const finish = () => {
    if (finished) return
    finished = true
    try {
      rec.stop()
    } catch {
      /* 已经停了 */
    }
  }

  rec.onresult = (e) => {
    let text = ''
    for (let i = e.resultIndex; i < e.results.length; i++) {
      text += e.results[i][0].transcript
    }
    if (text) onResult?.(text.trim())
  }

  rec.onerror = (e) => {
    finished = true
    const msg =
      e.error === 'not-allowed'
        ? '麦克风权限被拒绝了，可以在浏览器地址栏左侧的权限里重新允许。'
        : e.error === 'no-speech'
          ? '没有听到声音，再试一次吧。'
          : '语音识别没能启动，可以先打字。'
    onError?.(msg)
  }

  rec.onend = () => {
    finished = true
  }

  try {
    rec.start()
  } catch {
    onError?.('语音识别没能启动，可以先打字。')
  }

  return { stop: finish }
}