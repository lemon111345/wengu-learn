<script setup lang="ts">
// 技能页 /skills（ui.md 5.14，#141，决策 059、060）：看全貌，每块技能学到了什么程度。不是选题入口。
// 宽的窗口默认显示技能图，可以切到列表；窄的只有列表。这里只管取数据和切换，怎么画在 SkillMap、SkillList 里
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ApiError } from '@/api/http'
import {
  fetchSkillMap,
  fetchSkillOverview,
  type SkillMap as SkillMapData,
  type SkillOverview,
} from '@/api/skills'
import PageHeader from '@/components/PageHeader.vue'
import SkillClassificationNotice from '@/components/SkillClassificationNotice.vue'
import SkillList from './SkillList.vue'
import SkillMap from './SkillMap.vue'

type ViewMode = 'map' | 'list'

const viewOptions: { value: ViewMode; label: string }[] = [
  { value: 'map', label: '图' },
  { value: 'list', label: '列表' },
]

const route = useRoute()
const router = useRouter()

// ---- 显示图还是列表 ----

/** 内容区窄于这个宽度就放不下图（10 列，每列至少 88） */
const MIN_MAP_WIDTH = 880

const VIEW_KEY = 'wengu.skills.view'

/** 用户选的，记在浏览器里 */
const chosen = ref<ViewMode>(localStorage.getItem(VIEW_KEY) === 'list' ? 'list' : 'map')

function choose(value: ViewMode) {
  chosen.value = value
  localStorage.setItem(VIEW_KEY, value)
}

/** 内容区的宽度，量出来之前是 0 */
const body = ref<HTMLElement | null>(null)
const width = ref(0)
const observer = new ResizeObserver(([entry]) => {
  // 页面暂时不可见时量到的是 0，保留原来的，免得整页重建
  width.value = entry?.contentRect.width || width.value
})

onMounted(() => {
  if (body.value) {
    width.value = body.value.clientWidth
    observer.observe(body.value)
  }
})
onBeforeUnmount(() => observer.disconnect())

const wide = computed(() => width.value >= MIN_MAP_WIDTH)

/** 宽度量出来之前不知道该显示哪个，为 null，也先不取数据 */
const view = computed<ViewMode | null>(() => {
  if (width.value === 0) {
    return null
  }
  return wide.value ? chosen.value : 'list'
})

// ---- 数据：看哪个取哪个，切换时重新取 ----

const map = ref<SkillMapData | null>(null)
const overview = ref<SkillOverview | null>(null)
const loadError = ref<string | null>(null)

const graphName = computed(() => (view.value === 'map' ? map.value : overview.value)?.graphName)
const loaded = computed(() => (view.value === 'map' ? map.value : overview.value) !== null)

async function load() {
  const current = view.value
  if (!current) {
    return
  }
  try {
    if (current === 'map') {
      map.value = await fetchSkillMap()
    } else {
      overview.value = await fetchSkillOverview()
    }
    loadError.value = null
  } catch (e) {
    loadError.value = e instanceof ApiError ? e.message : '技能没有加载出来，请重试'
  }
}

watch(view, load)

// ---- 图上选中的技能：写在网址里，从技能详情返回时还在原来的位置 ----

const selected = computed(() => {
  const slug = route.query.skill
  return typeof slug === 'string' && map.value?.nodes.some((n) => n.slug === slug) ? slug : null
})

function select(slug: string | null) {
  void router.replace({ query: slug ? { skill: slug } : {} })
}
</script>

<template>
  <PageHeader title="技能">
    <span v-if="graphName" class="graph-name">{{ graphName }}</span>
    <div v-if="wide" class="segmented" role="radiogroup" aria-label="显示方式">
      <button
        v-for="option in viewOptions"
        :key="option.value"
        type="button"
        role="radio"
        class="segment"
        :class="{ active: chosen === option.value }"
        :aria-checked="chosen === option.value"
        @click="choose(option.value)"
      >
        {{ option.label }}
      </button>
    </div>
  </PageHeader>
  <div class="wg-page-body">
    <div ref="body" class="body">
      <SkillClassificationNotice @done="load" />
      <section v-if="loadError && !loaded" class="load-error" role="alert">
        <p>{{ loadError }}</p>
        <el-button @click="load">重试</el-button>
      </section>
      <el-skeleton v-else-if="!loaded" :rows="8" animated aria-busy="true" />
      <SkillMap
        v-else-if="view === 'map' && map"
        :map="map"
        :width="width"
        :selected="selected"
        @select="select"
      />
      <SkillList v-else-if="overview" :overview="overview" @changed="load" />
    </div>
  </div>
</template>

<style scoped>
.graph-name {
  align-self: center;
  color: var(--wg-text-muted);
  font-size: 14px;
}

/* 分段控件（ui.md 第 3 节）：底色 tag-bg，选中项白底加粗 */
.segmented {
  display: flex;
  gap: 4px;
  margin-left: 10px;
  padding: 4px;
  border-radius: var(--wg-radius-control);
  background: var(--wg-tag-bg);
}

.segment {
  min-height: 36px;
  padding: 0 16px;
  border: none;
  border-radius: var(--wg-radius-segment);
  background: none;
  color: var(--wg-text-muted);
  font: inherit;
  font-size: 14px;
  cursor: pointer;
}

.segment.active {
  background: var(--wg-bg);
  color: var(--wg-text);
  font-weight: 700;
}

.body {
  display: flex;
  flex-direction: column;
  gap: 20px;
}

.load-error {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px 20px;
  padding: 24px;
  border: 1px solid var(--wg-border);
  border-radius: var(--wg-radius-panel);
}
</style>
