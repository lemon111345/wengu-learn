// 技能图的尺寸和画线（ui.md 5.14，决策 060）。只有计算，不碰界面。
// 第几列第几行由后端给出，这里换算成像素，再算圆圈、主干和虚线的路径
import type { MapNode, MapTopic } from '@/api/skills'
import { learnedCount } from './format'

export const RADIUS = 38
export const RING_WIDTH = 3
/** 线画到离圆心这么远为止，和外圈之间留一点空 */
export const CLEARANCE = RADIUS + 3

const ROW_HEIGHT = 128
/** 列距跟着窗口变，圆和字的大小不变 */
const MIN_COLUMN_WIDTH = 88
const MAX_COLUMN_WIDTH = 128
/** 最上面一行的圆到画布顶边的距离，留给描边和键盘焦点的圈 */
const PADDING = 6
/** 外圈两段之间的空隙（弧度） */
const RING_GAP = 0.17

export interface Point {
  x: number
  y: number
}

export interface MapSize {
  columnWidth: number
  width: number
  height: number
}

export function mapSize(nodes: MapNode[], available: number): MapSize {
  const columns = Math.max(...nodes.map((n) => n.column)) + 1
  const rows = Math.max(...nodes.map((n) => n.row)) + 1
  const columnWidth = Math.min(MAX_COLUMN_WIDTH, Math.max(MIN_COLUMN_WIDTH, available / columns))
  return {
    columnWidth,
    width: columnWidth * columns,
    height: (rows - 1) * ROW_HEIGHT + 2 * (RADIUS + PADDING),
  }
}

export function centerOf(node: MapNode, size: MapSize): Point {
  return { x: (node.column + 0.5) * size.columnWidth, y: PADDING + RADIUS + node.row * ROW_HEIGHT }
}

/**
 * 右下角（第 3 行起、最右边 3 列）没有圆时，总数和“快点亮了”放在那里，返回它的左上角。
 * 以后加了技能占住了，就返回 null，改放到图的下面。
 */
export function emptyCorner(nodes: MapNode[], size: MapSize): Point | null {
  const firstColumn = Math.max(...nodes.map((n) => n.column)) - 2
  if (nodes.some((n) => n.row >= 2 && n.column > firstColumn - 1)) {
    return null
  }
  return { x: (firstColumn + 0.5) * size.columnWidth - RADIUS, y: PADDING + 2 * ROW_HEIGHT }
}

/**
 * 技能名放不下一行时分两行：有空格就在空格处断（Docker 与部署），否则前三个字一行（计算机 / 网络，分布式 / 理论）
 */
export function nameLines(name: string): string[] {
  // 13px 的字：汉字宽 13，英文平均约 7.5
  const width = [...name].reduce((sum, ch) => sum + (ch > '\u2e7f' ? 13 : 7.5), 0)
  if (width <= 64) {
    return [name]
  }
  const space = name.indexOf(' ')
  return space > 0 ? [name.slice(0, space), name.slice(space + 1)] : [name.slice(0, 3), name.slice(3)]
}

/** 外圈上的一段弧；tone 决定颜色 */
export interface RingPart {
  path: string
  tone: 'base' | 'learned' | 'solid' | 'dimmed'
}

/** 外圈：一段一个主题，从正上方顺时针，没有题的主题不画。没学完的按学过的比例填 */
export function ringParts(node: MapNode, center: Point): RingPart[] {
  const topics = node.topics.filter((t) => t.state !== 'EMPTY')
  const gap = topics.length > 1 ? RING_GAP : 0
  const step = (2 * Math.PI) / topics.length
  return topics.flatMap((topic, i) => {
    const start = i * step + gap / 2
    const end = (i + 1) * step - gap / 2
    const part = (ratio: number, tone: RingPart['tone']) => ({
      path: arc(center, start, start + (end - start) * ratio),
      tone,
    })
    const parts = [part(1, 'base')]
    // 不考虑的技能整圈留灰
    if (!node.ignored) {
      parts.push(...filled(topic).map(([ratio, tone]) => part(ratio, tone)))
    }
    return parts
  })
}

