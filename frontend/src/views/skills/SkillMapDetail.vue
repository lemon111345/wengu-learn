<script setup lang="ts">
// 技能图下方展开的一个技能（ui.md 5.14，决策 060）：每个主题学到哪了、和别的技能哪里相通。
// 主题的状态和相通的地方来自技能图的接口；每道题一个小点，另外取技能详情
import { computed, ref, watch } from 'vue'
import { ApiError } from '@/api/http'
import {
  fetchSkillDetail,
  type MapLink,
  type MapNode,
  type SkillDetail,
  type SkillItem,
  type SkillSection,
} from '@/api/skills'
import LevelDot from '@/components/LevelDot.vue'
import { skillStatusDots, skillStatusLabels, topicStateLabels } from '@/utils/labels'
import { learnedCount, nodeSummary } from './format'

const props = defineProps<{
  node: MapNode
  /** 和这个技能相通的 */
  links: MapLink[]
}>()

const emit = defineEmits<{
  /** 点了相通的技能 */
  select: [slug: string]
}>()

const detail = ref<SkillDetail | null>(null)
const loadError = ref<string | null>(null)

async function load() {
  const slug = props.node.slug
  try {
    const result = await fetchSkillDetail(slug)
    if (slug === props.node.slug) {
      detail.value = result
      loadError.value = null
    }
  } catch (e) {
    if (slug === props.node.slug) {
      loadError.value = e instanceof ApiError ? e.message : '题目没有加载出来，请重试'
    }
  }
}

// 换技能、图的数据重新取过，都要重新取题目。换技能时先清掉，免得显示上一个技能的
watch(
  () => props.node,
  (node, before) => {
    if (node.slug !== before?.slug) {
      detail.value = null
      loadError.value = null
    }
    void load()
  },
  { immediate: true },
)

/** 这个主题的状态和数量，如“学了一部分 4/13”。没分主题的一节不在图上，没有状态 */
function stateText(section: SkillSection): string {
  const { progress } = section
  if (progress.total === 0) {
    return progress.counts.RECORD_ONLY > 0 ? `只收录 ${progress.counts.RECORD_ONLY}` : topicStateLabels.EMPTY
  }
  const count = `${learnedCount(progress)}/${progress.total}`
  const state = props.node.topics.find((t) => t.slug === section.slug)?.state
  return state ? `${topicStateLabels[state]} ${count}` : count
}

/**
 * 放在这个主题的题，一道一个点，和数量对得上。对应着官方题的列在 templates 里，没加入的官方题不画
 * （技能图不看没加入的，决策 061 第 7 节）；被你改到别处的，画在你放的地方
 */
function placed(section: SkillSection): SkillItem[] {
  const official = section.templates.flatMap((t) => (t.inSection && t.kp ? [t.kp] : []))
  return [...official, ...section.items]
}

/** 这个主题和谁相通：另一头的主题和理由 */
function related(section: SkillSection) {
  return props.links
    .filter((l) => l.from.slug === section.slug || l.to.slug === section.slug)
    .map((l) => ({ other: l.from.slug === section.slug ? l.to : l.from, why: l.why, connected: l.connected }))
}
</script>

<template>
  <section class="detail" :aria-label="node.name">
    <header>
      <h2>{{ node.name }}</h2>
      <span class="muted">{{ nodeSummary(node) }}</span>
      <RouterLink class="all" :to="`/skills/${node.slug}`">看全部题目</RouterLink>
    </header>

    <div v-if="loadError" class="load-error" role="alert">
      <span>{{ loadError }}</span>
      <el-button link type="primary" @click="load">重试</el-button>
    </div>
    <el-skeleton v-else-if="!detail" :rows="3" animated aria-busy="true" />
    <p v-else-if="detail.sections.length === 0" class="muted">这里还没有知识点。</p>
    <div v-else class="sections">
      <div v-for="section in detail.sections" :key="section.slug ?? ''" class="section">
        <h3>
          {{ section.name ?? '全部题目' }}<span class="muted state">{{ stateText(section) }}</span>
        </h3>
        <ul v-if="placed(section).length > 0" class="dots">
          <li v-for="item in placed(section)" :key="item.id" :title="`${item.title}（${skillStatusLabels[item.status]}）`">
            <LevelDot :dot="skillStatusDots[item.status]" />
          </li>
        </ul>
        <p v-for="r in related(section)" :key="r.other.slug" class="related">
          和
          <button type="button" @click="emit('select', r.other.skillSlug)">
            {{ r.other.skillName }} · {{ r.other.name }}
          </button>
          {{ r.connected ? '已连通' : '相通' }}：{{ r.why }}
        </p>
      </div>
    </div>
  </section>
</template>

<style scoped>
.detail {
  display: flex;
  flex-direction: column;
  gap: 20px;
  padding-top: 24px;
  border-top: 1px solid var(--wg-border);
}

header {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 4px 16px;
}

h2 {
  font-size: 18px;
}

.muted {
  color: var(--wg-text-muted);
  font-size: 13px;
}

.all {
  margin-left: auto;
  font-size: 14px;
}

.load-error {
  display: flex;
  align-items: center;
  gap: 12px;
  font-size: 14px;
}

/* 主题有长有短，分三栏往下排，不留大块空白 */
.sections {
  columns: 3;
  column-gap: 44px;
}

.section {
  break-inside: avoid;
  padding-bottom: 20px;
}

h3 {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  font-size: 15px;
  font-weight: 500;
}

.state {
  flex: none;
  font-weight: 400;
}

.dots {
  display: flex;
  flex-wrap: wrap;
  gap: 5px;
  margin: 6px 0 0;
  padding: 0;
  list-style: none;
}

.dots li {
  display: flex;
}

.related {
  margin-top: 6px;
  color: var(--wg-text-muted);
  font-size: 13px;
  line-height: 1.6;
}

.related button {
  padding: 0;
  border: none;
  background: none;
  color: var(--wg-primary);
  font: inherit;
  text-align: left;
  cursor: pointer;
}

.related button:hover {
  color: var(--wg-primary-hover);
}
</style>
