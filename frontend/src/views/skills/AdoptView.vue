<script setup lang="ts">
// 加入核心题 /skills/adoptions/:id（ui.md 5.14，#144，决策 061 第 3、6 节）。
// 判断中每 3 秒取一次；判断完分“已经有了，关联上”和“新加入”两组，每道都能改，确认后才写进知识点。
// 地址里只有 id，刷新、离开后再回来都能接着看
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { ApiError } from '@/api/http'
import { fetchSkillGraph } from '@/api/skills'
import {
  confirmAdoption,
  fetchAdoption,
  startAdoption,
  type AdoptionDecision,
  type AdoptionItem,
  type TemplateAdoption,
} from '@/api/templateAdoptions'
import PageHeader from '@/components/PageHeader.vue'
import { modKeyLabel, useShortcut } from '@/shortcuts/useShortcut'
import AdoptItemRow from './AdoptItem.vue'
import { unreviewedText } from './format'

/** 判断中每隔多久取一次：一个技能要十几秒 */
const POLL_INTERVAL = 3000

const props = defineProps<{ id: string }>()
const route = useRoute()
const router = useRouter()
/** 从技能页以外的地方发起的（今天页 #196、题库页 #198），返回和确认后都回那里 */
const origins: Record<string, { to: string; label: string }> = {
  today: { to: '/', label: '今天' },
  bank: { to: '/bank', label: '题库' },
}
const origin = origins[String(route.query.from)] ?? null

const adoption = ref<TemplateAdoption | null>(null)
const loadError = ref<string | null>(null)
/** 技能 slug → 名称，返回链接和整份清单里每道题前面的技能名用 */
const skillNames = ref<Record<string, string>>({})
/** 用户改过的处理方式；没改的按默认 */
const changes = ref<Record<string, AdoptionDecision>>({})
/** 确认时发现判断之后题库变了（409），要重新判断 */
const stale = ref<string | null>(null)
const busy = ref(false)
let timer: ReturnType<typeof setTimeout> | null = null

const checklist = computed(() => adoption.value !== null && adoption.value.skill === null)
const skillName = computed(() => {
  const skill = adoption.value?.skill
  return skill ? (skillNames.value[skill] ?? skill) : '必会清单'
})
const confirmed = computed(() => adoption.value?.status === 'CONFIRMED')

/** 默认：已经有了的关联，其余的加入。确认过的看当时的决定 */
function decisionOf(item: AdoptionItem, matched: boolean): AdoptionDecision {
  return item.decision ?? changes.value[item.template.slug] ?? (matched ? 'LINKED' : 'ADDED')
}

function change(item: AdoptionItem, decision: AdoptionDecision) {
  changes.value = { ...changes.value, [item.template.slug]: decision }
}

/** 两组合起来，带上现在的处理方式 */
const rows = computed(() => {
  const a = adoption.value
  if (!a) {
    return []
  }
  return [
    ...a.matched.map((item) => ({ item, matched: true, decision: decisionOf(item, true) })),
    ...a.added.map((item) => ({ item, matched: false, decision: decisionOf(item, false) })),
  ]
})

/** 两组，空的不显示 */
const groups = computed(() =>
  [
    { matched: true, title: '已经有了，关联上', rows: rows.value.filter((r) => r.matched) },
    { matched: false, title: '新加入', rows: rows.value.filter((r) => !r.matched) },
  ].filter((g) => g.rows.length > 0),
)

/** 官方题有没有人审核过（决策 061 第 8 节） */
const unreviewed = computed(() => unreviewedText(rows.value.map((r) => r.item.template)))

const count = (d: AdoptionDecision) => rows.value.filter((r) => r.decision === d).length

/**
 * 一个知识点只能对应一道官方题（决策 061 第 6 节）。两道都够得上同一道时默认都加入，
 * 用户把它们都改成关联的，在这里先指出来，不用等确认时被后端拒绝
 */
const conflicts = computed(() => {
  const byKp = new Map<number, string[]>()
  for (const r of rows.value) {
    if (r.decision === 'LINKED' && r.item.existing) {
      const slugs = byKp.get(r.item.existing.id) ?? []
      byKp.set(r.item.existing.id, [...slugs, r.item.template.slug])
    }
  }
  return new Set([...byKp.values()].filter((slugs) => slugs.length > 1).flat())
})

async function load() {
  stopPolling()
  try {
    adoption.value = await fetchAdoption(Number(props.id))
    loadError.value = null
  } catch (e) {
    if (!adoption.value) {
      loadError.value = e instanceof ApiError ? e.message : '没有加载出来，请重试'
    }
  }
  if (adoption.value?.status === 'RUNNING') {
    timer = setTimeout(load, POLL_INTERVAL)
  }
}

