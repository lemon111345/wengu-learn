<script setup lang="ts">
// 页面底部的 ICP 备案号（#192，ui.md 5.1）：放在没登录也能看到的页面。只有线上版配置了才显示，
// 自部署没有配置，什么都不显示；取不到时也一样，不影响登录
import { ref } from 'vue'
import { fetchSite } from '@/api/site'

const icpNumber = ref<string | null>(null)

fetchSite()
  .then((site) => {
    icpNumber.value = site.icpNumber
  })
  .catch(() => {})
</script>

<template>
  <footer v-if="icpNumber" class="icp">
    <a href="https://beian.miit.gov.cn/" target="_blank" rel="noopener noreferrer">{{ icpNumber }}</a>
  </footer>
</template>

<style scoped>
.icp {
  padding: 12px 16px;
  border-top: 1px solid var(--wg-border);
  text-align: center;
  font-size: 13px;
}

.icp a {
  color: var(--wg-text-muted);
}
</style>
