<script setup lang="ts">
// 技能列表的一行（ui.md 5.14）：技能名、领域、技能条、数量，整行可点进详情。
// 有官方题的技能，技能条和数量都看核心题；没有的看你自己的题（决策 061 第 7 节）。
// 默认插槽放在链接外面的右侧，给不考虑的技能放“恢复”按钮：按钮不能嵌在链接里
import type { SkillRow } from '@/api/skills'
import { coreText, progressText } from './format'
import SkillBar from './SkillBar.vue'

defineProps<{ row: SkillRow }>()
</script>

<template>
  <li class="row">
    <RouterLink :to="`/skills/${row.slug}`" class="link">
      <span class="name">{{ row.name }}</span>
      <span class="domain">{{ row.domain }}</span>
      <SkillBar class="bar" :progress="row.core?.progress ?? row.progress" />
      <span class="counts">{{
        row.core ? coreText(row.core) : progressText(row.progress, (n) => `你的 ${n} 个`)
      }}</span>
    </RouterLink>
    <slot />
  </li>
</template>

<style scoped>
.row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.link {
  flex: 1;
  min-width: 0;
  display: grid;
  grid-template-columns: minmax(0, 116px) 68px 200px minmax(0, 1fr);
  align-items: center;
  gap: 4px 12px;
  min-height: 48px;
  padding: 8px 12px;
  border-radius: var(--wg-radius-control);
  color: var(--wg-text);
}

.link:hover {
  background: var(--wg-surface);
  color: var(--wg-text);
}

.name {
  font-size: 15px;
}

.domain,
.counts {
  color: var(--wg-text-muted);
  font-size: 13px;
}

/* 只在“·”处换行，不把“没学”这样的词拆开 */
.counts {
  word-break: keep-all;
}

/* 窄屏：技能条换到技能名下面一行，占满宽度（ui.md 5.14） */
@media (max-width: 760px) {
  .link {
    grid-template-columns: auto minmax(0, 1fr);
  }

  .bar,
  .counts {
    grid-column: 1 / -1;
  }
}
</style>
