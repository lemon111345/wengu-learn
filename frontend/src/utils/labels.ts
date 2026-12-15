// 后端枚举在界面上的名称和颜色
import type { Mastery } from '@/api/knowledgePoints'
import type { Depth, SkillStatus, Tier, TopicState } from '@/api/skills'
import type { KnowledgePointType, Rating } from '@/api/types'

export const typeLabels: Record<KnowledgePointType, string> = {
  CONCEPT: '原子概念',
  COMPARISON: '对比',
  MECHANISM: '原理机制',
  ENUMERATION: '列举',
  TROUBLESHOOTING: '排查实战',
  SYSTEM_DESIGN: '系统设计',
  EXPERIENCE: '个人经历',
}

export const ratingLabels: Record<Rating, string> = {
  AGAIN: '忘了',
  HARD: '困难',
  GOOD: '良好',
  EASY: '简单',
}

/** 评分的色点颜色：和掌握程度共用一条色阶，只用于色点，不用作文字颜色（ui.md 2.1） */
export const ratingColors: Record<Rating, string> = {
  AGAIN: 'var(--wg-level-1)',
  HARD: 'var(--wg-level-2)',
  GOOD: 'var(--wg-level-3)',
  EASY: 'var(--wg-level-4)',
}

/** 掌握程度，按筛选按钮的顺序（ui.md 5.9） */
export const masteryOrder: Mastery[] = ['SOLID', 'FAMILIAR', 'FAIR', 'SHAKY', 'NEW', 'KNOWN', 'SUSPENDED', 'RECORD_ONLY']

export const masteryLabels: Record<Mastery, string> = {
  SOLID: '牢固',
  FAMILIAR: '熟悉',
  FAIR: '一般',
  SHAKY: '生疏',
  NEW: '待学',
  KNOWN: '已会',
  SUSPENDED: '暂停',
  RECORD_ONLY: '只收录',
}

/** 色点的样子：fill 为实心圆的颜色；ring 为空心圆的描边颜色，两者只有一个 */
export interface LevelDotStyle {
  fill?: string
  ring?: string
}

/**
 * 掌握程度的色点：和评分共用一条色阶（ui.md 2.1），已会、暂停、只收录是空心圆。
 * 已会用牢固的颜色画空心：自己说会了，但没经过复习验证（决策 055）
 */
export const masteryDots: Record<Mastery, LevelDotStyle> = {
  SOLID: { fill: 'var(--wg-level-4)' },
  FAMILIAR: { fill: 'var(--wg-level-3)' },
  FAIR: { fill: 'var(--wg-level-2)' },
  SHAKY: { fill: 'var(--wg-level-1)' },
  NEW: { fill: 'var(--wg-level-new)' },
  KNOWN: { ring: 'var(--wg-level-4)' },
  SUSPENDED: { ring: 'var(--wg-level-paused)' },
  RECORD_ONLY: { ring: 'var(--wg-level-new)' },
}

/** 技能的档位（决策 049） */
export const tierLabels: Record<Tier, string> = { REQUIRED: '必会', COMMON: '常考', BONUS: '加分' }

/** 官方题的深度（决策 056） */
export const depthLabels: Record<Depth, string> = { MAIN: '主问', FOLLOW_UP: '追问', DEEP: '深挖' }

/** 技能条上的五种状态，从左到右（ui.md 第 3 节）；只收录的不画在技能条上 */
export const skillStatusOrder: SkillStatus[] = ['SOLID', 'KNOWN', 'LEARNED', 'DIMMED', 'NEW']

export const skillStatusLabels: Record<SkillStatus, string> = {
  SOLID: '牢固',
  KNOWN: '已会',
  LEARNED: '学过',
  DIMMED: '变暗',
  NEW: '没学',
  RECORD_ONLY: '只收录',
}

/** 技能页状态的色点，写法同 masteryDots */
export const skillStatusDots: Record<SkillStatus, LevelDotStyle> = {
  SOLID: { fill: 'var(--wg-level-4)' },
  KNOWN: { ring: 'var(--wg-level-4)' },
  LEARNED: { fill: 'var(--wg-level-3)' },
  DIMMED: { fill: 'var(--wg-level-2)' },
  NEW: { fill: 'var(--wg-level-new)' },
  RECORD_ONLY: { ring: 'var(--wg-level-new)' },
}

/** 技能图上主题的状态（决策 060） */
export const topicStateLabels: Record<TopicState, string> = {
  EMPTY: '还没有题',
  NEW: '没学',
  PARTIAL: '学了一部分',
  LIT: '点亮',
  SOLID: '牢固',
  DIMMED: '变暗',
}
