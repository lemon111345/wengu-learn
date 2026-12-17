<script setup lang="ts" generic="T extends string">
// 列表里的一道官方题，右侧选怎么处理（ui.md 5.14）：加入核心题、官方题有更新两页共用。
// 深度、官方标题、分段控件在上面，中间的说明由各自的页面写进插槽，最下面是“对照要点”，默认收起
import { ref } from 'vue'
import type { OfficialTemplate } from '@/api/templateAdoptions'
import { depthLabels } from '@/utils/labels'

defineProps<{
  template: OfficialTemplate
  /** 写在标题前面的技能名；同一页只有一个技能时为 null */
  skillName: string | null
  options: { value: T; label: string }[]
  /** 现在选的 */
  decision: T
  readonly: boolean
  /** 变淡：这道不处理。控件不变淡，方便改回来 */
  off: boolean
  /** 你的要点，用来和官方的对照；没有对应的题时为 null */
  own: string | null
}>()

const emit = defineEmits<{ change: [decision: T] }>()

const open = ref(false)

/** 要点一行一条，去掉开头的“- ” */
const lines = (summary: string) =>
  summary
    .split('\n')
    .map((line) => line.trim().replace(/^-\s*/, ''))
    .filter((line) => line.length > 0)

/** 你的要点也是一行一条时，和官方的一样按列表显示，左右好对照 */
const isList = (summary: string) =>
  summary
    .split('\n')
    .filter((line) => line.trim().length > 0)
    .every((line) => line.startsWith('- '))
</script>

<template>
  <li class="item" :class="{ off }">
    <div class="head">
      <span class="tag">{{ depthLabels[template.depth] }}</span>
      <span class="title"><span v-if="skillName" class="skill">{{ skillName }} · </span>{{ template.title }}</span>
      <div class="segmented" role="radiogroup" :aria-label="`${template.title}：怎么处理`">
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
      <slot />
      <button type="button" class="toggle" :aria-expanded="open" @click="open = !open">
        <span class="arrow" :class="{ open }" aria-hidden="true">›</span>对照要点
      </button>
      <div v-if="open" class="compare">
        <section>
          <h3>官方要点</h3>
          <ul>
            <li v-for="(line, i) in lines(template.summary)" :key="i">{{ line }}</li>
          </ul>
          <p class="sources">
            出处：<template v-for="(s, i) in template.sources" :key="i"
              ><template v-if="i > 0">；</template
              ><a v-if="s.url" :href="s.url" target="_blank" rel="noopener noreferrer">{{ s.name }}</a
              ><template v-else>{{ s.name }}</template></template
            >
          </p>
        </section>
        <section v-if="own !== null">
          <h3>你的要点</h3>
          <ul v-if="isList(own)">
            <li v-for="(line, i) in lines(own)" :key="i">{{ line }}</li>
          </ul>
          <p v-else class="own">{{ own }}</p>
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
