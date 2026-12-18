<script setup lang="ts">
// 今天页（ui.md 5.2）：取计划和草稿列表，按状态显示
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { fetchDrafts, type DraftSummary } from '@/api/drafts'
import { ElMessage } from 'element-plus'
import { markKnownKnowledgePoints, resumeKnowledgePoints } from '@/api/knowledgePoints'
import { fetchTodayPlan, type PlanItem, type TodayPlan } from '@/api/plan'
import { fetchSkillOverview, type Checklist } from '@/api/skills'
import { fetchTemplateUpdates } from '@/api/templateUpdates'
import PageHeader from '@/components/PageHeader.vue'
import UndoToast from '@/components/UndoToast.vue'
import { useShortcut } from '@/shortcuts/useShortcut'
import { formatStudyDate } from '@/utils/date'
import { ApiError } from '@/api/http'
import ChecklistBar from './ChecklistBar.vue'
import EmptyState from './EmptyState.vue'
import OverviewPanel from './OverviewPanel.vue'
import PendingBanner from './PendingBanner.vue'
import PlanList from './PlanList.vue'
import StudyTimePanel from './StudyTimePanel.vue'
import UpcomingPanel from './UpcomingPanel.vue'
import { nextItem } from './summary'

const router = useRouter()

const plan = ref<TodayPlan | null>(null)
const drafts = ref<DraftSummary[]>([])
/** 几道加入过的官方题改了要点（#189） */
const updates = ref(0)
/** 必会清单（#196）：还有核心题没加入时，今天页给一个入口。没有官方题或取不到时为 null */
const checklist = ref<Checklist | null>(null)
// 计划取不到时的提示；为 null 表示没有出错
const loadError = ref<string | null>(null)

async function load() {
  loadError.value = null
  // 草稿列表、官方题的更新和必会清单只用于提示和入口，取不到时不影响计划的显示
  const [planResult, draftsResult, updatesResult, overviewResult] = await Promise.allSettled([
    fetchTodayPlan(),
    fetchDrafts(),
    fetchTemplateUpdates(),
    fetchSkillOverview(),
  ])
  if (planResult.status === 'fulfilled') {
    plan.value = planResult.value
  } else {
    const e = planResult.reason
    loadError.value = e instanceof ApiError ? e.message : '今天的计划没有加载出来，请重试'
  }
  drafts.value = draftsResult.status === 'fulfilled' ? draftsResult.value : []
  updates.value = updatesResult.status === 'fulfilled' ? updatesResult.value.length : 0
  checklist.value = overviewResult.status === 'fulfilled' ? overviewResult.value.checklist : null
}

onMounted(load)

// 一个知识点也没有时显示空状态；不能只看计划是否为空，见 TodayPlan.knowledgePointCount
const empty = computed(() => plan.value?.knowledgePointCount === 0)
const next = computed(() => (plan.value ? nextItem(plan.value) : null))
/** 还有核心题没加入时才给必会清单的入口 */
const adoptable = computed(() => (checklist.value && checklist.value.core.notAdded > 0 ? checklist.value : null))
const emptyState = ref<InstanceType<typeof EmptyState> | null>(null)

function start(kpId: number) {
  void router.push(`/study/${kpId}`)
}

// Enter：有下一个就开始学；空状态时是它的主按钮（加入必会清单，或者导入资料）
useShortcut('Enter', () => {
  if (empty.value) {
    emptyState.value?.activate()
  } else if (next.value) {
    start(next.value.kpId)
  }
})

// 每天学几个保存后，新知识的名额变了，重新取计划。取不到时保留原来的计划，不切到出错页面
function onDailyNewSaved() {
  void load()
}

// ---- 我会了（#150，决策 055） ----
// 标为已会后重新取计划：空出的名额由下一道待学补上，规则在后端。底部提示带“撤销”，点错了能马上找回

/** 底部的撤销提示，带上标记的知识点 */
const knownNotice = ref<{ text: string; kpId: number } | null>(null)
const marking = ref(false)

