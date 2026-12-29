<script setup>
/**
 * 单个选项。
 *
 * 键盘可达是硬要求：心理测评里用户可能连续作答 60+ 题，
 * 只支持鼠标点击会非常累。Enter/Space 触发选择，配合 QuestionCard 的数字键快捷选择。
 */

const props = defineProps({
  /** 左侧标记：字母 A/B/C/D，也可以是分值 */
  marker: { type: String, default: '' },
  text: { type: String, required: true },
  selected: { type: Boolean, default: false },
  disabled: { type: Boolean, default: false },
})

const emit = defineEmits(['select'])

function onActivate() {
  if (props.disabled) return
  emit('select')
}
</script>

<template>
  <div
    class="option"
    :class="{ 'option--selected': selected, 'option--disabled': disabled }"
    role="radio"
    :aria-checked="selected"
    :tabindex="disabled ? -1 : 0"
    @click="onActivate"
    @keydown.enter.prevent="onActivate"
    @keydown.space.prevent="onActivate"
  >
    <span class="option__marker">{{ marker }}</span>
    <span class="option__text">{{ text }}</span>
    <el-icon v-if="selected" class="option__check" :size="16"><Select /></el-icon>
  </div>
</template>

<style scoped>
.option {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 14px 18px;
  border: 1.5px solid var(--xy-border);
  border-radius: var(--xy-radius);
  background: var(--xy-surface);
  cursor: pointer;
  transition:
    border-color 0.18s ease,
    background-color 0.18s ease,
    transform 0.12s ease;
  outline: none;
}

.option:hover:not(.option--disabled) {
  border-color: var(--xy-primary-light);
  background: var(--xy-primary-lighter);
}

/* 焦点环用 outline 而不是 box-shadow：box-shadow 会被相邻选项的边框盖住 */
.option:focus-visible {
  outline: 2px solid var(--xy-primary);
  outline-offset: 2px;
}

.option:active:not(.option--disabled) {
  transform: scale(0.995);
}

.option--selected {
  border-color: var(--xy-primary);
  background: var(--xy-primary-lighter);
}

.option--disabled {
  cursor: not-allowed;
  opacity: 0.6;
}

.option__marker {
  flex: none;
  width: 26px;
  height: 26px;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 50%;
  font-size: 12px;
  font-weight: 600;
  color: var(--xy-text-muted);
  background: var(--xy-bg-deep);
  transition:
    background-color 0.18s ease,
    color 0.18s ease;
}

.option--selected .option__marker {
  background: var(--xy-primary);
  color: #fff;
}

.option__text {
  flex: 1;
  font-size: 14px;
  color: var(--xy-text-regular);
  line-height: 1.5;
}

.option--selected .option__text {
  color: var(--xy-primary-dark);
  font-weight: 500;
}

.option__check {
  flex: none;
  color: var(--xy-primary);
}
</style>
