<script setup lang="ts">
// 加入官方题时的一道（ui.md 5.14“加入核心题”，决策 061 第 6 节）：你那道最接近的题、它没点到的要点。
// 标题、选怎么处理、对照要点在 DecisionRow 里
import { computed } from 'vue'
import type { AdoptionDecision, AdoptionItem } from '@/api/templateAdoptions'
import DecisionRow from './DecisionRow.vue'

const props = defineProps<{
  item: AdoptionItem
  /** 在“已经有了”一组：AI 判断是同一道 */
  matched: boolean
  /** 现在选的处理方式 */
  decision: AdoptionDecision
  /** 整份必会清单时写上属于哪个技能；单个技能时为 null */
  skillName: string | null
  /** 确认过了，只能看 */
  readonly: boolean
  /** 和另一道关联到了你的同一道题 */
  conflict: boolean
}>()

const emit = defineEmits<{ change: [decision: AdoptionDecision] }>()

/** 没有接近的题时不能关联 */
const options = computed(() => {
  const all: { value: AdoptionDecision; label: string }[] = [
    { value: 'LINKED', label: '关联上' },
    { value: 'ADDED', label: '加入' },
    { value: 'SKIPPED', label: '跳过' },
  ]
  return props.item.existing ? all : all.filter((o) => o.value !== 'LINKED')
})
</script>

<template>
  <DecisionRow
    :template="item.template"
    :skill-name="skillName"
    :options="options"
    :decision="decision"
    :readonly="readonly"
    :off="decision === 'SKIPPED'"
    :own="item.existing?.summary ?? null"
    @change="(d: AdoptionDecision) => emit('change', d)"
  >
    <p v-if="item.existing" class="match">{{ matched ? '对上你的' : '最接近的' }}：{{ item.existing.title }}</p>
    <p v-else class="match">你的题里没有接近的</p>
    <p v-if="conflict" class="conflict">另一道官方题也关联到了这道，一道题只能对应一道官方题</p>
    <div v-if="item.existing && item.missing.length > 0" class="missing">
      <span>没点到 {{ item.missing.length }} 条：</span>
      <ul>
        <li v-for="(m, i) in item.missing" :key="i">{{ m }}</li>
      </ul>
    </div>
  </DecisionRow>
</template>

<style scoped>
.conflict {
  color: var(--wg-warn);
}

.missing ul {
  margin: 2px 0 0;
  padding-left: 1.4em;
}
</style>
