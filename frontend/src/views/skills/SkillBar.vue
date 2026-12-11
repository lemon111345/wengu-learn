<script setup lang="ts">
// 技能条（ui.md 第 3 节）：按状态分段，段宽按数量比例。旁边总有数量文字，所以对读屏隐藏，也不写百分比
import { computed } from 'vue'
import type { SkillProgress } from '@/api/skills'
import { skillStatusOrder } from '@/utils/labels'

const props = withDefaults(defineProps<{ progress: SkillProgress; height?: number }>(), { height: 8 })

const segments = computed(() =>
  skillStatusOrder
    .map((status) => ({ status, count: props.progress.counts[status] }))
    .filter((segment) => segment.count > 0),
)
</script>

<template>
  <div class="bar" :style="{ height: `${height}px` }" aria-hidden="true">
    <span
      v-for="s in segments"
      :key="s.status"
      class="segment"
      :class="s.status.toLowerCase()"
      :style="{ flexGrow: s.count }"
    />
  </div>
</template>

<style scoped>
/* 没有题时是一根空的条 */
.bar {
  display: flex;
  overflow: hidden;
  border-radius: 999px;
  background: var(--wg-tag-bg);
}

/* 几百道里只有一道时也要看得见 */
.segment {
  flex: 1 1 0;
  min-width: 4px;
}

.solid {
  background: var(--wg-level-4);
}

/* 已会：自己标的，没经过复习验证，所以是空心的（决策 055） */
.known {
  background: var(--wg-bg);
  box-shadow: inset 0 0 0 1.5px var(--wg-level-4);
}

.learned {
  background: var(--wg-level-3);
}

.dimmed {
  background: var(--wg-level-2);
}
</style>
