<script setup lang="ts">
// 官方题有更新 /skills/updates（ui.md 5.14，#189，决策 064）：加入过的官方题之后改了要点，
// 每道选换成官方的还是保持自己的，默认怎么选由后端给出，一次确认
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { ApiError } from '@/api/http'
import { fetchSkillGraph } from '@/api/skills'
import { confirmTemplateUpdates, fetchTemplateUpdates, type TemplateUpdate, type UpdateDecision } from '@/api/templateUpdates'
import PageHeader from '@/components/PageHeader.vue'
import { modKeyLabel, useShortcut } from '@/shortcuts/useShortcut'
import DecisionRow from './DecisionRow.vue'

const OPTIONS: { value: UpdateDecision; label: string }[] = [
  { value: 'REPLACE', label: '换成官方的' },
  { value: 'KEEP', label: '保持我的' },
]

const router = useRouter()

const updates = ref<TemplateUpdate[] | null>(null)
const loadError = ref<string | null>(null)
/** 用户改过的选择；没改的按后端给的默认 */
const changes = ref<Record<number, UpdateDecision>>({})
/** 确认时发现官方题又改了、或者已经处理过（409），要刷新 */
const stale = ref<string | null>(null)
const busy = ref(false)
/** 技能 slug → 名称，写在每道题前面；取不到就显示 slug */
const skillNames = ref<Record<string, string>>({})

const rows = computed(() =>
  (updates.value ?? []).map((u) => ({ ...u, decision: changes.value[u.kpId] ?? u.suggested })),
)
const count = (d: UpdateDecision) => rows.value.filter((r) => r.decision === d).length

function choose(kpId: number, decision: UpdateDecision) {
  changes.value = { ...changes.value, [kpId]: decision }
}

async function load() {
  try {
    updates.value = await fetchTemplateUpdates()
    loadError.value = null
    stale.value = null
  } catch (e) {
    loadError.value = e instanceof ApiError ? e.message : '没有加载出来，请重试'
    // 已经有内容时（过时后刷新）不切到出错页面，只提示一下
    if (updates.value) {
      ElMessage.error(loadError.value)
    }
  }
}

async function confirm() {
  // 按钮不可用时快捷键也不能确认
  if (rows.value.length === 0 || busy.value || stale.value !== null) {
    return
  }
  busy.value = true
  try {
    await confirmTemplateUpdates(
      rows.value.map((r) => ({ kpId: r.kpId, version: r.template.version, decision: r.decision })),
    )
    const parts = [
      count('REPLACE') > 0 ? `已换成官方的 ${count('REPLACE')} 道` : '',
      count('KEEP') > 0 ? `保持自己的 ${count('KEEP')} 道` : '',
    ].filter((p) => p)
    ElMessage.success(parts.join('，'))
    await router.push('/')
  } catch (e) {
    if (e instanceof ApiError && e.status === 409) {
      stale.value = e.message
    } else {
      ElMessage.error(e instanceof ApiError ? e.message : '没有确认成功，请重试')
    }
    busy.value = false
  }
}

const back = () => void router.push('/')

void load()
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
        <button type="button" class="back" @click="back">← 今天<kbd>Esc</kbd></button>
        <h1>官方题有更新</h1>
      </div>
    </template>
  </PageHeader>
  <div class="wg-page-body">
    <section v-if="loadError && !updates" class="load-error" role="alert">
      <p>{{ loadError }}</p>
      <el-button @click="load">重试</el-button>
    </section>
    <el-skeleton v-else-if="!updates" :rows="6" animated aria-busy="true" />
    <p v-else-if="rows.length === 0">没有要处理的更新。</p>

    <div v-else class="layout">
      <main class="main">
        <div v-if="stale" class="notice" role="alert">
          <span class="notice-dot" aria-hidden="true"></span>
          <span class="notice-text">{{ stale }}</span>
          <el-button link type="primary" @click="load">刷新</el-button>
        </div>
        <p class="intro">你加入过的 {{ rows.length }} 道官方题，后来改了要点。换不换由你定，学习进度都不动。</p>
        <ul class="items">
          <DecisionRow
            v-for="r in rows"
            :key="r.kpId"
            :template="r.template"
            :skill-name="skillNames[r.template.skill] ?? r.template.skill"
            :options="OPTIONS"
            :decision="r.decision"
            :readonly="false"
            :off="false"
            :own="r.summary"
            @change="(d: UpdateDecision) => choose(r.kpId, d)"
          >
            <p v-if="r.title !== r.template.title">你的标题：{{ r.title }}</p>
            <p v-if="r.changes.length === 1" class="change">这次改了：{{ r.changes[0] }}</p>
            <div v-else class="change">
              <span>改了 {{ r.changes.length }} 次：</span>
              <ul>
                <li v-for="(c, i) in r.changes" :key="i">{{ c }}</li>
              </ul>
            </div>
            <p v-if="r.suggested === 'KEEP'">你改过这道题，或者它本来就是你自己的题，所以默认保持你的。</p>
          </DecisionRow>
        </ul>
      </main>

      <aside class="side">
        <section class="panel">
          <ul class="counts">
            <li><span class="number">{{ count('REPLACE') }}</span>道换成官方的</li>
            <li><span class="number">{{ count('KEEP') }}</span>道保持我的</li>
          </ul>
          <p class="muted">换成官方的，标题、类型和要点都用官方现在的；保持我的，内容不变，官方再改之前不再提示。</p>
          <el-button type="primary" class="confirm" :loading="busy" :disabled="stale !== null" @click="confirm">
            确认<kbd>{{ modKeyLabel }} Enter</kbd>
          </el-button>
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

.change {
  color: var(--wg-text);
}

.change ul {
  margin: 2px 0 0;
  padding-left: 1.4em;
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
