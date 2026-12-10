<script setup lang="ts">
// 给知识点分技能的进度（#140，ui.md 5.9，决策 057）。打开页面时先查进度：有没分的、不在分、
// 也没有上次的错误时才请求后台去分；在分的时候每 3 秒取一次，分完通知页面刷新。
// 有错误时显示原因和“重试”，不自动重试：不然每打开一次页面就调一次模型
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { ApiError } from '@/api/http'
import {
  fetchSkillClassification,
  startSkillClassification,
  type SkillClassificationStatus,
} from '@/api/knowledgePoints'

const POLL_INTERVAL = 3000

const emit = defineEmits<{
  /** 这一轮分完了（成功或失败），列表里的技能可能变了 */
  done: []
}>()

const status = ref<SkillClassificationStatus | null>(null)
/** 请求本身失败（网络、未登录等），和分技能失败分开 */
const requestError = ref<string | null>(null)
const starting = ref(false)
let timer: ReturnType<typeof setTimeout> | null = null
let stopped = false

function stopPolling() {
  if (timer !== null) {
    clearTimeout(timer)
    timer = null
  }
}

/** 根据进度决定下一步：在分就过 3 秒再取；从“在分”变成“不在分”时通知页面 */
function apply(next: SkillClassificationStatus) {
  const wasRunning = status.value?.running ?? false
  status.value = next
  requestError.value = null
  if (stopped) {
    return
  }
  if (next.running) {
    timer = setTimeout(poll, POLL_INTERVAL)
  } else if (wasRunning) {
    emit('done')
  }
}

async function poll() {
  stopPolling()
  try {
    apply(await fetchSkillClassification())
  } catch (e) {
    requestError.value = e instanceof ApiError ? e.message : '没有取到分技能的进度'
  }
}

async function start() {
  stopPolling()
  starting.value = true
  try {
    apply(await startSkillClassification())
  } catch (e) {
    requestError.value = e instanceof ApiError ? e.message : '没有开始分技能，请重试'
  } finally {
    starting.value = false
  }
}

onMounted(async () => {
  await poll()
  const s = status.value
  if (s && s.unclassified > 0 && !s.running && s.error === null) {
    await start()
  }
})

onBeforeUnmount(() => {
  stopped = true
  stopPolling()
})
</script>

<template>
  <p v-if="status?.running" class="running">正在给 {{ status.unclassified }} 个知识点分技能…</p>
  <div v-else-if="status?.error || requestError" class="failed" role="alert">
    <span class="dot" aria-hidden="true"></span>
    <span class="text">分技能失败：{{ status?.error ?? requestError }}</span>
    <el-button link type="primary" :loading="starting" @click="start">重试</el-button>
  </div>
</template>

<style scoped>
.running {
  margin: 0;
  color: var(--wg-text-muted);
  font-size: 13px;
}

/* 提示条（ui.md 第 3 节）：warn-soft 底，前面一个 warn 色点，右侧是操作链接 */
.failed {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 14px;
  border-radius: 8px;
  background: var(--wg-warn-soft);
  color: var(--wg-text);
  font-size: 14px;
}

.dot {
  flex: none;
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--wg-warn);
}

.text {
  flex: 1;
}
</style>
