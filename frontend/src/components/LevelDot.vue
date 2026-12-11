<script setup lang="ts">
// 状态的色点（ui.md 2.1、3）：8px，实心或空心圆。知识库的掌握程度和技能页的状态共用。
// 色点只是辅助，旁边总是配文字，所以对读屏隐藏
import { computed } from 'vue'
import type { LevelDotStyle } from '@/utils/labels'

const props = defineProps<{ dot: LevelDotStyle }>()

const style = computed(() =>
  props.dot.fill ? { background: props.dot.fill } : { boxShadow: `inset 0 0 0 1.5px ${props.dot.ring}` },
)
</script>

<template>
  <span class="dot" :style="style" aria-hidden="true"></span>
</template>

<style scoped>
.dot {
  flex: none;
  display: inline-block;
  width: 8px;
  height: 8px;
  border-radius: 50%;
}
</style>