function stopPolling() {
  if (timer !== null) {
    clearTimeout(timer)
    timer = null
  }
}

/** 失败后重试、结果过时后重新判断：同一个范围重新发起，旧的结果后端会丢掉 */
async function restart() {
  const a = adoption.value
  if (!a || busy.value) {
    return
  }
  busy.value = true
  try {
    const next = await startAdoption(a.skill)
    await router.replace({ path: `/skills/adoptions/${next.id}`, query: route.query })
  } catch (e) {
    ElMessage.error(e instanceof ApiError ? e.message : '没有开始判断，请重试')
  } finally {
    busy.value = false
  }
}

async function confirm() {
  const a = adoption.value
  // 按钮不可用时快捷键也不能确认
  if (!a || a.status !== 'READY' || busy.value || conflicts.value.size > 0 || stale.value !== null) {
    return
  }
  busy.value = true
  try {
    await confirmAdoption(a.id, changes.value)
    const parts = [
      count('LINKED') > 0 ? `已关联 ${count('LINKED')} 道` : '',
      count('ADDED') > 0 ? `新加入 ${count('ADDED')} 道，排在待学最前面` : '',
    ].filter((p) => p)
    ElMessage.success(parts.length > 0 ? parts.join('，') : '这次都跳过了，没有加入')
    await router.push(backTo.value)
  } catch (e) {
    if (e instanceof ApiError && e.status === 409) {
      // 结果过时；也可能在别的窗口确认过了，重新取一次，确认过的就显示确认后的样子
      stale.value = e.message
      void load()
    } else {
      ElMessage.error(e instanceof ApiError ? e.message : '没有确认成功，请重试')
    }
    busy.value = false
  }
}

/** 回到发起的地方：今天页、题库页发起的回那里，单个技能回详情，必会清单回技能页 */
const backTo = computed(() =>
  origin ? origin.to : adoption.value?.skill ? `/skills/${adoption.value.skill}` : '/skills',
)
const backLabel = computed(() => (origin ? origin.label : adoption.value?.skill ? skillName.value : '技能'))
const back = () => void router.push(backTo.value)

watch(
  () => props.id,
  () => {
    adoption.value = null
    changes.value = {}
    stale.value = null
    void load()
  },
  { immediate: true },
)
onBeforeUnmount(stopPolling)

// 技能名只用来显示，取不到就显示 slug
fetchSkillGraph()
  .then((graph) => {
    skillNames.value = Object.fromEntries(graph.skills.map((s) => [s.slug, s.name]))
  })
  .catch(() => {})

useShortcut('Escape', back)
useShortcut('Mod+Enter', () => void confirm())
</script>

