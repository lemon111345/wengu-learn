// 技能图谱（#140，决策 049）：官方内容，所有用户相同
import { get } from './http'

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
