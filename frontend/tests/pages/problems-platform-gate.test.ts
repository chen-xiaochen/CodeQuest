/**
 * WP77:题库页平台门控纯函数测试——门控翻转后语义:
 * 可见=anonymousBrowse 过滤(与登录态无关)/默认平台力扣中国显式优先/
 * 无力扣中国取第一项/字段缺省视为不可见。
 */
import { describe, expect, it } from 'vitest'
import {
  FALLBACK_PLATFORM_ID,
  filterAnonymousPlatforms,
  filterPlatformsByAuth,
  isLeetCodeFamily,
  pickDefaultPlatform,
} from '../../src/pages/problems/platformGate'
import type { AuthStatusItem, PlatformSummary } from '../../src/lib/api'

const PLATFORMS: PlatformSummary[] = [
  { id: 'leetcode', displayName: 'LeetCode', anonymousBrowse: false },
  { id: 'leetcodecn', displayName: '力扣', anonymousBrowse: true },
  { id: 'codeforces', displayName: 'Codeforces', anonymousBrowse: true },
  { id: 'atcoder', displayName: 'AtCoder' }, // 字段缺省(WP76 语义=不可匿名浏览)
]

function auth(platform: string, loggedIn: boolean, userId: string | null = null): AuthStatusItem {
  return { platform, loggedIn, userId }
}

describe('platformGate (WP77 门控翻转)', () => {
  it('filterAnonymousPlatforms 仅保留 anonymousBrowse===true 且保持原顺序', () => {
    expect(filterAnonymousPlatforms(PLATFORMS).map((entry) => entry.id)).toEqual([
      'leetcodecn',
      'codeforces',
    ])
  })

  it('filterAnonymousPlatforms 字段缺省(undefined)视为不可见', () => {
    expect(filterAnonymousPlatforms([{ id: 'atcoder', displayName: 'AtCoder' }])).toEqual([])
    expect(filterAnonymousPlatforms([{ id: 'leetcode', displayName: 'LeetCode', anonymousBrowse: false }])).toEqual([])
  })

  it('filterAnonymousPlatforms 空输入返回空数组', () => {
    expect(filterAnonymousPlatforms([])).toEqual([])
  })

  it('pickDefaultPlatform 显式优先力扣中国,不依赖清单顺序', () => {
    // leetcodecn 居末位仍被选中(而非第一项 codeforces)
    const ordered = [PLATFORMS[2], PLATFORMS[0], PLATFORMS[1]]
    expect(pickDefaultPlatform(ordered)).toBe('leetcodecn')
  })

  it('pickDefaultPlatform 无力扣中国时取第一项', () => {
    expect(
      pickDefaultPlatform([{ id: 'codeforces', displayName: 'Codeforces', anonymousBrowse: true }]),
    ).toBe('codeforces')
    expect(
      pickDefaultPlatform([
        { id: 'atcoder', displayName: 'AtCoder', anonymousBrowse: true },
        { id: 'leetcodecn', displayName: '力扣', anonymousBrowse: true },
      ]),
    ).toBe('leetcodecn')
  })

  it('pickDefaultPlatform 全空回落力扣中国(leetcodecn)', () => {
    expect(pickDefaultPlatform([])).toBe(FALLBACK_PLATFORM_ID)
    expect(FALLBACK_PLATFORM_ID).toBe('leetcodecn')
  })

  it('可见集与登录态无关(对照:旧登录门控 filterPlatformsByAuth 随快照变化)', () => {
    // 新语义:同一平台清单,全未登录与全登录下可见集一致
    expect(filterAnonymousPlatforms(PLATFORMS).map((entry) => entry.id)).toEqual([
      'leetcodecn',
      'codeforces',
    ])
    // 旧语义(仅竞赛页仍用):全未登录清空——题库页已不再消费
    const loggedOut = PLATFORMS.map((entry) => auth(entry.id, false))
    expect(filterPlatformsByAuth(PLATFORMS, loggedOut)).toEqual([])
  })

  it('isLeetCodeFamily 仅对 leetcode 与 leetcodecn 返回 true', () => {
    expect(isLeetCodeFamily('leetcode')).toBe(true)
    expect(isLeetCodeFamily('leetcodecn')).toBe(true)
    expect(isLeetCodeFamily('codeforces')).toBe(false)
    expect(isLeetCodeFamily('atcoder')).toBe(false)
  })
})