<template>
  <PageHeader>
    <template #start>
      <div class="start">
        <button type="button" class="back" @click="back">
          ← {{ backLabel }}<kbd>Esc</kbd>
        </button>
        <h1 v-if="adoption">{{ checklist ? '加入必会清单' : '加入核心题' }}</h1>
      </div>
    </template>
  </PageHeader>
  <div class="wg-page-body">
    <section v-if="loadError && !adoption" class="load-error" role="alert">
      <p>{{ loadError }}</p>
      <el-button @click="load">重试</el-button>
    </section>
    <el-skeleton v-else-if="!adoption" :rows="6" animated aria-busy="true" />

    <section v-else-if="adoption.status === 'RUNNING'" class="waiting" aria-live="polite">
      <p class="waiting-title">正在对照你已有的题…</p>
      <p class="muted">一个技能要十几秒。可以先离开，判断完的结果会留着，回到技能页就能接着确认。</p>
    </section>

    <section v-else-if="adoption.status === 'FAILED'" class="notice" role="alert">
      <span class="notice-dot" aria-hidden="true"></span>
      <span class="notice-text">判断失败：{{ adoption.error }}</span>
      <el-button link type="primary" :disabled="busy" @click="restart">重试</el-button>
    </section>

    <div v-else class="layout">
      <main class="main">
        <div v-if="stale && !confirmed" class="notice" role="alert">
          <span class="notice-dot" aria-hidden="true"></span>
          <span class="notice-text">{{ stale }}</span>
          <el-button link type="primary" :disabled="busy" @click="restart">重新判断</el-button>
        </div>
        <p class="intro">
          <template v-if="confirmed">这次加入已经确认过了。</template>
          <template v-else-if="checklist">
            必会清单里还没加入的 {{ rows.length }} 道核心题，和你在各个技能下的题对照过了。已经有的关联上，没有的新加入，每一道都能改。
          </template>
          <template v-else>
            {{ skillName }} 还没加入的 {{ rows.length }} 道核心题，和你在 {{ skillName }} 下的题对照过了。已经有的关联上，没有的新加入，每一道都能改。
          </template>
        </p>
        <p v-if="unreviewed" class="muted">{{ unreviewed }}</p>

        <section v-for="group in groups" :key="String(group.matched)" class="group">
          <h2>{{ group.title }}<span class="muted">{{ group.rows.length }} 道</span></h2>
          <ul class="items">
            <AdoptItemRow
              v-for="r in group.rows"
              :key="r.item.template.slug"
              :item="r.item"
              :matched="r.matched"
              :decision="r.decision"
              :skill-name="checklist ? (skillNames[r.item.template.skill] ?? r.item.template.skill) : null"
              :readonly="confirmed"
              :conflict="conflicts.has(r.item.template.slug)"
              @change="(d: AdoptionDecision) => change(r.item, d)"
            />
          </ul>
        </section>
      </main>

      <aside class="side">
        <section class="panel">
          <ul class="counts">
            <li><span class="number">{{ count('LINKED') }}</span>道关联上</li>
            <li><span class="number">{{ count('ADDED') }}</span>道新加入</li>
            <li class="muted">跳过 {{ count('SKIPPED') }} 道</li>
          </ul>
          <p class="muted">
            关联的只记上对应的官方题，你的标题、要点和复习进度都不动；新加入的按官方的顺序排在待学最前面。
          </p>
          <p v-if="conflicts.size > 0" class="warn">有两道关联到了你的同一道题，一道题只能对应一道官方题，改掉其中一个再确认。</p>
          <el-button
            v-if="!confirmed"
            type="primary"
            class="confirm"
            :loading="busy"
            :disabled="conflicts.size > 0 || stale !== null"
            @click="confirm"
          >
            确认<kbd>{{ modKeyLabel }} Enter</kbd>
          </el-button>
          <el-button v-else @click="back">{{ adoption.skill ? `回到 ${skillName}` : '回到技能页' }}</el-button>
        </section>
      </aside>
    </div>
  </div>
</template>

<style scoped>
.start {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px 12px;
}

.back {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  min-height: 44px;
  padding: 0 8px 0 0;
  border: none;
  background: none;
  color: var(--wg-text-muted);
  font: inherit;
  font-size: 14px;
  cursor: pointer;
}

.back:hover {
  color: var(--wg-text);
}

h1 {
  font-size: 20px;
}

.muted {
  color: var(--wg-text-muted);
  font-size: 13px;
}

.load-error {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 12px;
}

.waiting {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 32px 0;
}

.waiting-title {
  font-family: var(--wg-font-serif);
  font-size: 20px;
}

/* 提示条（ui.md 第 3 节） */
.notice {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 14px;
  border-radius: var(--wg-radius-control);
  background: var(--wg-warn-soft);
  font-size: 14px;
}

.notice-dot {
  flex: none;
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--wg-warn);
}

.notice-text {
  flex: 1;
}

.layout {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-start;
  gap: 28px;
}

.main {
  flex: 999 1 620px;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 24px;
}

.intro {
  color: var(--wg-text-muted);
  font-size: 15px;
}

.group {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

h2 {
  display: flex;
  align-items: baseline;
  gap: 10px;
  font-size: 16px;
}

.items {
  margin: 0;
  padding: 0 24px;
  border: 1px solid var(--wg-border);
  border-radius: var(--wg-radius-panel);
  list-style: none;
}

.side {
  flex: 1 1 300px;
  max-width: 360px;
  position: sticky;
  top: 24px;
}

.panel {
  display: flex;
  flex-direction: column;
  gap: 14px;
  padding: 22px;
  border: 1px solid var(--wg-border);
  border-radius: var(--wg-radius-panel);
}

.counts {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin: 0;
  padding: 0;
  list-style: none;
  font-size: 15px;
}

.number {
  margin-right: 6px;
  color: var(--wg-primary);
  font-family: var(--wg-font-serif);
  font-size: 32px;
  font-weight: 700;
  line-height: 1.1;
}

.warn {
  color: var(--wg-warn);
  font-size: 13px;
}

.confirm {
  height: 48px;
  font-size: 16px;
}

.confirm kbd {
  margin-left: 12px;
}

/* 窄屏：右侧栏换到下面，不再固定 */
@media (max-width: 980px) {
  .side {
    max-width: none;
    position: static;
  }
}
</style>
