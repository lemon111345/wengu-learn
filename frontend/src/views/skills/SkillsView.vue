<script setup lang="ts">
// 技能页 /skills（ui.md 5.14，#141，决策 059）：看全貌，每块技能学到了什么程度。不是选题入口。
// 分组、顺序、数量都由后端给出
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { ApiError } from '@/api/http'
import { fetchSkillOverview, restoreSkill, type SkillOverview, type SkillRow, type Tier } from '@/api/skills'
import LevelDot from '@/components/LevelDot.vue'
import PageHeader from '@/components/PageHeader.vue'
import SkillClassificationNotice from '@/components/SkillClassificationNotice.vue'
import { skillStatusDots, skillStatusLabels, skillStatusOrder, tierLabels } from '@/utils/labels'
import { isEmpty } from './format'
import SkillBar from './SkillBar.vue'
import SkillRowItem from './SkillRowItem.vue'
import StatusGuide from './StatusGuide.vue'

const overview = ref<SkillOverview | null>(null)
const loadError = ref<string | null>(null)

async function load() {
  try {
    overview.value = await fetchSkillOverview()
    loadError.value = null
  } catch (e) {
    loadError.value = e instanceof ApiError ? e.message : '技能没有加载出来，请重试'
  }
}

onMounted(load)

/** 展开的段：加分的和不考虑的默认折叠 */
const opened = ref<Record<Tier | 'IGNORED', boolean>>({ REQUIRED: true, COMMON: true, BONUS: false, IGNORED: false })

/** 正在恢复的技能，防止连点 */
const restoring = ref<string | null>(null)

async function restore(skill: SkillRow) {
  restoring.value = skill.slug
  try {
    await restoreSkill(skill.slug)
    ElMessage.success(`已恢复 ${skill.name}`)
    await load()
  } catch (e) {
    ElMessage.error(e instanceof ApiError ? e.message : '没有恢复成功，请重试')
  } finally {
    restoring.value = null
  }
}
</script>

<template>
  <PageHeader title="技能">
    <span v-if="overview" class="graph-name">{{ overview.graphName }}</span>
  </PageHeader>
  <div v-if="loadError && !overview" class="wg-page-body">
    <section class="panel load-error" role="alert">
      <p>{{ loadError }}</p>
      <el-button @click="load">重试</el-button>
    </section>
  </div>
  <div v-else class="wg-page-body layout">
    <main v-if="!overview" class="main" aria-busy="true">
      <el-skeleton class="panel" :rows="8" animated />
    </main>
    <main v-else class="main">
      <SkillClassificationNotice @done="load" />

      <section class="panel summary">
        <h2>你的知识点</h2>
        <SkillBar :progress="overview.progress" :height="10" />
        <ul class="legend">
          <li v-for="s in skillStatusOrder" :key="s">
            <LevelDot :dot="skillStatusDots[s]" />{{ skillStatusLabels[s] }} {{ overview.progress.counts[s] }}
          </li>
        </ul>
        <p v-if="isEmpty(overview.progress)" class="muted">
          还没有知识点，<RouterLink to="/import">导入资料</RouterLink>后会分到下面的技能里。
        </p>
        <p v-else class="muted">
          共 {{ overview.progress.total }} 个，分在 {{ overview.skillCount }} 个技能里<template
            v-if="overview.progress.counts.RECORD_ONLY > 0"
            >；另有 {{ overview.progress.counts.RECORD_ONLY }} 个只收录，不复习，没有算在内</template
          >
        </p>
      </section>

      <section v-for="group in overview.tiers" :key="group.tier">
        <h2>
          <button
            type="button"
            class="group-title"
            :aria-expanded="opened[group.tier]"
            @click="opened[group.tier] = !opened[group.tier]"
          >
            <span class="arrow" :class="{ open: opened[group.tier] }" aria-hidden="true">›</span>
            {{ tierLabels[group.tier] }}<span class="group-count">{{ group.skills.length }} 个技能</span>
          </button>
        </h2>
        <ul v-if="opened[group.tier]" class="rows">
          <SkillRowItem v-for="s in group.skills" :key="s.slug" :row="s" />
        </ul>
      </section>

      <ul class="rows extra">
        <SkillRowItem :row="overview.project" />
        <SkillRowItem :row="overview.other" />
      </ul>

      <section v-if="overview.ignored.length > 0">
        <h2>
          <button
            type="button"
            class="group-title ignored"
            :aria-expanded="opened.IGNORED"
            @click="opened.IGNORED = !opened.IGNORED"
          >
            <span class="arrow" :class="{ open: opened.IGNORED }" aria-hidden="true">›</span>
            不考虑的技能（{{ overview.ignored.length }}）
          </button>
        </h2>
        <ul v-if="opened.IGNORED" class="rows">
          <SkillRowItem v-for="s in overview.ignored" :key="s.slug" :row="s">
            <el-button
              link
              type="primary"
              :disabled="restoring !== null"
              :aria-label="`恢复 ${s.name}`"
              @click="restore(s)"
              >恢复</el-button
            >
          </SkillRowItem>
        </ul>
      </section>
    </main>
    <aside class="side"><StatusGuide /></aside>
  </div>
</template>

<style scoped>
.graph-name {
  color: var(--wg-text-muted);
  font-size: 14px;
}

.layout {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-start;
  gap: 28px;
}

.main {
  flex: 999 1 560px;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 20px;
}

.side {
  flex: 1 1 320px;
  max-width: 360px;
}

.panel {
  padding: 24px;
  border: 1px solid var(--wg-border);
  border-radius: var(--wg-radius-panel);
}

.load-error {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px 20px;
}

.summary {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

h2 {
  font-size: 16px;
}

.legend {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 20px;
  margin: 0;
  padding: 0;
  list-style: none;
  font-size: 14px;
}

.legend li {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}

.muted {
  color: var(--wg-text-muted);
  font-size: 13px;
}

/* 段标题整行可点，展开或折叠 */
.group-title {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  min-height: 44px;
  padding: 0 12px;
  border: none;
  border-radius: var(--wg-radius-control);
  background: none;
  color: var(--wg-text);
  font: inherit;
  text-align: left;
  cursor: pointer;
}

.group-title:hover {
  background: var(--wg-surface);
}

.group-title.ignored {
  color: var(--wg-text-muted);
  font-size: 14px;
  font-weight: 400;
}

.group-count {
  color: var(--wg-text-muted);
  font-size: 13px;
  font-weight: 400;
}

.arrow {
  width: 10px;
  color: var(--wg-text-muted);
  transition: transform 0.15s;
}

.arrow.open {
  transform: rotate(90deg);
}

.rows {
  margin: 0;
  padding: 0;
  list-style: none;
}

.extra {
  padding-top: 12px;
  border-top: 1px solid var(--wg-border);
}

/* 窄屏：“怎么看”换到列表下方，撑满宽度 */
@media (max-width: 980px) {
  .side {
    max-width: none;
  }
}
</style>
