<script setup>
/**
 * 老师端桌宠的外壳（优化8：三端基础配置要一致，桌宠缩放要能改）。
 *
 * 老师/辅导员端在这里只需要"挂一个能改大小的桌宠"，
 * 真正的待办内容仍由 {@link PsychDeskPet} / {@link CounselorDeskPet} 提供。
 *
 * ⚠️ 为什么不在那两个组件里各自监听：那会把同一段
 *    "监听广播 → 重读设置 → 重新落位"写两遍，将来改一处忘一处。
 *    包一层之后，三端桌宠的"跟随设置"只有这一份实现。
 *
 * ⚠️ 也不能直接复用学生端 `DeskPet.vue`：那个点名了 `posKey: 'xinyu_pet_pos'`
 *    且带聊天框，老师端拖过去的位置会和学生端串在一起。
 */
import { onBeforeUnmount, onMounted } from 'vue'
import { useRoute } from 'vue-router'
import PsychDeskPet from '@/components/pet/PsychDeskPet.vue'
import CounselorDeskPet from '@/components/pet/CounselorDeskPet.vue'

const route = useRoute()

/**
 * 设置页广播的事件名与学生端一致（`xinyu:pet-scale`）。
 * 监听方只读设置、不动 localStorage 位置，所以多个桌宠同时挂载也不会互相踩。
 */
function onScaleChanged() {
  // 子组件内部用的是各自的 usePetBody 实例，这里靠事件转发让它们重读设置。
  // 用自定义事件而不是 provide/inject：桌宠挂在布局最外层，与设置页没有共同的父级状态。
  window.dispatchEvent(new CustomEvent('xinyu:pet-refresh'))
}

onMounted(() => window.addEventListener('xinyu:pet-scale', onScaleChanged))
onBeforeUnmount(() => window.removeEventListener('xinyu:pet-scale', onScaleChanged))
</script>

<template>
  <CounselorDeskPet v-if="route.meta?.role === 'counselor'" />
  <PsychDeskPet v-else />
</template>