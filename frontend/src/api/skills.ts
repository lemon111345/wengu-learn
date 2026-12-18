// 技能图谱（#140，决策 049）：官方内容，所有用户相同。后半部分是技能页的统计（#141），每个用户不同
import { get, post } from './http'
import type { KnowledgePointType } from './types'

/** 档位，对应后端的 Tier */
export type Tier = 'REQUIRED' | 'COMMON' | 'BONUS'

export interface Topic {
  slug: string
  name: string
  description: string
}

export interface Skill {
  slug: string
  name: string
  /** 所属领域，只用来分组显示 */
  domain: string
  tier: Tier
  description: string
  /** 第一个是“总览”（决策 056） */
  topics: Topic[]
}

export interface SkillGraph {
  slug: string
  name: string
  /** 按图谱文件里的顺序 */
  skills: Skill[]
}

export function fetchSkillGraph() {
  return get<SkillGraph>('/api/skill-graph')
}

// ---- 技能页（#141，决策 059）：统计和分组都由后端算好，这里只显示 ----

/** 技能页上一个知识点的状态，对应后端的 SkillStatus。只收录的不算进总数 */
export type SkillStatus = 'SOLID' | 'KNOWN' | 'LEARNED' | 'DIMMED' | 'NEW' | 'RECORD_ONLY'

/** 一组知识点各状态的数量 */
export interface SkillProgress {
  /** 参与调度的数量，不含只收录的 */
  total: number
  /** 六种都有，没有的为 0 */
  counts: Record<SkillStatus, number>
}

/**
 * 一组官方核心题（主问、追问）学到哪了（决策 061 第 7 节）。和只数你自己的题的 progress 分开给
 */
export interface CoreProgress {
  /** 加入过的用你那道题的状态，没加入的算没学 */
  progress: SkillProgress
  /** 几道还没加入 */
  notAdded: number
}

/** 必会清单：必会技能的核心题合起来，不含不考虑的技能 */
export interface Checklist {
  core: CoreProgress
  /** 清单包括几个技能 */
  skillCount: number
  /** 其中几个已经有官方题。官方题是一个技能一个技能写的，没写全时页面要写明 */
  coveredCount: number
  /** 按最近的速度还要多久；开始学习不满 7 天、最近没有新学、都学过了时为 null */
  pace: Pace | null
}

/** 按最近的实际速度，没学的核心题还要多久学完（决策 062 第 5 节） */
export interface Pace {
  /** 按最近几个学习日算，含今天 */
  days: number
  /** 这几天新学了几个 */
  learned: number
  /** 大约还要几天 */
  daysLeft: number
}

export interface SkillRow {
  /** 技能 slug、project 或 other */
  slug: string
  name: string
  /** 项目经历、其他没有 */
  domain: string | null
  /** 你的题 */
  progress: SkillProgress
  /** 官方核心题；这个技能还没有官方题时为 null，项目经历、其他始终为 null */
  core: CoreProgress | null
}

export interface SkillOverview {
  graphName: string
  /** 全部知识点，包括还没分技能的和不考虑的技能里的 */
  progress: SkillProgress
  /** 分在几个官方技能里 */
  skillCount: number
  /** 还没有官方题时为 null，汇总照旧显示你的知识点 */
  checklist: Checklist | null
  /** 必会、常考、加分，不含不考虑的技能 */
  tiers: { tier: Tier; skills: SkillRow[] }[]
  project: SkillRow
  other: SkillRow
  ignored: SkillRow[]
}

export interface SkillItem {
  id: number
  title: string
  type: KnowledgePointType
  status: SkillStatus
}

/** 官方题的深度（决策 056）：主问、追问是核心题，深挖只列出不计数 */
export type Depth = 'MAIN' | 'FOLLOW_UP' | 'DEEP'

/** 官方题的审核状态：DRAFT 还没有人工审核，REVIEWED 作者核对过，EXPERT_REVIEWED 有经验的工程师审过 */
export type TemplateStatus = 'DRAFT' | 'REVIEWED' | 'EXPERT_REVIEWED'

/** 一道官方题，始终在官方给它定的主题里 */
export interface TemplateItem {
  slug: string
  /** 官方的标题，你那道的可能不一样 */
  title: string
  type: KnowledgePointType
  depth: Depth
  /** 对应你的哪道题，状态看它；没加入时为 null */
  kp: SkillItem | null
  /** 对应的那道题就放在这一节、算在这一节的数量里。被你改到别处时为 false，它列在你放的那一节的 items 里 */
  inSection: boolean
  status: TemplateStatus
}

