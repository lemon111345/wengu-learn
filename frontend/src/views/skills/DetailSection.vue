<script setup lang="ts">
// 技能详情的一节（ui.md 5.14，决策 056、061）：一个主题，或者没分主题的、项目经历和其他的全部题目。
// 先列官方题，再列你自己的题。哪道算官方题、哪道算你自己的，后端已经分好，这里只显示
import type { SkillSection } from '@/api/skills'
import LevelDot from '@/components/LevelDot.vue'
import { depthLabels, skillStatusDots, skillStatusLabels, typeLabels } from '@/utils/labels'
import { isEmpty, progressText } from './format'

defineProps<{ section: SkillSection }>()

/** 在知识库里打开这道题 */
const libraryLink = (id: number) => ({ path: '/library', query: { kp: id } })
</script>

<template>
  <section class="section">
    <div v-if="section.name" class="section-head">
      <h2>{{ section.name }}</h2>
      <!-- 只数你放在这一节的题，没加入的官方题不算 -->
      <span v-if="!isEmpty(section.progress)" class="muted">{{
        progressText(section.progress, (n) => `${n} 道`)
      }}</span>
      <p v-if="section.description" class="muted section-description">{{ section.description }}</p>
    </div>
    <p v-if="section.templates.length === 0 && section.items.length === 0" class="muted">还没有</p>

    <!-- 官方题：行首是深度，追问、深挖缩进一级；标题用官方的，状态看你对应的那道 -->
    <ul v-if="section.templates.length > 0" class="items">
      <li v-for="t in section.templates" :key="t.slug" :class="{ indent: t.depth !== 'MAIN' }">
        <RouterLink v-if="t.kp" :to="libraryLink(t.kp.id)" class="item">
          <span class="tag-cell"><span class="tag">{{ depthLabels[t.depth] }}</span></span>
          <span class="title">{{ t.title }}</span>
          <span class="status"><LevelDot :dot="skillStatusDots[t.kp.status]" />{{ skillStatusLabels[t.kp.status] }}</span>
        </RouterLink>
        <!-- 没加入的在知识库里没有，不能点 -->
        <div v-else class="item">
          <span class="tag-cell"><span class="tag">{{ depthLabels[t.depth] }}</span></span>
          <span class="title">{{ t.title }}</span>
          <span class="status"><LevelDot :dot="skillStatusDots.NEW" />没加入</span>
        </div>
      </li>
    </ul>

    <p v-if="section.templates.length > 0 && section.items.length > 0" class="muted">你自己的</p>
    <ul v-if="section.items.length > 0" class="items">
      <li v-for="item in section.items" :key="item.id">
        <RouterLink :to="libraryLink(item.id)" class="item">
          <span class="tag-cell"><span class="tag">{{ typeLabels[item.type] }}</span></span>
          <span class="title">{{ item.title }}</span>
          <span class="status"><LevelDot :dot="skillStatusDots[item.status]" />{{ skillStatusLabels[item.status] }}</span>
        </RouterLink>
      </li>
    </ul>
  </section>
</template>

<style scoped>
.section {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.section-head {
  display: flex;
  align-items: baseline;
  flex-wrap: wrap;
  gap: 0 12px;
}

h2 {
  font-family: var(--wg-font-serif);
  font-size: 15px;
}

.muted {
  color: var(--wg-text-muted);
  font-size: 13px;
}

.section-description {
  flex-basis: 100%;
}

.items {
  margin: 0;
  padding: 0;
  border: 1px solid var(--wg-border);
  border-radius: var(--wg-radius-card);
  list-style: none;
  overflow: hidden;
}

.items li + li {
  border-top: 1px solid var(--wg-tag-bg);
}

.item {
  display: flex;
  align-items: center;
  gap: 12px;
  min-height: 48px;
  padding: 8px 16px;
  color: var(--wg-text);
}

/* 追问、深挖缩进一级（16px），最多一级 */
.indent .item {
  padding-left: 32px;
}

/* 只有链接有悬停底色，没加入的不能点 */
a.item:hover {
  background: var(--wg-surface);
  color: var(--wg-text);
}

/* 标签宽度不一，固定一列，标题才能对齐 */
.tag-cell {
  flex: none;
  width: 80px;
}

.tag {
  padding: 3px 10px;
  border-radius: 999px;
  background: var(--wg-tag-bg);
  color: var(--wg-text-muted);
  font-size: 13px;
  white-space: nowrap;
}

.title {
  flex: 1;
  min-width: 0;
}

.status {
  flex: none;
  display: inline-flex;
  align-items: center;
  gap: 8px;
  width: 60px;
  color: var(--wg-text-muted);
  font-size: 13px;
}
</style>
