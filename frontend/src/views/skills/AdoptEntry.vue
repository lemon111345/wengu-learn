<script setup lang="ts">
// 加入官方题的入口（ui.md 5.14“加入核心题”）：技能详情的核心题面板、技能页的必会清单各放一个，
// 今天页也放一个必会清单的（#196），题库页的必会清单和每个技能各一个（#198）。
// 打开时取一次还没确认的加入：在判断、等确认、失败了的，接着那一次；没有的才显示按钮
import { ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { ApiError } from '@/api/http'
import { fetchUnconfirmedAdoptions, startAdoption, type TemplateAdoption } from '@/api/templateAdoptions'

const props = defineProps<{
  /** 技能 slug；null 是整份必会清单 */
  skill: string | null
  /** 还有几道没加入，为 0 时不显示按钮 */
  notAdded: number
  /** 按钮上的字，如“加入核心题” */
  label: string
  /** 从今天页、题库页发起时写上，确认后回到那里；默认回技能页或技能详情 */
  from?: 'today' | 'bank'
  /** 是不是页面上的主按钮 */
  primary?: boolean
}>()

const router = useRouter()
/** 这个范围还没确认的那一次 */
const pending = ref<TemplateAdoption | null>(null)
const busy = ref(false)

const open = (id: number) =>
  void router.push({ path: `/skills/adoptions/${id}`, query: props.from ? { from: props.from } : {} })

async function load() {
  try {
    const all = await fetchUnconfirmedAdoptions()
    pending.value = all.find((a) => a.skill === props.skill) ?? null
  } catch {
    // 取不到就当没有，点按钮时后端会接着正在判断的那一次
    pending.value = null
  }
}

/** 发起（失败了就是重试）。同一个范围正在判断时，后端返回那一次 */
async function start() {
  if (busy.value) {
    return
  }
  busy.value = true
  try {
    open((await startAdoption(props.skill)).id)
  } catch (e) {
    ElMessage.error(e instanceof ApiError ? e.message : '没有开始判断，请重试')
    busy.value = false
  }
}

/** 页面的 Enter 快捷键：有没确认的就打开它，没有就发起 */
function activate() {
  if (pending.value) {
    open(pending.value.id)
  } else if (props.notAdded > 0) {
    void start()
  }
}

defineExpose({ activate })

watch(() => props.skill, load, { immediate: true })
</script>

<template>
  <div v-if="pending?.status === 'FAILED'" class="notice" role="alert">
    <span class="notice-dot" aria-hidden="true"></span>
    <span class="notice-text">判断失败：{{ pending.error }}</span>
    <el-button link type="primary" :disabled="busy" @click="start">重试</el-button>
  </div>
  <p v-else-if="pending?.status === 'RUNNING'" class="state">
    <span class="muted">正在对照你已有的题…</span>
    <el-button link type="primary" @click="open(pending.id)">查看</el-button>
  </p>
  <p v-else-if="pending?.status === 'READY'" class="state">
    <span>判断好了，还没确认</span>
    <el-button type="primary" @click="open(pending.id)">去确认</el-button>
  </p>
  <el-button
    v-else-if="notAdded > 0"
    class="entry"
    :type="primary ? 'primary' : undefined"
    :loading="busy"
    @click="start"
  >
    {{ label }}（{{ notAdded }} 道）<slot />
  </el-button>
</template>

<style scoped>
.state {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px 14px;
  font-size: 14px;
}

.muted {
  color: var(--wg-text-muted);
}

.entry {
  align-self: flex-start;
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
</style>
