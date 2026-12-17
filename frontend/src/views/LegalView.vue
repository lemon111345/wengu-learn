<script setup lang="ts">
// 《用户协议》《隐私政策》的占位页，正式文本在上线前补上（M3）
import IcpFooter from '@/components/IcpFooter.vue'

const props = defineProps<{ kind: 'terms' | 'privacy' }>()

const title = props.kind === 'terms' ? '用户协议' : '隐私政策'
</script>

<template>
  <div class="page">
    <main class="legal">
      <h1>{{ title }}</h1>
      <p class="wg-muted">正式文本会在开放使用前补上。</p>
    </main>
    <IcpFooter />
  </div>
</template>

<style scoped>
.page {
  display: flex;
  flex-direction: column;
  min-height: 100vh;
}

.legal {
  flex: 1;
  width: 100%;
  max-width: 760px;
  margin: 0 auto;
  padding: 56px 16px;
  display: flex;
  flex-direction: column;
  gap: 16px;
}

h1 {
  font-size: 26px;
}
</style>
