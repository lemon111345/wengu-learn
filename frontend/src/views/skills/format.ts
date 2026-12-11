// 技能页上的数量文字（ui.md 5.14）
import type { SkillProgress } from '@/api/skills'
import { skillStatusLabels, skillStatusOrder } from '@/utils/labels'

/** 一道题都没有：只收录的也没有 */
export function isEmpty(progress: SkillProgress): boolean {
  return progress.total === 0 && progress.counts.RECORD_ONLY === 0
}

/**
 * 技能条后面的文字，如“你的 23 个 · 牢固 1 · 没学 22 · 只收录 2”。数量为 0 的状态不写。
 * 总数不含只收录的，所以只收录单独写在最后；只有只收录的题时不写总数。
 * 每一项内部用不换行空格，窄的时候只在“·”前后换行，不会把状态和数字拆开。
 *
 * @param total 总数怎么写：技能列表写“你的 N 个”，主题的节标题写“N 道”
 */
export function progressText(progress: SkillProgress, total: (n: number) => string): string {
  if (isEmpty(progress)) {
    return '还没有'
  }
  const { counts } = progress
  const parts = skillStatusOrder.filter((s) => counts[s] > 0).map((s) => `${skillStatusLabels[s]} ${counts[s]}`)
  if (progress.total > 0) {
    parts.unshift(total(progress.total))
  }
  if (counts.RECORD_ONLY > 0) {
    parts.push(`${skillStatusLabels.RECORD_ONLY} ${counts.RECORD_ONLY}`)
  }
  return parts.map((part) => part.replaceAll(' ', '\u00a0')).join(' · ')
}
