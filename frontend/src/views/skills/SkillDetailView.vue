<script setup lang="ts">
// 技能详情 /skills/:slug（ui.md 5.14，#141）：这个技能的题按主题分节，每题带状态。
// 项目经历、其他也用这一页：没有主题和档位，题目直接列出，也不能标为不考虑
import { computed, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { ApiError } from '@/api/http'
import { fetchSkillDetail, ignoreSkill, restoreSkill, type SkillDetail } from '@/api/skills'
import LevelDot from '@/components/LevelDot.vue'
import PageHeader from '@/components/PageHeader.vue'
import { useShortcut } from '@/shortcuts/useShortcut'
import { skillStatusDots, skillStatusLabels, tierLabels, typeLabels } from '@/utils/labels'
import { isEmpty, progressText } from './format'

const props = defineProps<{ slug: string }>()
const router = useRouter()

const detail = ref<SkillDetail | null>(null)
const loadError = ref<string | null>(null)
const busy = ref(false)

/** 只有官方技能有档位，也只有它们能标为不考虑 */
const official = computed(() => detail.value !== null && detail.value.tier !== null)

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
      <p v-if="isEmpty(detail.progress)">{{ official ? '这个技能' : '这里' }}还没有知识点。</p>
      <template v-else>
        <section v-for="section in detail.sections" :key="section.slug ?? ''" class="section">
          <div v-if="section.name" class="section-head">
            <h2>{{ section.name }}</h2>
            <span v-if="!isEmpty(section.progress)" class="muted">{{
              progressText(section.progress, (n) => `${n} 道`)
            }}</span>
            <p v-if="section.description" class="muted section-description">{{ section.description }}</p>
          </div>
          <p v-if="section.items.length === 0" class="muted">还没有</p>
          <ul v-else class="items">
            <li v-for="item in section.items" :key="item.id">
              <RouterLink :to="{ path: '/library', query: { kp: item.id } }" class="item">
                <span class="type"><span class="tag">{{ typeLabels[item.type] }}</span></span>
                <span class="title">{{ item.title }}</span>
                <span class="status">
                  <LevelDot :dot="skillStatusDots[item.status]" />{{ skillStatusLabels[item.status] }}
                </span>
              </RouterLink>
            </li>
          </ul>
        </section>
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

.section {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.section-head {
  display: flex;
  align-items: baseline;
  flex-wrap: wrap;
  gap: 0 12px;
}

h2 {
  font-family: var(--wg-font-serif);
  font-size: 15px;
}

.section-description {
  flex-basis: 100%;
}

.items {
  margin: 0;
  padding: 0;
  border: 1px solid var(--wg-border);
  border-radius: var(--wg-radius-card);
  list-style: none;
  overflow: hidden;
}

.items li + li {
  border-top: 1px solid var(--wg-tag-bg);
}

.item {
  display: flex;
  align-items: center;
  gap: 12px;
  min-height: 48px;
  padding: 8px 16px;
  color: var(--wg-text);
}

.item:hover {
  background: var(--wg-surface);
  color: var(--wg-text);
}

/* 类型标签宽度不一，固定一列，标题才能对齐 */
.type {
  flex: none;
  width: 80px;
}

.title {
  flex: 1;
  min-width: 0;
}

.status {
  flex: none;
  display: inline-flex;
  align-items: center;
  gap: 8px;
  width: 60px;
  color: var(--wg-text-muted);
  font-size: 13px;
}
</style>