/** 一段里要填几成、什么颜色。后面的盖在前面的上面 */
function filled(topic: MapTopic): [number, RingPart['tone']][] {
  switch (topic.state) {
    case 'LIT':
      return [[1, 'learned']]
    case 'SOLID':
      return [[1, 'solid']]
    case 'DIMMED':
      return [[1, 'dimmed']]
    case 'PARTIAL': {
      const { total, counts } = topic.progress
      const learned = learnedCount(topic.progress)
      const parts: [number, RingPart['tone']][] = []
      if (counts.DIMMED > 0) {
        parts.push([learned / total, 'dimmed'])
      }
      if (learned > counts.DIMMED) {
        parts.push([(learned - counts.DIMMED) / total, 'learned'])
      }
      return parts
    }
    default:
      return []
  }
}

/** 从 start 到 end 的弧（弧度，正上方为 0，顺时针） */
function arc(center: Point, start: number, end: number): string {
  // 起点和终点重合时 SVG 画不出弧，整圈拆成两半
  if (end - start > 2 * Math.PI - 0.01) {
    return `${arc(center, start, start + Math.PI)}${arc(center, start + Math.PI, start + 2 * Math.PI - 0.02)}`
  }
  const at = (angle: number) =>
    `${round(center.x + RADIUS * Math.sin(angle))} ${round(center.y - RADIUS * Math.cos(angle))}`
  return `M${at(start)}A${RADIUS} ${RADIUS} 0 ${end - start > Math.PI ? 1 : 0} 1 ${at(end)}`
}

/** 主干：从上级的底边到下级的顶边，上下两头都是竖直的 */
export function trunkPath(parent: Point, child: Point): string {
  const from = parent.y + CLEARANCE
  const to = child.y - CLEARANCE
  const middle = (from + to) / 2
  return `M${round(parent.x)} ${from}C${round(parent.x)} ${middle} ${round(child.x)} ${middle} ${round(child.x)} ${to}`
}

/** 弧线往一侧鼓出去多少（占两点距离的比例），两侧都试 */
const BENDS = [0, ...[0.1, 0.2, 0.32, 0.45, 0.6, 0.8].flatMap((b) => [b, -b])]

/** 画虚线时要躲开的圆 */
export interface Obstacle {
  center: Point
  /** 也和选中的技能相通。从它后面穿过去，会看成是连着它的，所以更要躲开 */
  related: boolean
}

/**
 * 相通的虚线：试几种弯法，挑一条碰到的东西最少、弯得最小的。躲不开时从圆的后面过去
 *
 * @param corner 右下角放总数的地方（左上角的位置），线也要躲开；没有就是 null
 */
export function linkPath(from: Point, to: Point, obstacles: Obstacle[], corner: Point | null, size: MapSize): string {
  const distance = Math.hypot(to.x - from.x, to.y - from.y)
  const normal = { x: -(to.y - from.y) / distance, y: (to.x - from.x) / distance }
  let best = { cost: Infinity, path: '' }
  for (const bend of BENDS) {
    const control = {
      x: (from.x + to.x) / 2 + normal.x * distance * bend,
      y: (from.y + to.y) / 2 + normal.y * distance * bend,
    }
    // 直线容易和主干重在一起，稍弯的都躲不开时才用
    let cost = bend === 0 ? 6 : Math.abs(bend) * 30
    for (let t = 0.02; t < 1; t += 0.02) {
      const x = (1 - t) ** 2 * from.x + 2 * t * (1 - t) * control.x + t ** 2 * to.x
      const y = (1 - t) ** 2 * from.y + 2 * t * (1 - t) * control.y + t ** 2 * to.y
      // 出了画布，或者压到右下角的文字，比从圆的后面过去更难看
      const outside = x < 0 || x > size.width || y < 0 || y > size.height
      if (outside || (corner && x > corner.x && y > corner.y)) {
        cost += 100
      }
      for (const { center, related } of obstacles) {
        if (Math.hypot(center.x - x, center.y - y) < CLEARANCE) {
          cost += related ? 40 : 10
        }
      }
    }
    if (cost < best.cost) {
      best = {
        cost,
        path: `M${round(from.x)} ${round(from.y)}Q${round(control.x)} ${round(control.y)} ${round(to.x)} ${round(to.y)}`,
      }
    }
  }
  return best.path
}

function round(value: number): number {
  return Math.round(value * 10) / 10
}
