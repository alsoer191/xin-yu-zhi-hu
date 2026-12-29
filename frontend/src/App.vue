<script setup>
/**
 * 根组件。
 *
 * 刻意保持"空"——中文语言包在 main.js 安装 ElementPlus 时传入，
 * 全局样式在 main.css 引入，路由布局由各路由的 layout 组件负责。
 * 根组件一旦开始承载逻辑，就会出现"这个到底该写 App 还是写 layout"的扯皮。
 */
</script>

<template>
  <router-view />
</template>
