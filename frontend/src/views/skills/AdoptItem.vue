<script setup lang="ts">
// 加入官方题时的一道（ui.md 5.14“加入核心题”，决策 061 第 6 节）：官方标题、你那道最接近的题、
// 它没点到的要点，右上角选怎么处理。完整要点默认收起，拿不准时再展开对照
import { computed, ref } from 'vue'
import type { AdoptionDecision, AdoptionItem } from '@/api/templateAdoptions'
import { depthLabels } from '@/utils/labels'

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

const open = ref(false)

/** 要点一行一条，去掉开头的“- ” */
const lines = (summary: string) =>
  summary
    .split('\n')
    .map((line) => line.trim().replace(/^-\s*/, ''))
    .filter((line) => line.length > 0)
</script>

<template>
  <li class="item" :class="{ off: decision === 'SKIPPED' }">
    <div class="head">
      <span class="tag">{{ depthLabels[item.template.depth] }}</span>
      <span class="title"
        ><span v-if="skillName" class="skill">{{ skillName }} · </span>{{ item.template.title }}</span
      >
      <div class="segmented" role="radiogroup" :aria-label="`${item.template.title}：怎么处理`">
        <button
          v-for="o in options"
          :key="o.value"
          type="button"
          role="radio"
          class="segment"
          :class="{ active: decision === o.value }"
          :aria-checked="decision === o.value"
          :disabled="readonly"
          @click="emit('change', o.value)"
        >
          {{ o.label }}
        </button>
      </div>
    </div>

    <div class="body">
      <p v-if="item.existing" class="match">
        {{ matched ? '对上你的' : '最接近的' }}：{{ item.existing.title }}
      </p>
      <p v-else class="match">你的题里没有接近的</p>
      <p v-if="conflict" class="conflict">另一道官方题也关联到了这道，一道题只能对应一道官方题</p>
      <div v-if="item.existing && item.missing.length > 0" class="missing">
        <span>没点到 {{ item.missing.length }} 条：</span>
        <ul>
          <li v-for="(m, i) in item.missing" :key="i">{{ m }}</li>
        </ul>
      </div>

      <button type="button" class="toggle" :aria-expanded="open" @click="open = !open">
        <span class="arrow" :class="{ open }" aria-hidden="true">›</span>对照要点
      </button>
      <div v-if="open" class="compare">
        <section>
          <h3>官方要点</h3>
          <ul>
            <li v-for="(line, i) in lines(item.template.summary)" :key="i">{{ line }}</li>
          </ul>
          <p class="sources">
            出处：<template v-for="(s, i) in item.template.sources" :key="i"
              ><template v-if="i > 0">；</template
              ><a v-if="s.url" :href="s.url" target="_blank" rel="noopener noreferrer">{{ s.name }}</a
              ><template v-else>{{ s.name }}</template></template
            >
          </p>
        </section>
        <section v-if="item.existing">
          <h3>你的要点</h3>
          <p class="own">{{ item.existing.summary }}</p>
        </section>
      </div>
    </div>
  </li>
</template>

<style scoped>
.item {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 18px 0;
  border-bottom: 1px solid var(--wg-border);
}

.item:last-child {
  border-bottom: none;
}

/* 跳过的变淡，控件不变淡，方便改回来 */
.item.off .title,
.item.off .tag,
.item.off .body {
  opacity: 0.45;
}

.head {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px 12px;
}

.tag {
  flex: none;
  padding: 2px 9px;
  border-radius: 999px;
  background: var(--wg-tag-bg);
  color: var(--wg-text-muted);
  font-size: 13px;
}

.title {
  flex: 1;
  min-width: 12em;
  font-size: 16px;
  font-weight: 700;
}

.skill {
  color: var(--wg-text-muted);
  font-weight: 400;
}

/* 分段控件（ui.md 第 3 节），比页面顶栏的小一号 */
.segmented {
  flex: none;
  display: flex;
  gap: 2px;
  padding: 3px;
  border-radius: var(--wg-radius-control);
  background: var(--wg-tag-bg);
}

.segment {
  min-height: 30px;
  padding: 0 12px;
  border: none;
  border-radius: var(--wg-radius-segment);
  background: none;
  color: var(--wg-text-muted);
  font: inherit;
  font-size: 13px;
  cursor: pointer;
}

.segment.active {
  background: var(--wg-bg);
  color: var(--wg-text);
  font-weight: 700;
}

.segment:disabled {
  cursor: default;
}

/* 内容和标题对齐：深度标签宽约 3em */
.body {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 4px;
  padding-left: 60px;
  color: var(--wg-text-muted);
  font-size: 14px;
}

.conflict {
  color: var(--wg-warn);
}

.missing ul,
.compare ul {
  margin: 2px 0 0;
  padding-left: 1.4em;
}

.toggle {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: 32px;
  padding: 0;
  border: none;
  background: none;
  color: var(--wg-primary);
  font: inherit;
  font-size: 13px;
  cursor: pointer;
}

.arrow {
  width: 8px;
  transition: transform 0.15s;
}

.arrow.open {
  transform: rotate(90deg);
}

/* 左右两栏对照，窄了上下排 */
.compare {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(240px, 1fr));
  gap: 12px 24px;
  align-self: stretch;
  padding: 14px 16px;
  border-radius: var(--wg-radius-card);
  background: var(--wg-surface);
  color: var(--wg-text);
  line-height: 1.7;
}

h3 {
  margin-bottom: 4px;
  color: var(--wg-text-muted);
  font-size: 13px;
  font-weight: 400;
}

.own {
  white-space: pre-line;
}

.sources {
  margin-top: 6px;
  color: var(--wg-text-muted);
  font-size: 13px;
}

@media (max-width: 760px) {
  .body {
    padding-left: 0;
  }
}
</style>
