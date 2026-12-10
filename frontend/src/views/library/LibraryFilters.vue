<script setup lang="ts">
// 列表上方的筛选（ui.md 5.9）：左边是掌握程度的筛选按钮，带色点和数量；右边是技能（#140）和类型下拉框。
// 几种筛选同时生效。数量由后端按技能和类型筛选算好，切换时跟着变
import { computed } from 'vue'
import type { Mastery, SkillValue } from '@/api/knowledgePoints'
import type { SkillGraph } from '@/api/skills'
import type { KnowledgePointType } from '@/api/types'
import { masteryLabels, masteryOrder, typeLabels } from '@/utils/labels'
import MasteryDot from './MasteryDot.vue'
import { extraSkillOptions, skillGroups, UNCLASSIFIED } from './skillOptions'

const props = defineProps<{ counts: Record<Mastery, number> | null; graph: SkillGraph | null }>()
const mastery = defineModel<Mastery | null>('mastery', { required: true })
const type = defineModel<KnowledgePointType | null>('type', { required: true })
const skill = defineModel<SkillValue | null>('skill', { required: true })

const allCount = computed(() =>
  props.counts ? masteryOrder.reduce((sum, m) => sum + props.counts![m], 0) : null,
)

const typeOptions = Object.entries(typeLabels) as [KnowledgePointType, string][]

// el-select 不能用 null 作为选项的值，“全部类型”用空字符串表示
const typeValue = computed({
  get: () => type.value ?? '',
  set: (value: KnowledgePointType | '') => (type.value = value === '' ? null : value),
})

const skillOptionGroups = computed(() => (props.graph ? skillGroups(props.graph) : []))
const skillValue = computed({
  get: () => skill.value ?? '',
  set: (value: SkillValue) => (skill.value = value === '' ? null : value),
})
</script>

<template>
  <div class="filters">
    <div class="chips" role="group" aria-label="按掌握程度筛选">
      <button type="button" class="chip" :class="{ on: mastery === null }" :aria-pressed="mastery === null" @click="mastery = null">
        <span class="all-dot" aria-hidden="true"></span>全部<span class="n">{{ allCount ?? '' }}</span>
      </button>
      <button
        v-for="m in masteryOrder"
        :key="m"
        type="button"
        class="chip"
        :class="{ on: mastery === m }"
        :aria-pressed="mastery === m"
        @click="mastery = m"
      >
        <MasteryDot :mastery="m" />{{ masteryLabels[m] }}<span class="n">{{ counts?.[m] ?? '' }}</span>
      </button>
    </div>
    <div class="selects">
      <el-select
        v-model="skillValue"
        class="filter-select skill-select"
        :class="{ on: skill !== null }"
        placeholder="全部技能"
        aria-label="按技能筛选"
      >
        <el-option value="" label="全部技能" />
        <el-option-group v-for="group in skillOptionGroups" :key="group.label" :label="group.label">
          <el-option v-for="o in group.options" :key="o.value" :value="o.value" :label="o.label" />
        </el-option-group>
        <el-option v-for="o in extraSkillOptions" :key="o.value" :value="o.value" :label="o.label" />
        <el-option :value="UNCLASSIFIED" label="还没分" />
      </el-select>
      <!-- 值为空字符串时 el-select 当作没有选择，显示占位文字，所以占位文字也写“全部类型” -->
      <el-select
        v-model="typeValue"
        class="filter-select"
        :class="{ on: type !== null }"
        placeholder="全部类型"
        aria-label="按类型筛选"
      >
        <el-option value="" label="全部类型" />
        <el-option v-for="[value, label] in typeOptions" :key="value" :value="value" :label="label" />
      </el-select>
    </div>
  </div>
</template>

<style scoped>
.filters {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
}

.chips {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

/* 筛选按钮：胶囊形，高 40；选中时描边和底色变为主色系（ui.md 3） */
.chip {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  min-height: 40px;
  padding: 0 14px;
  border: 1px solid var(--wg-border);
  border-radius: 999px;
  background: var(--wg-bg);
  color: var(--wg-text);
  font: inherit;
  font-size: 14px;
  cursor: pointer;
}

.chip:hover {
  border-color: var(--wg-border-strong);
}

.chip.on {
  border-color: var(--wg-primary-line);
  background: var(--wg-primary-soft);
  font-weight: 700;
}

.n {
  color: var(--wg-text-muted);
  font-weight: 400;
}

.all-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  box-shadow: inset 0 0 0 1.5px var(--wg-text);
}

.selects {
  display: flex;
  gap: 8px;
}

.filter-select {
  width: 140px;
}

/* 技能名比类型长（如“计算机网络”“微服务”） */
.skill-select {
  width: 150px;
}

.filter-select :deep(.el-select__wrapper) {
  min-height: 40px;
  border-radius: 999px;
  font-size: 14px;
}

/* “全部技能”“全部类型”是占位文字，但它是一个正常的选项，不用浅灰色 */
.filter-select :deep(.el-select__placeholder) {
  color: var(--wg-text);
}

/* 技能或类型筛选生效时：主色描边和浅底（ui.md 5.9） */
.filter-select.on :deep(.el-select__wrapper) {
  background: var(--wg-primary-soft);
  box-shadow: 0 0 0 1px var(--wg-primary-line) inset;
}
</style>
