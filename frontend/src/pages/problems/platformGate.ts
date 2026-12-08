/**
 * WP77:题库页平台门控纯函数(独立于组件,可单测)——门控翻转:
 * 平台可见性由 anonymousBrowse 能力决定(题目列表+题面两层均匿名可取),
 * 与登录态无关;全未登录回落语义已删除。
 * 注:[filterPlatformsByAuth] 仍被竞赛页消费(其登录门控留后续需求,spec 4.5)。
 */

import type { AuthStatusItem, PlatformSummary } from '../../lib/api'

/**
 * 默认优先平台 id(力扣中国)。取 /api/platforms 实际返回值
 * (LeetCodeVariant.kt: LEETCODE_CN(PlatformId("leetcodecn"))),勿写成 leetcode-cn。
 */
export const FALLBACK_PLATFORM_ID = 'leetcodecn'

/** 已登录平台内连接:authItems 中 loggedIn=true 的平台才保留(保持原顺序)。 */
export function filterPlatformsByAuth(
  platforms: PlatformSummary[],
  authItems: AuthStatusItem[],
): PlatformSummary[] {
  const loggedIn = new Set(
    authItems.filter((item) => item.loggedIn).map((item) => item.platform),
  )
  return platforms.filter((platform) => loggedIn.has(platform.id))
}

/** 可见平台(WP77 门控翻转):anonymousBrowse===true 的平台,与登录态无关。 */
export function filterAnonymousPlatforms(
  platforms: PlatformSummary[],
): PlatformSummary[] {
  return platforms.filter((platform) => platform.anonymousBrowse === true)
}

/** 默认选中平台:显式优先力扣中国,无则取第一项(不依赖声明顺序);全空回落力扣中国。 */
export function pickDefaultPlatform(visible: PlatformSummary[]): string {
  const cn = visible.find((entry) => entry.id === FALLBACK_PLATFORM_ID)
  return cn?.id ?? visible[0]?.id ?? FALLBACK_PLATFORM_ID
}

/** 判定是否为力扣系平台(国际站或力扣中国)。 */
export function isLeetCodeFamily(platformId: string): boolean {
  return platformId === 'leetcode' || platformId === 'leetcodecn'
}