async function markKnown(item: PlanItem) {
  if (marking.value) {
    return
  }
  marking.value = true
  try {
    await markKnownKnowledgePoints([item.kpId])
    knownNotice.value = { text: `已标为已会：${item.title}`, kpId: item.kpId }
    await load()
  } catch (e) {
    ElMessage.error(e instanceof ApiError ? e.message : '没有标记成功，请重试')
  } finally {
    marking.value = false
  }
}

async function undoKnown() {
  const notice = knownNotice.value
  if (!notice) {
    return
  }
  knownNotice.value = null
  try {
    await resumeKnowledgePoints([notice.kpId])
    await load()
  } catch (e) {
    ElMessage.error(e instanceof ApiError ? e.message : '没有撤销成功，可以在知识库恢复')
  }
}
</script>

<template>
  <PageHeader>
    <template #start>
      <span class="date">{{ plan ? formatStudyDate(plan.date) : '' }}</span>
    </template>
  </PageHeader>
  <div v-if="loadError && !plan" class="wg-page-body">
    <section class="load-error" role="alert">
      <p>{{ loadError }}</p>
      <el-button @click="load">重试</el-button>
    </section>
  </div>
  <!-- 加载中用骨架占位，不用全屏转圈（ui.md 第 7 节） -->
  <div v-else-if="!plan" class="wg-page-body today" aria-busy="true">
    <div class="main">
      <el-skeleton class="skeleton-panel" :rows="4" animated />
      <el-skeleton class="skeleton-panel" :rows="5" animated />
    </div>
    <div class="side">
      <el-skeleton class="skeleton-panel" :rows="5" animated />
    </div>
  </div>
  <div v-else-if="empty" class="wg-page-body today">
    <EmptyState
      ref="emptyState"
      :drafts="drafts"
      :checklist="adoptable"
      :daily-new-limit="plan.dailyNewLimit"
      @saved="onDailyNewSaved"
    />
  </div>
  <div v-else class="wg-page-body today">
    <main class="main">
      <OverviewPanel :plan="plan" @start="start" />
      <ChecklistBar v-if="adoptable" :checklist="adoptable" />
      <PendingBanner :drafts="drafts" :updates="updates" />
      <div class="lists">
        <PlanList
          class="new-list"
          title="新学"
          :completed="plan.completed.filter((c) => c.firstReview)"
          :pending="plan.newItems"
          :next-kp-id="next?.kpId"
          empty-text="今天没有新知识"
          can-mark-known
          @mark-known="markKnown"
        />
        <PlanList
          class="review-list"
          title="复习"
          :completed="plan.completed.filter((c) => !c.firstReview)"
          :pending="plan.reviews"
          :next-kp-id="next?.kpId"
          empty-text="今天没有到期的复习"
        />
      </div>
    </main>
    <aside class="side">
      <UpcomingPanel :days="plan.upcomingReviews" :daily-new-limit="plan.dailyNewLimit" @saved="onDailyNewSaved" />
      <StudyTimePanel
        :today-minutes="plan.studiedMinutesToday"
        :week-minutes="plan.studiedMinutesThisWeek"
        :streak="plan.currentStreak"
      />
    </aside>
  </div>
  <UndoToast :notice="knownNotice" @undo="undoKnown" @close="knownNotice = null" />
</template>

<style scoped>
.date {
  color: var(--wg-text-muted);
  font-size: 15px;
}

.today {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-start;
  gap: 28px;
  padding-top: 32px;
}

.main {
  flex: 999 1 620px;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 20px;
}

.side {
  flex: 1 1 320px;
  max-width: 400px;
  display: flex;
  flex-direction: column;
  gap: 20px;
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

.skeleton-panel {
  padding: 28px;
  border: 1px solid var(--wg-border);
  border-radius: var(--wg-radius-panel);
}

.lists {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-start;
  gap: 20px;
}

.new-list {
  flex: 1 1 320px;
}

.review-list {
  flex: 1.4 1 400px;
}

/* 窄屏：右侧栏换到主列下方，撑满宽度 */
@media (max-width: 980px) {
  .side {
    max-width: none;
  }
}

@media (max-width: 600px) {
  .today {
    padding-top: 20px;
  }

  .main {
    flex-basis: 100%;
  }

  .new-list,
  .review-list {
    flex-basis: 100%;
  }
}
</style>
