<script setup lang="ts">
// 技能详情 /skills/:slug（ui.md 5.14，#141）：这个技能的题按主题分节，每题带状态；
// 有官方题之后，顶部是核心题汇总，每节先列官方题（#144，决策 061 第 7 节）。
// 项目经历、其他也用这一页：没有主题和档位，题目直接列出，也不能标为不考虑
import { computed, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { ApiError } from '@/api/http'
import { fetchSkillDetail, ignoreSkill, restoreSkill, type SkillDetail } from '@/api/skills'
import PageHeader from '@/components/PageHeader.vue'
import { useShortcut } from '@/shortcuts/useShortcut'
import { tierLabels } from '@/utils/labels'
import AdoptEntry from './AdoptEntry.vue'
import DetailSection from './DetailSection.vue'
import { coreText, isEmpty, notAddedText, unreviewedText } from './format'
import SkillBar from './SkillBar.vue'

const props = defineProps<{ slug: string }>()
const router = useRouter()

const detail = ref<SkillDetail | null>(null)
const loadError = ref<string | null>(null)
const busy = ref(false)

/** 只有官方技能有档位，也只有它们能标为不考虑 */
const official = computed(() => detail.value !== null && detail.value.tier !== null)

/** 你的题和官方题都没有。只看你的题的话，有官方题、你还一道没加入的技能会显示成“还没有知识点” */
const empty = computed(() => {
  const d = detail.value
  return d !== null && isEmpty(d.progress) && d.sections.every((s) => s.templates.length === 0)
})

/** 官方题有没有人审核过（决策 061 第 8 节） */
const unreviewed = computed(() => unreviewedText((detail.value?.sections ?? []).flatMap((s) => s.templates)))

async function load() {
  const slug = props.slug
  try {
    const result = await fetchSkillDetail(slug)
    if (slug === props.slug) {
      detail.value = result
      loadError.value = null
    }
  } catch (e) {
    if (slug === props.slug) {
      loadError.value = e instanceof ApiError ? e.message : '这个技能没有加载出来，请重试'
    }
  }
}

watch(
  () => props.slug,
  () => {
    detail.value = null
    loadError.value = null
    void load()
  },
  { immediate: true },
)

/** 不考虑 / 恢复：点了立刻生效，不弹确认，随时能改回来 */
async function toggleIgnored() {
  const current = detail.value
  if (!current || busy.value) {
    return
  }
  busy.value = true
  try {
    if (current.ignored) {
      await restoreSkill(current.slug)
      ElMessage.success(`已恢复 ${current.name}`)
    } else {
      await ignoreSkill(current.slug)
      ElMessage.success(`已不考虑 ${current.name}，可以在技能页最下面恢复`)
    }
    await load()
  } catch (e) {
    ElMessage.error(e instanceof ApiError ? e.message : '没有改成功，请重试')
  } finally {
    busy.value = false
  }
}

/** 带上这个技能：回到技能图时它还是选中的（列表里用不到） */
const back = () => void router.push({ path: '/skills', query: { skill: props.slug } })

useShortcut('Escape', back)
</script>

<template>
  <PageHeader>
    <template #start>
      <div class="start">
        <button type="button" class="back" @click="back">← 技能<kbd>Esc</kbd></button>
        <template v-if="detail">
          <h1>{{ detail.name }}</h1>
          <span v-if="detail.tier" class="tag">{{ tierLabels[detail.tier] }}</span>
          <span v-if="detail.domain" class="domain">{{ detail.domain }}</span>
        </template>
      </div>
    </template>
    <el-button v-if="official && !detail?.ignored" link :disabled="busy" @click="toggleIgnored">
      不考虑这个技能
    </el-button>
  </PageHeader>
  <div class="wg-page-body">
    <section v-if="loadError" class="load-error" role="alert">
      <p>{{ loadError }}</p>
      <el-button @click="load">重试</el-button>
    </section>
    <el-skeleton v-else-if="!detail" :rows="8" animated aria-busy="true" />
    <main v-else class="detail">
      <div v-if="detail.ignored" class="notice">
        <span class="notice-dot" aria-hidden="true"></span>
        <span class="notice-text">这个技能已标为不考虑</span>
        <el-button link type="primary" :disabled="busy" @click="toggleIgnored">恢复</el-button>
      </div>
      <p v-if="detail.description" class="muted">{{ detail.description }}</p>
      <p v-if="empty">{{ official ? '这个技能' : '这里' }}还没有知识点。</p>
      <template v-else>
        <!-- 核心题汇总：没加入的算没学，深挖不计数 -->
        <section v-if="detail.core" class="panel core">
          <h2>核心题</h2>
          <SkillBar :progress="detail.core.progress" :height="10" />
          <p class="muted">
            {{ coreText(detail.core) }}<template v-if="detail.core.notAdded > 0">；{{ notAddedText(detail.core) }}</template>
          </p>
          <p v-if="unreviewed" class="muted">{{ unreviewed }}</p>
          <AdoptEntry :skill="detail.slug" :not-added="detail.core.notAdded" label="加入核心题" />
        </section>
        <DetailSection v-for="section in detail.sections" :key="section.slug ?? ''" :section="section" />
      </template>
    </main>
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

.tag {
  padding: 3px 10px;
  border-radius: 999px;
  background: var(--wg-tag-bg);
  color: var(--wg-text-muted);
  font-size: 13px;
  white-space: nowrap;
}

.domain,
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

.detail {
  display: flex;
  flex-direction: column;
  gap: 28px;
  max-width: 960px;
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

/* 核心题汇总（ui.md 5.14） */
.panel {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 20px 24px;
  border: 1px solid var(--wg-border);
  border-radius: var(--wg-radius-panel);
}

.panel h2 {
  font-size: 16px;
}
</style>
