// 加入官方题（#144，决策 061 第 3、6 节）：AI 先判断哪些已经有了，用户确认后才写进知识点。
// 判断要十几秒，发起后返回一次加入，前端轮询它
import { get, post } from './http'
import type { Depth, TemplateStatus } from './skills'
import type { KnowledgePointType } from './types'

/** RUNNING 正在判断，READY 等你确认，FAILED 失败了（重新发起即可），CONFIRMED 已确认 */
export type AdoptionStatus = 'RUNNING' | 'READY' | 'FAILED' | 'CONFIRMED'

/** LINKED 关联到你已有的那道，ADDED 复制成新的知识点，SKIPPED 这次不加入 */
export type AdoptionDecision = 'LINKED' | 'ADDED' | 'SKIPPED'

export interface TemplateSource {
  name: string
  url: string | null
}

/** 一道官方题，对应后端技能文件里的 templates */
export interface OfficialTemplate {
  /** 属于哪个技能 */
  skill: string
  slug: string
  version: number
  status: TemplateStatus
  depth: Depth
  /** 主题的 slug */
  topic: string
  type: KnowledgePointType
  title: string
  /** 要点，一行一条，以“- ”开头 */
  summary: string
  sources: TemplateSource[]
}

export interface AdoptionItem {
  template: OfficialTemplate
  /** 你的题里和它最接近的一道，可以关联到它；没有接近的为 null */
  existing: { id: number; title: string; summary: string } | null
  /** 官方题的要点里，最接近的那道没点到的几条原文 */
  missing: string[]
  /** 确认后怎么处理的；还没确认时为 null */
  decision: AdoptionDecision | null
}

export interface TemplateAdoption {
  id: number
  /** 加入的是哪个技能；null 是整份必会清单 */
  skill: string | null
  status: AdoptionStatus
  /** 失败原因，可以直接显示 */
  error: string | null
  /** 已经有了的，默认关联；判断完之前为空 */
  matched: AdoptionItem[]
  /** 还没有的，默认加入，也可能带着一道接近的；判断完之前为空 */
  added: AdoptionItem[]
  createdAt: string
  confirmedAt: string | null
}

/**
 * 开始判断。同一个范围正在判断时返回那一次；之前没确认的结果会被丢掉。
 *
 * @param skill 技能 slug；null 是整份必会清单
 */
export function startAdoption(skill: string | null) {
  return post<TemplateAdoption>('/api/template-adoptions', { skill })
}

/** 还没确认的（判断中、等你确认、失败的），新的在前 */
export function fetchUnconfirmedAdoptions() {
  return get<TemplateAdoption[]>('/api/template-adoptions')
}

export function fetchAdoption(id: number) {
  return get<TemplateAdoption>(`/api/template-adoptions/${id}`)
}

/**
 * 确认。只传改过的，没传的按默认：已经有了的关联，其余的加入。
 * 判断之后题库或官方题变了的返回 409，要重新判断
 */
export function confirmAdoption(id: number, decisions: Record<string, AdoptionDecision>) {
  return post<TemplateAdoption>(`/api/template-adoptions/${id}/confirm`, { decisions })
}
