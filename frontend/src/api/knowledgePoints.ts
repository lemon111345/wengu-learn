// 知识库：列表、详情（#50，决策 030）和对知识点的操作（#25，决策 029）
import { get, patch, post } from './http'
import type { KnowledgePointType, Rating } from './types'

/** 掌握程度，对应后端的 Mastery。学过的按 FSRS 稳定性分四档，另有待学、已会（#150）、暂停、只收录 */
export type Mastery = 'SOLID' | 'FAMILIAR' | 'FAIR' | 'SHAKY' | 'NEW' | 'KNOWN' | 'SUSPENDED' | 'RECORD_ONLY'

/**
 * 知识点的主技能（#140，决策 057）：官方技能的 slug、project（项目经历）、other（其他），
 * 还没分时为 unclassified。unclassified 只能用来筛选，不能改成它
 */
export type SkillValue = string

/** 谁分的技能：模型、用户、规则（个人经历归项目经历）、官方题；还没分时为 null */
export type SkillSource = 'AI' | 'USER' | 'RULE' | 'TEMPLATE'

/**
 * 主技能下的主题（#157，决策 058）：主题 slug、none（没分主题）、unclassified（还没分）。
 * 主技能不是官方技能（项目经历、其他、还没分技能）时为 null。unclassified 不能改成它
 */
export type TopicValue = string

/** 谁分的主题：模型、用户、官方题 */
export type TopicSource = 'AI' | 'USER' | 'TEMPLATE'

export type LibrarySort = 'ORDER' | 'MASTERY' | 'NEXT_REVIEW'
export type SortDirection = 'ASC' | 'DESC'

/** 下次复习：学习日和距今天几个学习日（1 是明天，0 或负数是已经到期） */
export interface NextReview {
  date: string
  days: number
}

export interface LibraryItem {
  id: number
  title: string
  type: KnowledgePointType
  mastery: Mastery
  /** 只有学过的才有 */
  nextReview: NextReview | null
  skill: SkillValue
}

export interface LibraryView {
  /** 全部知识点数，即“共 Y 个” */
  total: number
  /** 各掌握程度的数量，随技能和类型筛选变化，不随掌握程度筛选变化 */
  counts: Record<Mastery, number>
  /** 几种筛选都生效、已排好序 */
  items: LibraryItem[]
}

export interface LibraryQuery {
  mastery: Mastery | null
  type: KnowledgePointType | null
  skill: SkillValue | null
  sort: LibrarySort
  direction: SortDirection
}

export interface StudyRecord {
  /** 学习日 */
  date: string
  firstReview: boolean
  rating: Rating
  ratingAi: Rating | null
  /** 来自被合并的知识点时为它的标题 */
  mergedFrom: string | null
  /** 那次学习的会话，点开回顾；没有时为 null */
  sessionId: number | null
}

export interface SourceRef {
  sourceId: number
  name: string
  /** 题号；去重时补关联的材料没有题号，源码也没有 */
  questionIds: number[]
  /** 源码材料中依据的文件路径（#90），去重后保持顺序；题目材料为 null */
  files: string[] | null
}

export interface KnowledgePointDetail {
  id: number
  title: string
  type: KnowledgePointType
  status: 'ACTIVE' | 'SUSPENDED' | 'KNOWN'
  mastery: Mastery
  nextReview: NextReview | null
  summary: string
  /** AI 写的要点原文，“恢复 AI 版本”用；不是从草稿来的为 null */
  aiSummary: string | null
  summaryEdited: boolean
  /** 最近的在前，包括并进来的知识点的 */
  reviews: StudyRecord[]
  sources: SourceRef[]
  skill: SkillValue
  skillSource: SkillSource | null
  topic: TopicValue | null
  topicSource: TopicSource | null
}

/** 给知识点分技能和主题的进度（#140、#157，决策 057、058）：同一个任务，先分技能再分主题 */
export interface SkillClassificationStatus {
  /** 还没分技能的知识点数 */
  unclassified: number
  running: boolean
  /** 上一次没分完的原因，没有时为 null；再开始分时清掉 */
  error: string | null
  /** 主技能是官方技能、还没分主题的知识点数 */
  topicUnclassified: number
}

export function fetchLibrary(query: LibraryQuery) {
  const params = new URLSearchParams({ sort: query.sort, direction: query.direction })
  if (query.mastery) {
    params.set('mastery', query.mastery)
  }
  if (query.type) {
    params.set('type', query.type)
  }
  if (query.skill) {
    params.set('skill', query.skill)
  }
  return get<LibraryView>(`/api/knowledge-points?${params}`)
}

export function fetchKnowledgePoint(id: number) {
  return get<KnowledgePointDetail>(`/api/knowledge-points/${id}`)
}

export interface KnowledgePointChanges {
  title?: string
  type?: KnowledgePointType
  summary?: string
  /** 改技能不留修改记录，改后来源为 USER */
  skill?: SkillValue
  /** 主题 slug 或 none，要属于改后的技能。改了技能、不传主题时，后台在新技能里重新选 */
  topic?: TopicValue
}

/** 编辑：只改传了的字段，没有改动时后端什么也不做 */
export function updateKnowledgePoint(
  id: number,
  changes: KnowledgePointChanges,
) {
  return patch<void>(`/api/knowledge-points/${id}`, changes)
}

// 以下都是批量操作：有一个 id 不符合时整批不执行（决策 029）

export function suspendKnowledgePoints(ids: number[]) {
  return post<void>('/api/knowledge-points/suspend', { ids })
}

/** 标为已会（#150，决策 055）：不再学、不再复习，复习进度不动；用 resumeKnowledgePoints 恢复 */
export function markKnownKnowledgePoints(ids: number[]) {
  return post<void>('/api/knowledge-points/mark-known', { ids })
}

/** 恢复复习：暂停的和已会的都恢复 */
export function resumeKnowledgePoints(ids: number[]) {
  return post<void>('/api/knowledge-points/resume', { ids })
}

/** 软删除，可以撤销 */
export function deleteKnowledgePoints(ids: number[]) {
  return post<void>('/api/knowledge-points/delete', { ids })
}

export function restoreKnowledgePoints(ids: number[]) {
  return post<void>('/api/knowledge-points/restore', { ids })
}

/** 打乱待学的顺序，同一道题拆出的保持相邻；不能恢复 */
export function shufflePendingKnowledgePoints() {
  return post<{ count: number }>('/api/knowledge-points/shuffle-pending')
}

/** 合并，不能撤销 */
export function mergeKnowledgePoints(primaryId: number, mergedIds: number[]) {
  return post<void>('/api/knowledge-points/merge', { primaryId, mergedIds })
}

/** 查分技能和主题的进度，不会开始分 */
export function fetchSkillClassification() {
  return get<SkillClassificationStatus>('/api/knowledge-points/skill-classification')
}

/** 在后台给所有还没分的知识点分技能和主题，立刻返回进度；已经在分时不会重复开始 */
export function startSkillClassification() {
  return post<SkillClassificationStatus>('/api/knowledge-points/skill-classification')
}
