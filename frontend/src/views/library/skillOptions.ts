// 技能下拉框的选项（#140，ui.md 5.9）：筛选和详情共用。官方技能按必会、常考、加分分组，组内按图谱的顺序；
// 后面是项目经历、其他。筛选另有“全部技能”“还没分”，由筛选自己加
import type { SkillValue } from '@/api/knowledgePoints'
import type { SkillGraph, Tier } from '@/api/skills'

export const PROJECT = 'project'
export const OTHER = 'other'
export const UNCLASSIFIED = 'unclassified'
/** 主题：分过了，但选不出（#157，决策 058） */
export const NONE = 'none'

const tierOrder: Tier[] = ['REQUIRED', 'COMMON', 'BONUS']
const tierLabels: Record<Tier, string> = { REQUIRED: '必会', COMMON: '常考', BONUS: '加分' }

export interface SkillOption {
  value: SkillValue
  label: string
}

export interface SkillOptionGroup {
  label: string
  options: SkillOption[]
}

/** 官方技能的分组；没有技能的档位不出现 */
export function skillGroups(graph: SkillGraph): SkillOptionGroup[] {
  return tierOrder
    .map((tier) => ({
      label: tierLabels[tier],
      options: graph.skills.filter((s) => s.tier === tier).map((s) => ({ value: s.slug, label: s.name })),
    }))
    .filter((group) => group.options.length > 0)
}

/** 官方技能之外、能选的两项 */
export const extraSkillOptions: SkillOption[] = [
  { value: PROJECT, label: '项目经历' },
  { value: OTHER, label: '其他' },
]

/**
 * 一个技能的主题选项（#157，ui.md 5.9）：按技能文件的顺序，最后是“没分主题”。
 * 不是官方技能（项目经历、其他、还没分）或图谱还没取到时为 null，没有主题
 */
export function topicOptions(graph: SkillGraph | null, skill: SkillValue): SkillOption[] | null {
  const found = graph?.skills.find((s) => s.slug === skill)
  if (!found) {
    return null
  }
  return [...found.topics.map((t) => ({ value: t.slug, label: t.name })), { value: NONE, label: '没分主题' }]
}

/** 显示用的名字；图谱还没取到时用 slug 兜底 */
export function skillLabel(value: SkillValue, graph: SkillGraph | null): string {
  if (value === UNCLASSIFIED) {
    return '还没分'
  }
  const extra = extraSkillOptions.find((o) => o.value === value)
  return extra?.label ?? graph?.skills.find((s) => s.slug === value)?.name ?? value
}
