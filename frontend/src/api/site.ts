import { get } from './http'

/** 这个网站自己的信息（#192），不需要登录 */
export interface SiteInfo {
  /** ICP 备案号；没有配置时为 null */
  icpNumber: string | null
}

export function fetchSite() {
  return get<SiteInfo>('/api/site')
}
