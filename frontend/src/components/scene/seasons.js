/**
 * 四季视觉配置 —— 样式表与脚本的**唯一共同来源**。
 *
 * 为什么单独成一个模块：季节名要同时出现在两个地方
 *   1. CSS 的 `.spring { background: ... }` 这类皮肤
 *   2. JS 的粒子台词（春天飘花瓣、夏天飞萤火）
 * 以前这两处各写一份字符串，改一个名字就会出现"背景换季了、粒子还在飘去年的叶子"。
 * 放在这里之后，SEASON_ORDER 是唯一的顺序来源，两侧都从它派生。
 *
 * 渐变色的**第二份用途**：学生首页的欢迎区要根据当前季节换底色。
 * 那份渐变色如果写在 SeasonScene 的 <style> 里，外部组件拿不到，
 * 所以这里额外导出一份纯数据版本（ELEMENT_GRADIENT）供 JS 直接消费。
 */

/** 季节名（与 CSS 类名、粒子类型一一对应） */
export const SEASON = {
  SPRING: 'spring',
  SUMMER: 'summer',
  AUTUMN: 'autumn',
  WINTER: 'winter',
}

/** 变换顺序：春 → 夏 → 秋 → 冬 */
export const SEASON_ORDER = [SEASON.SPRING, SEASON.SUMMER, SEASON.AUTUMN, SEASON.WINTER]

/** 季节中文名。仅用于无障碍标签与调试，不参与样式 */
export const SEASON_LABEL = {
  [SEASON.SPRING]: '春',
  [SEASON.SUMMER]: '夏',
  [SEASON.AUTUMN]: '秋',
  [SEASON.WINTER]: '冬',
}

/** 每个季节对应的粒子台词 */
export const SEASON_PARTICLE = {
  [SEASON.SPRING]: 'petal',
  [SEASON.SUMMER]: 'firefly',
  [SEASON.AUTUMN]: 'leaf',
  [SEASON.WINTER]: 'snow',
}

/**
 * 季节对应的元素渐变色（纯数据，供 JS 消费）。
 *
 * ⚠️ 必须与 SeasonScene.vue 里 `.spring/.summer/...` 的 CSS 保持同值。
 * 之所以没有强行"一处生成另一处"，是因为 CSS 里的渐变要参与 1.4s 的
 * transition，动态内联 style 反而会打断过渡；两边同值 + 这里写清约束，
 * 比强行抽象更好维护。
 */
export const ELEMENT_GRADIENT = {
  [SEASON.SPRING]: 'linear-gradient(135deg, #f8fbf3, #eef7e0)',
  [SEASON.SUMMER]: 'linear-gradient(135deg, #f0f9fd, #e0f2f9)',
  [SEASON.AUTUMN]: 'linear-gradient(135deg, #fcf6ef, #f7e9da)',
  [SEASON.WINTER]: 'linear-gradient(135deg, #f7f9fc, #eef2f7)',
}

/**
 * 每个季节在元素渐变色之上叠的一层暖色辉光。
 *
 * 透明度定得比"好看"更保守一点，是因为它要**铺在卡片底下**：
 * 学生首页的卡片是 0.82 不透明的毛玻璃，辉光太浓会把卡片底色也染黄，
 * 浅色正文（--xy-text-muted）在暖底上掉对比度掉得很快。
 * 现在的取值经过实测：既能让"换季"看得出来，又不影响正文可读性。
 */
export const ELEMENT_GLOW = {
  [SEASON.SPRING]: 'rgba(196, 232, 168, 0.72)',
  [SEASON.SUMMER]: 'rgba(255, 240, 170, 0.60)',
  [SEASON.AUTUMN]: 'rgba(242, 198, 146, 0.68)',
  [SEASON.WINTER]: 'rgba(206, 226, 244, 0.62)',
}
