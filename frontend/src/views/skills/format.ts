// 技能页上的数量文字（ui.md 5.14）
import type { MapNode, SkillProgress } from '@/api/skills'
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

/** 学过几道：除了没学的都算，包括已会和变暗的 */
export function learnedCount(progress: SkillProgress): number {
  return progress.total - progress.counts.NEW
}

/** 技能图上一个技能的概况，如“点亮 1 / 7 个主题，学过 7 / 33 道”。详情的标题旁和读屏说明都用它 */
export function nodeSummary(node: MapNode): string {
  const { total, counts } = node.progress
  const parts: string[] = []
  // 项目经历不分主题
  const topics = node.topics.filter((t) => t.slug !== null && t.state !== 'EMPTY')
  if (topics.length > 0) {
    const lit = topics.filter((t) => t.state === 'LIT' || t.state === 'SOLID').length
    parts.push(`点亮 ${lit} / ${topics.length} 个主题`)
  }
  if (total > 0) {
    parts.push(`学过 ${learnedCount(node.progress)} / ${total} 道`)
  } else {
    parts.push(counts.RECORD_ONLY > 0 ? `只收录 ${counts.RECORD_ONLY} 道` : '还没有题')
  }
  if (node.ignored) {
    parts.push('已标为不考虑')
  }
  return parts.join('，')
}
