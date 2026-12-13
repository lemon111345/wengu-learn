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

export interface SkillRow {
  /** 技能 slug、project 或 other */
  slug: string
  name: string
  /** 项目经历、其他没有 */
  domain: string | null
  progress: SkillProgress
}

export interface SkillOverview {
  graphName: string
  /** 全部知识点，包括还没分技能的和不考虑的技能里的 */
  progress: SkillProgress
  /** 分在几个官方技能里 */
  skillCount: number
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

export interface SkillSection {
  /** 主题 slug；none 是“没分主题”；项目经历、其他不分主题，为 null */
  slug: string | null
  name: string | null
  description: string | null
  progress: SkillProgress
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
  progress: SkillProgress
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
