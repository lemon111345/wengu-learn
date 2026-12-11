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
