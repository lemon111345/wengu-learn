// 技能页上的数量文字（ui.md 5.14）
import type { Checklist, CoreProgress, MapNode, SkillProgress, TemplateStatus } from '@/api/skills'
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

/** 核心题的数量文字，如“核心 12 · 学过 4 · 没学 8”。技能列表的一行和技能详情的“核心题”面板都用它 */
export function coreText(core: CoreProgress): string {
  return progressText(core.progress, (n) => `核心 ${n}`)
}

/** 没加入的官方题算作没学，单独说一句，否则“没学 8”里分不清哪些根本还没加入（决策 061 第 7 节）。全加入了为空 */
export function notAddedText(core: CoreProgress): string {
  return core.notAdded > 0 ? `其中 ${core.notAdded} 道还没加入，算作没学` : ''
}

/**
 * 必会清单下面的灰字。官方题是一个技能一个技能写的，没写全时要写明几个技能有，
 * 否则学完 Redis 的 12 道会以为必会的都学完了（决策 061 第 7 节）
 */
export function checklistText(checklist: Checklist): string {
  const { core, skillCount, coveredCount } = checklist
  const text =
    coveredCount < skillCount
      ? `必会的 ${skillCount} 个技能里，${coveredCount} 个有官方题，核心题共 ${core.progress.total} 道`
      : `必会的 ${skillCount} 个技能里的核心题，共 ${core.progress.total} 道`
  const notAdded = notAddedText(core)
  return notAdded ? `${text}；${notAdded}` : text
}

/** 必会清单还要多久，如“按最近 28 天的速度（新学了 10 个），没学的 46 道大约还要 4 个月”。算不出来时为空 */
export function paceText({ core, pace }: Checklist): string {
  if (!pace) {
    return ''
  }
  // 只是估算，天数多时写成月，免得显得很准
  const left = pace.daysLeft < 60 ? `${pace.daysLeft} 天` : `${Math.round(pace.daysLeft / 30)} 个月`
  return `按最近 ${pace.days} 天的速度（新学了 ${pace.learned} 个），没学的 ${core.progress.counts.NEW} 道大约还要 ${left}`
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

/**
 * 官方题里有没审核过的时，说明来历，让人知道可以怀疑它、改它（决策 061 第 8 节）；都审核过时为 null
 */
export function unreviewedText(templates: { status: TemplateStatus }[]): string | null {
  const drafts = templates.filter((t) => t.status === 'DRAFT').length
  if (drafts === 0) {
    return null
  }
  const which = drafts === templates.length ? '这些官方题由 AI 起草，' : `其中 ${drafts} 道官方题`
  return `${which}还没有人工审核。发现不对的，加入后可以在知识库里改要点。`
}
