<script setup lang="ts">
// 题库页（ui.md 5.15，#198，决策 065）：官方题按档位、技能列出来，每个技能看得到前几道题，能整组加入。
// 分组、顺序、数量都由后端给出；全部题目在技能详情里看
import { computed, onMounted, ref } from 'vue'
import { ApiError } from '@/api/http'
import { fetchSkillBank, type BankSkill, type CoreProgress, type SkillBank } from '@/api/skills'
import PageHeader from '@/components/PageHeader.vue'
import { tierLabels } from '@/utils/labels'
import AdoptEntry from '@/views/skills/AdoptEntry.vue'
import SkillBar from '@/views/skills/SkillBar.vue'
import { paceText } from '@/views/skills/format'

const bank = ref<SkillBank | null>(null)
const loadError = ref<string | null>(null)

async function load() {
  loadError.value = null
  try {
    bank.value = await fetchSkillBank()
  } catch (e) {
    loadError.value = e instanceof ApiError ? e.message : '题库没有加载出来，请重试'
  }
}

onMounted(load)

/** 有官方题的技能画成卡片；还没有的不画空卡片，收成一行字 */
const groups = computed(() =>
  (bank.value?.tiers ?? []).map((group) => ({
    tier: group.tier,
    count: group.skills.length,
    ready: group.skills.filter((s): s is BankSkill & { core: CoreProgress } => s.core !== null),
    waiting: group.skills.filter((s) => s.core === null).map((s) => s.name),
  })),
)

/** 加入了几道、学过几道。没加入的算没学，所以学过的 = 总数 - 没学 */
function coreStatus(core: CoreProgress): string {
  if (core.notAdded === core.progress.total) {
    return '还没加入'
  }
  const added = core.progress.total - core.notAdded
  const learned = core.progress.total - core.progress.counts.NEW
  return core.notAdded === 0 ? `都加入了，学过 ${learned} 道` : `加入了 ${added} 道，学过 ${learned} 道`
}
</script>

<template>
  <PageHeader title="题库">
    <span v-if="bank" class="graph-name">{{ bank.graphName }} · 官方题 {{ bank.templateCount }} 道</span>
  </PageHeader>
  <div class="wg-page-body">
    <section v-if="loadError && !bank" class="load-error" role="alert">
      <p>{{ loadError }}</p>
      <el-button @click="load">重试</el-button>
    </section>
    <el-skeleton v-else-if="!bank" :rows="8" animated aria-busy="true" />
    <div v-else class="body">
      <section v-if="bank.checklist" class="panel checklist">
        <h2>必会清单</h2>
        <p class="intro">
          面试最常问的 {{ bank.checklist.coveredCount }} 个技能，每个技能挑出主问和追问，共
          {{ bank.checklist.core.progress.total }} 道核心题。加入后，每天的计划会安排你学几道新的、复习几道旧的。
        </p>
        <SkillBar :progress="bank.checklist.core.progress" :height="10" />
        <p class="muted">
          {{ coreStatus(bank.checklist.core) }}<template v-if="bank.checklist.pace">；{{ paceText(bank.checklist) }}</template>
        </p>
        <AdoptEntry
          :skill="null"
          :not-added="bank.checklist.core.notAdded"
          label="加入必会清单"
          from="bank"
          primary
        />
      </section>

      <section v-for="group in groups" :key="group.tier" class="tier">
        <h2>
          {{ tierLabels[group.tier] }}<span class="tier-count">{{ group.count }} 个技能</span>
        </h2>
        <ul v-if="group.ready.length > 0" class="cards">
          <li v-for="s in group.ready" :key="s.slug" class="card">
            <div class="card-head">
              <RouterLink :to="`/skills/${s.slug}`" class="name">{{ s.name }}</RouterLink>
              <span v-if="s.ignored" class="tag">不考虑</span>
            </div>
            <p class="counts">核心 {{ s.core.progress.total }} 道 · 深挖 {{ s.deepCount }} 道</p>
            <SkillBar :progress="s.core.progress" />
            <p class="muted">{{ coreStatus(s.core) }}</p>
            <ul class="preview">
              <li v-for="title in s.preview" :key="title"><span class="title">{{ title }}</span></li>
            </ul>
            <div class="card-foot">
              <RouterLink :to="`/skills/${s.slug}`" class="all">
                看全部 {{ s.core.progress.total + s.deepCount }} 道 →
              </RouterLink>
              <AdoptEntry :skill="s.slug" :not-added="s.core.notAdded" label="加入核心题" from="bank" />
            </div>
          </li>
        </ul>
        <p v-if="group.waiting.length > 0" class="waiting">
          {{ group.ready.length > 0 ? '还在写：' : '' }}{{ group.waiting.join('、') }}{{
            group.ready.length > 0 ? '' : '，官方题还在写'
          }}
        </p>
      </section>

      <p class="note">
        深挖题是想深入时再学的，现在只能在技能详情里看，还不能加入。不在官方题里的题，可以<RouterLink to="/import"
          >导入资料</RouterLink
        >。
      </p>
    </div>
  </div>
</template>

<style scoped>
.graph-name {
  align-self: center;
  color: var(--wg-text-muted);
  font-size: 14px;
}

.body {
  display: flex;
  flex-direction: column;
  gap: 28px;
  max-width: 1080px;
}

.load-error {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px 20px;
  padding: 24px 28px;
  border: 1px solid var(--wg-border);
  border-radius: var(--wg-radius-panel);
}

.panel {
  padding: 24px;
  border: 1px solid var(--wg-border);
  border-radius: var(--wg-radius-panel);
}

.checklist {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

h2 {
  font-size: 16px;
}

.intro {
  max-width: 720px;
  font-size: 15px;
  line-height: 1.8;
}

.muted {
  color: var(--wg-text-muted);
  font-size: 13px;
}

.tier {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.tier-count {
  margin-left: 8px;
  color: var(--wg-text-muted);
  font-size: 13px;
  font-weight: 400;
}

.cards {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(300px, 1fr));
  gap: 16px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.card {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 20px;
  border: 1px solid var(--wg-border);
  border-radius: var(--wg-radius-panel);
}

.card-head {
  display: flex;
  align-items: center;
  gap: 8px;
}

.name {
  color: var(--wg-text);
  font-size: 17px;
  font-weight: 700;
  text-decoration: none;
}

.name:hover {
  color: var(--wg-primary);
}

/* 类型标签的样式（ui.md 第 3 节） */
.tag {
  padding: 2px 8px;
  border-radius: 999px;
  background: var(--wg-tag-bg);
  color: var(--wg-text-muted);
  font-size: 12px;
}

.counts {
  color: var(--wg-text-muted);
  font-size: 14px;
}

/* 前几道题：带圆点，每道最多两行，超出省略。省略加在文字上，加在 li 上圆点会消失 */
.preview {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin: 4px 0 0;
  padding: 0 0 0 18px;
  list-style: disc;
  font-size: 14px;
  line-height: 1.6;
}

.preview li::marker {
  color: var(--wg-text-muted);
}

.title {
  display: -webkit-box;
  overflow: hidden;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
}

.card-foot {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  justify-content: space-between;
  gap: 8px 12px;
  padding-top: 6px;
}

.all {
  font-size: 14px;
}

.waiting {
  color: var(--wg-text-muted);
  font-size: 14px;
  line-height: 1.7;
}

.note {
  padding-top: 16px;
  border-top: 1px solid var(--wg-border);
  color: var(--wg-text-muted);
  font-size: 13px;
  line-height: 1.7;
}
</style>
