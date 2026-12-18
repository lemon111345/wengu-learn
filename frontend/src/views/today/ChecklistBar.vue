<script setup lang="ts">
// 今天页的必会清单入口（ui.md 5.2，#196），在原来“从一个问题开始”的位置。还有核心题没加入时才显示，由今天页判断
import type { Checklist } from '@/api/skills'
import AdoptEntry from '@/views/skills/AdoptEntry.vue'

defineProps<{ checklist: Checklist }>()
</script>

<template>
  <section class="checklist">
    <h2>必会清单</h2>
    <p class="text">
      {{ checklist.coveredCount }} 个必会技能的核心题共 {{ checklist.core.progress.total }} 道，还有
      {{ checklist.core.notAdded }} 道没加入
    </p>
    <AdoptEntry :skill="null" :not-added="checklist.core.notAdded" label="加入必会清单" from="today" />
  </section>
</template>

<style scoped>
.checklist {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px 14px;
  padding: 8px 8px 8px 20px;
  border: 1px solid var(--wg-border);
  border-radius: var(--wg-radius-panel);
}

h2 {
  font-size: 15px;
  white-space: nowrap;
}

.text {
  flex: 1 1 240px;
  color: var(--wg-text-muted);
  font-size: 14px;
}
</style>
