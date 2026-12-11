<script setup lang="ts">
// 掌握程度的色点（ui.md 2.1、3）：学过的和待学是实心圆，已会、暂停、只收录是空心圆
import type { Mastery } from '@/api/knowledgePoints'
import LevelDot from '@/components/LevelDot.vue'
import { masteryDots } from '@/utils/labels'

defineProps<{ mastery: Mastery }>()
</script>

<template>
  <LevelDot :dot="masteryDots[mastery]" />
</template>
