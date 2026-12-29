/**
 * 模拟网络延迟。
 *
 * 这不是为了"更像真的"，而是必须的：如果 mock 瞬时返回，
 * 页面上的 loading 态、按钮禁用态、骨架屏在本地永远看不到，
 * 等接了真实后端才会第一次暴露问题。给 120~380ms 的随机延迟，
 * 验收时就能看到真实的中间态。
 */

export function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms))
}

export function randomLatency() {
  return sleep(120 + Math.random() * 260)
}
