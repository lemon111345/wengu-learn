<script setup lang="ts">
// 技能页右侧的“怎么看”（ui.md 5.14）：五种状态各是什么意思，以及和知识库的“牢固”为什么可能不一样
import LevelDot from '@/components/LevelDot.vue'
import type { SkillStatus } from '@/api/skills'
import { skillStatusDots, skillStatusLabels, skillStatusOrder } from '@/utils/labels'

const meanings: Partial<Record<SkillStatus, string>> = {
  SOLID: '三周不复习也大概率答得出',
  KNOWN: '你标了“我会了”的，不再复习；空心，因为没经过复习验证',
  LEARNED: '现在答得出，还不牢',
  DIMMED: '太久没复习，可能忘了，已经在今天的复习里（暂停的除外）',
}
</script>

<template>
  <section class="guide">
    <h2>怎么看</h2>
    <ul>
      <li v-for="s in skillStatusOrder" :key="s">
        <LevelDot class="dot" :dot="skillStatusDots[s]" />
        <span>
          <strong>{{ skillStatusLabels[s] }}</strong><template v-if="meanings[s]">：{{ meanings[s] }}</template>
        </span>
      </li>
    </ul>
    <p>
      除了自己标的“已会”，只有复习时答得怎么样会改变这里，不能手动点亮。知识库里的“牢固”只看记得多牢，这里还看多久没复习，所以知识库里牢固的题，这里可能已经变暗。
    </p>
  </section>
</template>

<style scoped>
.guide {
  display: flex;
  flex-direction: column;
  gap: 14px;
  padding: 24px;
  border: 1px solid var(--wg-border);
  border-radius: var(--wg-radius-panel);
}

h2 {
  font-size: 16px;
}

ul {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin: 0;
  padding: 0;
  list-style: none;
}

li {
  display: flex;
  gap: 10px;
  font-size: 14px;
}

/* 说明可能折成两行，色点对齐第一行 */
.dot {
  margin-top: 8px;
}

p {
  color: var(--wg-text-muted);
  font-size: 13px;
}
</style>
