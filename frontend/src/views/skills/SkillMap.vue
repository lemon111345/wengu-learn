<script setup lang="ts">
// 技能图（ui.md 5.14，决策 060）：一个圆一个技能，外圈一段一个主题。平时只画主干，点开一个技能才显示和它相通的。
// 位置、点亮、连通都由后端给出，路径在 mapGeometry 里算
import { computed } from 'vue'
import type { SkillMap, SkillProgress } from '@/api/skills'
import { useShortcut } from '@/shortcuts/useShortcut'
import { isEmpty, learnedCount, nodeSummary } from './format'
import {
  centerOf,
  CLEARANCE,
  emptyCorner,
  linkPath,
  mapSize,
  nameLines,
  RADIUS,
  RING_WIDTH,
  ringParts,
  trunkPath,
} from './mapGeometry'
import SkillMapDetail from './SkillMapDetail.vue'

const props = defineProps<{
  map: SkillMap
  /** 能用的宽度 */
  width: number
  /** 选中的技能，一定在图上 */
  selected: string | null
}>()

const emit = defineEmits<{ select: [slug: string | null] }>()

/** 一行文字的高度 */
const LINE = 15.5

const size = computed(() => mapSize(props.map.nodes, props.width))
const centers = computed(() => new Map(props.map.nodes.map((n) => [n.slug, centerOf(n, size.value)])))

/** 按从上到下、从左到右排，键盘 Tab 的顺序和看到的一致 */
const nodes = computed(() =>
  [...props.map.nodes]
    .sort((a, b) => a.row - b.row || a.column - b.column)
    .map((node) => {
      const center = centers.value.get(node.slug)!
      const lines = nameLines(node.name)
      const count = countText(node.progress)
      const firstLine = center.y - (lines.length * LINE + (count ? 13 : 0)) / 2 + 12
      return {
        node,
        center,
        rings: ringParts(node, center),
        lines: lines.map((text, i) => ({ text, y: firstLine + i * LINE })),
        count: count && { text: count, y: firstLine + lines.length * LINE - 0.5 },
        label: `${node.name}，${nodeSummary(node)}`,
      }
    }),
)

/** 名字下面的数量：学过的 / 全部；都是只收录的就写有几道，一道都没有就不写 */
function countText(progress: SkillProgress): string | null {
  if (progress.total > 0) {
    return `${learnedCount(progress)}/${progress.total}`
  }
  return progress.counts.RECORD_ONLY > 0 ? `只收录 ${progress.counts.RECORD_ONLY}` : null
}

const trunks = computed(() =>
  props.map.nodes
    .filter((n) => n.parent !== null)
    .map((n) => ({
      slug: n.slug,
      connected: n.connected,
      path: trunkPath(centers.value.get(n.parent!)!, centers.value.get(n.slug)!),
    })),
)

// ---- 选中一个技能 ----

const selectedNode = computed(() => props.map.nodes.find((n) => n.slug === props.selected) ?? null)

/** 和选中的技能相通的 */
const links = computed(() =>
  props.map.links.filter((l) => l.from.skillSlug === props.selected || l.to.skillSlug === props.selected),
)

/** 选中的和与它相通的技能照常显示，其余变淡 */
const near = computed(
  () => new Set([props.selected, ...links.value.flatMap((l) => [l.from.skillSlug, l.to.skillSlug])]),
)

/** 两个技能之间相通的主题可能不止一对，只画一条线；有一对连通就画实线 */
const linkLines = computed(() => {
  const from = props.selected
  if (!from) {
    return []
  }
  return [...near.value]
    .filter((slug): slug is string => slug !== null && slug !== from)
    .map((slug) => ({
      slug,
      connected: links.value.some((l) => l.connected && (l.from.skillSlug === slug || l.to.skillSlug === slug)),
      path: linkPath(
        centers.value.get(from)!,
        centers.value.get(slug)!,
        [...centers.value]
          .filter(([s]) => s !== from && s !== slug)
          .map(([s, center]) => ({ center, related: near.value.has(s) })),
        corner.value,
        size.value,
      ),
    }))
})

/** 再点一次收起 */
function toggle(slug: string) {
  emit('select', slug === props.selected ? null : slug)
}

function clear() {
  if (props.selected) {
    emit('select', null)
  }
}

useShortcut('Escape', clear)

// ---- 总数和“快点亮了” ----

