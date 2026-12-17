// 官方题有更新（#189，决策 064）：加入过的官方题之后改了要点，用户决定换成官方的还是保持自己的
import { get, post } from './http'
import type { OfficialTemplate } from './templateAdoptions'
import type { KnowledgePointType } from './types'

/** REPLACE 换成官方现在的标题、类型和要点，KEEP 保持自己的；学习进度都不动 */
export type UpdateDecision = 'REPLACE' | 'KEEP'

export interface TemplateUpdate {
  /** 对应你的哪道题，title、type、summary 是它现在的内容 */
  kpId: number
  title: string
  type: KnowledgePointType
  summary: string
  /** 官方题现在的内容 */
  template: OfficialTemplate
  /** 你加入（或者上次处理）之后的每一版改了什么，从旧到新 */
  changes: string[]
  /** 默认怎么处理：没改过的换成官方的，改过的、本来就是自己的题保持自己的 */
  suggested: UpdateDecision
}

/** 还没处理的更新，没有时为空 */
export function fetchTemplateUpdates() {
  return get<TemplateUpdate[]>('/api/template-updates')
}

/**
 * 确认，返回还剩下的。页面打开之后官方题又改了、或者已经处理过的返回 409，整批都不执行
 *
 * @param items version 是页面上看到的官方题版本
 */
export function confirmTemplateUpdates(items: { kpId: number; version: number; decision: UpdateDecision }[]) {
  return post<TemplateUpdate[]>('/api/template-updates/confirm', { items })
}