export interface SkillSection {
  /** 主题 slug；none 是“没分主题”；项目经历、其他不分主题，为 null */
  slug: string | null
  name: string | null
  description: string | null
  /** 你放在这一节的题，包括对应着官方题的；没加入的官方题不算 */
  progress: SkillProgress
  /** 官方题，包括深挖和没加入的，按文件里的顺序 */
  templates: TemplateItem[]
  /** 你自己的题：放在这一节、没有显示在 templates 里的 */
  items: SkillItem[]
}

export interface SkillDetail {
  slug: string
  name: string
  /** 项目经历、其他没有领域、档位和说明 */
  domain: string | null
  tier: Tier | null
  description: string | null
  ignored: boolean
  /** 你的题 */
  progress: SkillProgress
  /** 官方核心题；没有官方题时为 null */
  core: CoreProgress | null
  sections: SkillSection[]
}

// ---- 技能图（决策 060）：位置、点亮、连通都由后端给出，这里只画 ----

/** 主题的状态，对应后端的 TopicState。PARTIAL 是学了一部分，LIT 是都学过，DIMMED 是都学过但有变暗的 */
export type TopicState = 'EMPTY' | 'NEW' | 'PARTIAL' | 'LIT' | 'SOLID' | 'DIMMED'

/** 外圈的一段。项目经历不分主题，只有一段，slug 和 name 为 null */
export interface MapTopic {
  slug: string | null
  name: string | null
  progress: SkillProgress
  state: TopicState
}

/** 图上的一个圆：官方技能或项目经历 */
export interface MapNode {
  slug: string
  name: string
  /** 主干上的上级，只决定画在哪里 */
  parent: string | null
  /** 第几列，从 0 开始；上级在下级的正中，可能是 0.5 这样的 */
  column: number
  row: number
  ignored: boolean
  progress: SkillProgress
  /** 有题的主题全都点亮了 */
  lit: boolean
  /** 和上级之间的线点亮 */
  connected: boolean
  topics: MapTopic[]
}

export interface TopicRef {
  skillSlug: string
  skillName: string
  slug: string
  name: string
}

/** 两个主题相通的地方，不分先后 */
export interface MapLink {
  from: TopicRef
  to: TopicRef
  why: string
  /** 两头都点亮了 */
  connected: boolean
}

export interface SkillMap {
  graphName: string
  /** 全部知识点，和列表的汇总相同 */
  progress: SkillProgress
  litTopics: number
  topicCount: number
  nodes: MapNode[]
  /** 没对上官方技能的，图上没有位置 */
  other: SkillProgress
  links: MapLink[]
  nearlyLit: { topic: TopicRef; remaining: number }[]
}

export function fetchSkillMap() {
  return get<SkillMap>('/api/skills/map')
}

export function fetchSkillOverview() {
  return get<SkillOverview>('/api/skills')
}

/** 题库里的一个技能（#198，决策 065） */
export interface BankSkill {
  slug: string
  name: string
  domain: string
  /** 用户标了不考虑：不在必会清单里，但它的题照样能加入 */
  ignored: boolean
  /** 核心题加入和学到哪了；这个技能还没有官方题时为 null */
  core: CoreProgress | null
  /** 深挖题几道，只在技能详情里列出，还不能加入 */
  deepCount: number
  /** 前几道主问的标题，按推荐的学习顺序；没有官方题时为空 */
  preview: string[]
}

/** 题库页：官方题按档位、技能列出来 */
export interface SkillBank {
  graphName: string
  /** 看得到的官方题一共几道，含深挖 */
  templateCount: number
  /** 和技能页的一样；一道官方题都没有时为 null */
  checklist: Checklist | null
  /** 必会、常考、加分三组，不考虑的技能也在 */
  tiers: { tier: Tier; skills: BankSkill[] }[]
}

export function fetchSkillBank() {
  return get<SkillBank>('/api/skills/bank')
}

export function fetchSkillDetail(slug: string) {
  return get<SkillDetail>(`/api/skills/${encodeURIComponent(slug)}`)
}

/** 不考虑这个技能：移到技能页最下面，知识点不动 */
export function ignoreSkill(slug: string) {
  return post<null>(`/api/skills/${encodeURIComponent(slug)}/ignore`)
}

export function restoreSkill(slug: string) {
  return post<null>(`/api/skills/${encodeURIComponent(slug)}/restore`)
}