/** 右下角空着就放那里，否则放在图的下面 */
const corner = computed(() => emptyCorner(props.map.nodes, size.value))
const summaryStyle = computed(() => {
  const point = corner.value
  return point ? { left: `${point.x}px`, top: `${point.y}px`, width: `${size.value.width - point.x}px` } : undefined
})

const legend = [
  { tone: 'base', label: '没学' },
  { tone: 'learned', label: '学过' },
  { tone: 'solid', label: '牢固' },
  { tone: 'dimmed', label: '变暗' },
]
</script>

<template>
  <div class="skill-map">
    <p class="legend">
      <span>外圈一段是一个主题</span>
      <span v-for="item in legend" :key="item.tone" class="legend-item">
        <i class="swatch" :class="item.tone" aria-hidden="true"></i>{{ item.label }}
      </span>
    </p>

    <div class="stage" :class="{ focused: selected }" :style="{ width: `${size.width}px` }" @click="clear">
      <svg
        :width="size.width"
        :height="size.height"
        :viewBox="`0 0 ${size.width} ${size.height}`"
        role="group"
        aria-label="技能图"
      >
        <path v-for="t in trunks" :key="t.slug" class="trunk" :class="{ connected: t.connected }" :d="t.path" />
        <path v-for="l in linkLines" :key="l.slug" class="link" :class="{ connected: l.connected }" :d="l.path" />
        <g
          v-for="n in nodes"
          :key="n.node.slug"
          class="node"
          :class="{
            near: near.has(n.node.slug),
            quiet: n.node.progress.total === 0 || n.node.ignored,
            started: !n.node.ignored && learnedCount(n.node.progress) > 0,
            lit: !n.node.ignored && n.node.lit,
          }"
          role="button"
          tabindex="0"
          :aria-label="n.label"
          :aria-expanded="n.node.slug === selected"
          @click.stop="toggle(n.node.slug)"
          @keydown.enter.prevent="toggle(n.node.slug)"
          @keydown.space.prevent="toggle(n.node.slug)"
        >
          <!-- 垫一块不透明的底：变淡之后，虚线仍然是从圆的后面过去 -->
          <circle class="backing" :cx="n.center.x" :cy="n.center.y" :r="CLEARANCE" />
          <g class="content">
            <circle class="disc" :cx="n.center.x" :cy="n.center.y" :r="RADIUS" />
            <path
              v-for="(ring, i) in n.rings"
              :key="i"
              class="ring"
              :class="ring.tone"
              :d="ring.path"
              :stroke-width="RING_WIDTH"
            />
            <text v-for="line in n.lines" :key="line.y" class="name" :x="n.center.x" :y="line.y">{{ line.text }}</text>
            <text v-if="n.count" class="count" :x="n.center.x" :y="n.count.y">{{ n.count.text }}</text>
          </g>
        </g>
      </svg>

      <div class="summary" :class="{ corner }" :style="summaryStyle" @click.stop>
        <div class="numbers">
          <p>
            <span class="number wg-serif">{{ map.litTopics }}</span> / {{ map.topicCount }}<br />点亮的主题
          </p>
          <p>
            <span class="number wg-serif">{{ learnedCount(map.progress) }}</span> / {{ map.progress.total }}<br />学过的题
          </p>
        </div>
        <template v-if="map.nearlyLit.length > 0">
          <p class="summary-title">快点亮了</p>
          <ul>
            <li v-for="item in map.nearlyLit" :key="item.topic.slug">
              <button type="button" @click="emit('select', item.topic.skillSlug)">
                {{ item.topic.skillName }} · {{ item.topic.name }}
              </button>
              <span>还差 {{ item.remaining }} 道</span>
            </li>
          </ul>
        </template>
      </div>
    </div>

    <SkillMapDetail v-if="selectedNode" :node="selectedNode" :links="links" @select="emit('select', $event)" />

    <p class="note">
      <template v-if="isEmpty(map.progress)">
        还没有知识点，<RouterLink to="/import">导入资料</RouterLink>后会分到上面的技能里。
      </template>
      <template v-else>
        一个主题的题都学过就点亮，不等于掌握了；导入新题后，会退回没学完的样子。线只表示哪些知识相关，不限制先学哪个。
        <template v-if="!isEmpty(map.other)">
          另有 {{ map.other.total + map.other.counts.RECORD_ONLY }} 道题没对上这些技能，归在<RouterLink to="/skills/other">其他</RouterLink>。
        </template>
      </template>
    </p>
  </div>
</template>

<style scoped>
.skill-map {
  display: flex;
  flex-direction: column;
  gap: 24px;
}

.legend {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 20px;
  color: var(--wg-text-muted);
  font-size: 13px;
}

.legend-item {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}

.swatch {
  width: 16px;
  height: 4px;
  border-radius: 2px;
}

.swatch.base {
  background: var(--wg-border-strong);
}

.swatch.learned {
  background: var(--wg-level-3);
}

.swatch.solid {
  background: var(--wg-level-4);
}

.swatch.dimmed {
  background: var(--wg-level-2);
}

.stage {
  position: relative;
}

svg {
  display: block;
}

/* ---- 线 ---- */

.trunk,
.link {
  fill: none;
  stroke-width: 1.5;
  stroke-linecap: round;
}

.trunk {
  stroke: var(--wg-border-strong);
}

.trunk.connected {
  stroke: var(--wg-heat-2);
}

/* 相通：虚线；两头的主题都点亮了变成实线 */
.link {
  stroke: var(--wg-level-3);
  stroke-dasharray: 3 5;
}

.link.connected {
  stroke: var(--wg-primary);
  stroke-dasharray: none;
}

/* ---- 圆 ---- */

.node {
  cursor: pointer;
}

.backing {
  fill: var(--wg-bg);
}

.disc {
  fill: var(--wg-surface);
}

.node.started .disc {
  fill: color-mix(in srgb, var(--wg-primary-soft) 60%, var(--wg-bg));
}

.node.lit .disc {
  fill: var(--wg-heat-1);
}

.ring {
  fill: none;
  stroke-linecap: round;
}

.ring.base {
  stroke: var(--wg-border);
}

.ring.learned {
  stroke: var(--wg-level-3);
}

.ring.solid {
  stroke: var(--wg-level-4);
}

.ring.dimmed {
  stroke: var(--wg-level-2);
}

text {
  text-anchor: middle;
  pointer-events: none;
}

.name {
  fill: var(--wg-text);
  font-size: 13px;
  font-weight: 500;
}

/* 没有要学的题，或者不考虑 */
.quiet .name {
  fill: var(--wg-text-muted);
  font-weight: 400;
}

.count {
  fill: var(--wg-text-muted);
  font-size: 11px;
}

.node:hover .name {
  fill: var(--wg-primary);
}

/* 键盘焦点：描在垫底的圆上，鼠标点的时候不显示 */
.node:focus {
  outline: none;
}

.node:focus-visible .backing {
  stroke: var(--wg-primary);
  stroke-width: 2;
}

/* ---- 选中一个技能后，没关系的变淡 ---- */

.content,
.trunk,
.summary {
  transition: opacity 0.15s;
}

.focused .trunk,
.focused .summary,
.focused .node:not(.near) .content {
  opacity: 0.3;
}

/* ---- 总数和“快点亮了” ---- */

.summary {
  max-width: 360px;
  margin-top: 24px;
  color: var(--wg-text-muted);
  font-size: 13px;
}

.summary.corner {
  position: absolute;
  margin-top: 0;
}

/* 变淡了也还能点，移上去或用键盘选到时恢复 */
.focused .summary:hover,
.focused .summary:focus-within {
  opacity: 1;
}

.numbers {
  display: flex;
  gap: 32px;
  line-height: 1.5;
}

.number {
  color: var(--wg-text);
  font-size: 26px;
  line-height: 1.2;
}

.summary-title {
  margin-top: 16px;
}

.summary ul {
  margin: 0;
  padding: 0;
  list-style: none;
}

.summary li {
  display: flex;
  justify-content: space-between;
  align-items: baseline;
  gap: 12px;
}

.summary li span {
  flex: none;
}

.summary button {
  min-width: 0;
  overflow: hidden;
  padding: 3px 0;
  border: none;
  background: none;
  color: var(--wg-text);
  font: inherit;
  font-size: 14px;
  text-align: left;
  text-overflow: ellipsis;
  white-space: nowrap;
  cursor: pointer;
}

.summary button:hover {
  color: var(--wg-primary);
}

.note {
  color: var(--wg-text-muted);
  font-size: 13px;
}
</style>
