/**
 * WP63:题库页评分呈现——评分列渲染与五档着色(分差/绝对退化/关闭)、
 * 区间本地过滤、列显隐与着色模式 localStorage 持久化、
 * 账号区竞赛分徽标与「刷新评分」(成功重拉/失败 toast/防重入)。
 * WP70:排序扩五档(默认/题号/难度/评分↑/评分↓;题号/难度服务端
 * sortBy 重拉,评分档本地)。
 * WP78(方案 A):排序循环钮改正式下拉;评分设置(显隐/着色/区间)收进
 * 评分设置弹层;账号区竞赛分徽标与刷新评分收进账号弹层——控件进弹层先开后断言;
 * 「隐藏已解决」checkbox 删除(语义由状态第 5 档 NOT_AC 承接,页级用例在
 * problems-page.test.ts)。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import ProblemsApp from '../../src/pages/problems/App.vue'
import { clearUserContestCache, type PlatformSummary } from '../../src/lib/api'
import { resetGlobalBridgeHook } from '../../src/bridge/cq-bridge'

type MockResponse = { status: number; body: unknown }
/** handler 可返回 Promise(挂起可控,用于防重入用例)。 */
type FetchHandler = (url: string) => MockResponse | undefined | Promise<MockResponse | undefined>

let handler: FetchHandler = () => undefined

function jsonResponse(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  })
}

beforeEach(() => {
  handler = () => undefined
  localStorage.clear()
  clearUserContestCache()
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input)
      const result = await handler(url)
      return result ? jsonResponse(result.status, result.body) : jsonResponse(404, { error: 'not-mocked' })
    }),
  )
})

afterEach(() => {
  vi.unstubAllGlobals()
  delete window.cqSend
  window.__cqBridge = undefined
  resetGlobalBridgeHook()
  localStorage.clear()
  clearUserContestCache()
})

/** LC 单平台 + 固定评分行 + 可配置用户竞赛分;计数器记录三类请求。 */
const RATING_ROWS = [
  { remoteId: 'r-mid', title: 'Mid', difficulty: 'Medium', url: 'u2', tags: [], rating: 1800 },
  { remoteId: 'r-low', title: 'Low', difficulty: 'Easy', url: 'u1', tags: [], rating: 1200 },
  { remoteId: 'r-high', title: 'High', difficulty: 'Hard', url: 'u3', tags: [], rating: 2600 },
  { remoteId: 'r-none', title: 'NoRating', difficulty: 'Easy', url: 'u4', tags: [] },
]

function ratingAwareHandler(options: {
  userContest?: { rating: number | null; attendedContestsCount: number | null }
  refresh?: MockResponse
  platforms?: PlatformSummary[]
  counts?: { list?: number; userContest?: number; refresh?: number }
  rows?: Array<Record<string, unknown>>
} = {}): FetchHandler {
  const platforms = options.platforms ?? [{ id: 'leetcode', displayName: 'LeetCode', anonymousBrowse: true }]
  return (url) => {
    if (url.startsWith('/api/platforms')) {
      return { status: 200, body: { platforms } }
    }
    if (url.startsWith('/api/companies') || url.startsWith('/api/favorites')) {
      return { status: 404, body: { error: 'unknown-platform' } }
    }
    if (url.startsWith('/api/problems')) {
      if (options.counts) options.counts.list = (options.counts.list ?? 0) + 1
      return {
        status: 200,
        body: {
          platform: 'leetcode',
          offset: 0,
          limit: 50,
          items: options.rows ?? RATING_ROWS,
          hasMore: false,
        },
      }
    }
    if (url.startsWith('/api/rating/user-contest')) {
      if (options.counts) options.counts.userContest = (options.counts.userContest ?? 0) + 1
      return { status: 200, body: options.userContest ?? { rating: null, attendedContestsCount: null } }
    }
    if (url.startsWith('/api/rating/refresh')) {
      if (options.counts) options.counts.refresh = (options.counts.refresh ?? 0) + 1
      return options.refresh ?? { status: 200, body: { count: 2596, updatedAt: '2026-10-02T00:00:00Z' } }
    }
    return undefined
  }
}

function rowTitles(wrapper: ReturnType<typeof mount>): string[] {
  return wrapper.findAll('.problems__row .problems__title').map((node) => node.text().trim())
}

/** WP78:打开「评分设置」弹层(显隐/着色/区间收进弹层)。 */
async function openSettings(wrapper: ReturnType<typeof mount>): Promise<void> {
  await wrapper.find('.filter-bar__settings .cq-popover__trigger').trigger('click')
}

/** WP78:打开账号弹层(竞赛分徽标/刷新评分收进弹层)。 */
async function openAccountMenu(wrapper: ReturnType<typeof mount>): Promise<void> {
  await wrapper.find('.account-menu .cq-popover__trigger').trigger('click')
}

describe('problems page rating (WP63)', () => {
  it('renders the rating column with diff-tone classes when user contest rating exists', async () => {
    handler = ratingAwareHandler({ userContest: { rating: 1500, attendedContestsCount: 5 } })
    const wrapper = mount(ProblemsApp)
    await flushPromises()

    const cells = wrapper.findAll('.rating-num')
    expect(cells.length).toBe(4)
    // 行序:1800(diff +300 红)/1200(diff -300 绿)/2600(diff +1100 红)/null '-'
    expect(cells[0].classes()).toContain('rating-num--retreat')
    expect(cells[0].text()).toBe('1800')
    expect(cells[1].classes()).toContain('rating-num--instant')
    expect(cells[1].text()).toBe('1200')
    expect(cells[2].classes()).toContain('rating-num--retreat')
    expect(cells[3].text()).toBe('-')
    expect(cells[3].classes()).toEqual(['rating-num'])
    // 行 title 携带档位语义
    expect(cells[1].attributes('title')).toBe('评分 1200(秒杀)')
  })

  it('falls back to absolute tone bands when user contest has no rating', async () => {
    handler = ratingAwareHandler({ userContest: { rating: null, attendedContestsCount: null } })
    const wrapper = mount(ProblemsApp)
    await flushPromises()

    const cells = wrapper.findAll('.rating-num')
    // 绝对档:1200 绿 / 1800 紫(1800-2199)/ 2600 红 / null 不着色
    expect(cells[0].classes()).toContain('rating-num--normal')
    expect(cells[1].classes()).toContain('rating-num--instant')
    expect(cells[2].classes()).toContain('rating-num--retreat')
    expect(cells[3].classes()).toEqual(['rating-num'])
    // 双 null:账号区不显示竞赛分徽标
    expect(wrapper.find('.accounts__rating').exists()).toBe(false)
  })

  it('renders plain values without tone classes when color mode is off (persisted)', async () => {
    localStorage.setItem('cq-problems-rating-color-mode', 'off')
    handler = ratingAwareHandler({ userContest: { rating: 1500, attendedContestsCount: 5 } })
    const wrapper = mount(ProblemsApp)
    await flushPromises()

    expect(wrapper.findAll('.rating-num').every((cell) => cell.classes())).toBeTruthy()
    for (const cell of wrapper.findAll('.rating-num')) {
      expect(cell.classes()).toEqual(['rating-num'])
    }
    // 评分设置弹层内:默认选中「关闭」chip
    await openSettings(wrapper)
    const offChip = wrapper.findAll('.rating-ctrl__chips .rating-chip')[2]
    expect(offChip.classes()).toContain('rating-chip--on')
  })

  it('persists color mode to localStorage when switching chips inside the settings popover', async () => {
    handler = ratingAwareHandler()
    const wrapper = mount(ProblemsApp)
    await flushPromises()
    await openSettings(wrapper)

    await wrapper.findAll('.rating-ctrl__chips .rating-chip')[1].trigger('click')
    expect(localStorage.getItem('cq-problems-rating-color-mode')).toBe('absolute')
    expect(wrapper.findAll('.rating-ctrl__chips .rating-chip')[1].classes()).toContain('rating-chip--on')
  })

  it('hides the rating column when the stored visibility flag is off, and toggling in the settings popover persists back on', async () => {
    localStorage.setItem('cq-problems-rating-column', '0')
    handler = ratingAwareHandler()
    const wrapper = mount(ProblemsApp)
    await flushPromises()

    expect(wrapper.find('.rating-num').exists()).toBe(false)
    await openSettings(wrapper)
    // 列隐藏:着色 chips 与区间输入不渲染
    expect(wrapper.find('.rating-ctrl__chips').exists()).toBe(false)
    expect(wrapper.find('input[type="number"]').exists()).toBe(false)

    await wrapper.find('.filter-bar__settings input[type="checkbox"]').setValue(true)
    expect(wrapper.findAll('.rating-num').length).toBe(4)
    expect(localStorage.getItem('cq-problems-rating-column')).toBe('1')
  })

  it('filters loaded rows by rating range locally without refetching, and clears to restore', async () => {
    const counts = { list: 0 }
    handler = ratingAwareHandler({ counts })
    const wrapper = mount(ProblemsApp)
    await flushPromises()
    const callsAfterLoad = counts.list

    expect(wrapper.find('.filter-note').exists()).toBe(false)
    await openSettings(wrapper)
    const inputs = wrapper.findAll('input[type="number"]')
    expect(inputs.length).toBe(2)

    await inputs[0].setValue('1500')
    expect(rowTitles(wrapper)).toEqual(['Mid', 'High'])
    expect(wrapper.find('.filter-note').text()).toContain('已加载条目')

    await inputs[1].setValue('2000')
    expect(rowTitles(wrapper)).toEqual(['Mid'])

    // 清空恢复全部
    await inputs[0].setValue('')
    await inputs[1].setValue('')
    expect(rowTitles(wrapper)).toEqual(['Mid', 'Low', 'High', 'NoRating'])
    expect(wrapper.find('.filter-note').exists()).toBe(false)

    // 本地过滤全程零新列表请求
    expect(counts.list).toBe(callsAfterLoad)
  })

  it('sort dropdown: id/difficulty reload with sortBy; rating modes local only', async () => {
    const counts = { list: 0 }
    const urls: string[] = []
    const base = ratingAwareHandler({ counts })
    handler = (url) => {
      if (url.startsWith('/api/problems')) urls.push(url)
      return base(url)
    }
    const wrapper = mount(ProblemsApp)
    await flushPromises()
    const callsAfterLoad = counts.list
    expect(urls[urls.length - 1]).not.toContain('sortBy=')

    const sortSelect = () => wrapper.find('.filter-bar__sort select')
    expect((sortSelect().element as HTMLSelectElement).value).toBe('')

    // → 题号:服务端档,reload 带 sortBy=id
    await sortSelect().setValue('id')
    await flushPromises()
    expect((sortSelect().element as HTMLSelectElement).value).toBe('id')
    expect(counts.list).toBe(callsAfterLoad + 1)
    expect(urls[urls.length - 1]).toContain('sortBy=id')

    // → 难度:换服务端档,reload 带 sortBy=difficulty(评分档提示未激活)
    await sortSelect().setValue('difficulty')
    await flushPromises()
    expect(counts.list).toBe(callsAfterLoad + 2)
    expect(urls[urls.length - 1]).toContain('sortBy=difficulty')
    expect(wrapper.find('.filter-bar__sort-note').exists()).toBe(false)

    // → 评分↑:离开服务端档,reload 不带 sortBy;本地排序生效,下拉旁常驻「仅已加载」小字
    await sortSelect().setValue('rating-asc')
    await flushPromises()
    expect((sortSelect().element as HTMLSelectElement).value).toBe('rating-asc')
    expect(wrapper.find('.filter-bar__sort-note').text()).toContain('仅对已加载条目生效')
    expect(counts.list).toBe(callsAfterLoad + 3)
    expect(urls[urls.length - 1]).not.toContain('sortBy=')
    expect(rowTitles(wrapper)).toEqual(['Low', 'Mid', 'High', 'NoRating'])

    // → 评分↓:评分档间切换纯本地,零新请求,无分题恒沉底
    await sortSelect().setValue('rating-desc')
    await flushPromises()
    expect(counts.list).toBe(callsAfterLoad + 3)
    expect(rowTitles(wrapper)).toEqual(['High', 'Mid', 'Low', 'NoRating'])

    // → 默认:评分档回默认同样纯本地,常驻小字随档位消失
    await sortSelect().setValue('')
    await flushPromises()
    expect((sortSelect().element as HTMLSelectElement).value).toBe('')
    expect(counts.list).toBe(callsAfterLoad + 3)
    expect(rowTitles(wrapper)).toEqual(['Mid', 'Low', 'High', 'NoRating'])
    expect(wrapper.find('.filter-bar__sort-note').exists()).toBe(false)
  })

  it('favorite mode: id/difficulty options disabled; entering favorite resets sort to 默认 without sortBy', async () => {
    const counts = { list: 0 }
    const urls: string[] = []
    const base = ratingAwareHandler({ counts })
    handler = (url) => {
      if (url.startsWith('/api/favorites')) {
        return {
          status: 200,
          body: {
            platform: 'leetcode',
            studyPlans: [{ slug: 'plan-a', name: '计划A' }],
            myFavorites: [],
          },
        }
      }
      if (url.startsWith('/api/problems')) urls.push(url)
      return base(url)
    }
    const wrapper = mount(ProblemsApp)
    await flushPromises()
    const callsAfterLoad = counts.list

    // 普通模式先切到题号档(服务端)
    const sortSelect = () => wrapper.find('.filter-bar__sort select')
    await sortSelect().setValue('id')
    await flushPromises()
    expect(urls[urls.length - 1]).toContain('sortBy=id')

    // 选题单(WP78 筛选行第 4 个 select:平台/状态/难度/题单)→ 排序档重置默认,重拉不带 sortBy
    await wrapper.findAll('select')[3].setValue('plan-a')
    await flushPromises()
    expect((sortSelect().element as HTMLSelectElement).value).toBe('')
    expect(counts.list).toBe(callsAfterLoad + 2)
    expect(urls[urls.length - 1]).toContain('favorite=plan-a')
    expect(urls[urls.length - 1]).not.toContain('sortBy=')

    // 题单模式:题号/难度档 disabled(禁用而非隐藏),评分档本地可用零新请求
    const optionDisabled = (value: string): boolean =>
      sortSelect()
        .findAll('option')
        .some((option) => option.attributes('value') === value && option.attributes('disabled') !== undefined)
    expect(optionDisabled('id')).toBe(true)
    expect(optionDisabled('difficulty')).toBe(true)
    expect(optionDisabled('rating-asc')).toBe(false)

    await sortSelect().setValue('rating-asc')
    await flushPromises()
    expect(rowTitles(wrapper)).toEqual(['Low', 'Mid', 'High', 'NoRating'])
    expect(counts.list).toBe(callsAfterLoad + 2)
  })

  it('resets sort to 默认 on platform switch', async () => {
    const urls: string[] = []
    const base = ratingAwareHandler({
      platforms: [
        { id: 'leetcode', displayName: 'LeetCode', anonymousBrowse: true },
        { id: 'leetcodecn', displayName: '力扣', anonymousBrowse: true },
      ],
    })
    handler = (url) => {
      if (url.startsWith('/api/problems')) urls.push(url)
      return base(url)
    }
    const wrapper = mount(ProblemsApp)
    await flushPromises()

    const sortSelect = () => wrapper.find('.filter-bar__sort select')
    await sortSelect().setValue('id')
    await flushPromises()
    expect(urls[urls.length - 1]).toContain('sortBy=id')

    await wrapper.findAll('select')[0].setValue('leetcodecn')
    await flushPromises()
    expect((sortSelect().element as HTMLSelectElement).value).toBe('')
    expect(urls[urls.length - 1]).not.toContain('sortBy=')
  })

  it('shows the contest rating badge on the current platform account row inside the account popover', async () => {
    handler = ratingAwareHandler({
      platforms: [
        { id: 'leetcode', displayName: 'LeetCode', anonymousBrowse: true },
        { id: 'leetcodecn', displayName: '力扣', anonymousBrowse: true },
      ],
      userContest: { rating: 1567.5, attendedContestsCount: 12 },
    })
    const wrapper = mount(ProblemsApp)
    await flushPromises()
    await openAccountMenu(wrapper)

    const badge = wrapper.find('.accounts__rating')
    expect(badge.exists()).toBe(true)
    expect(badge.text()).toBe('竞赛分 1568')
    // 徽标只出现在当前平台(WP77 起默认力扣中国)行
    expect(wrapper.findAll('.accounts__rating').length).toBe(1)
  })

  it('refetches user contest on platform switch (session cache invalidated per switch)', async () => {
    const counts = { userContest: 0 }
    handler = ratingAwareHandler({
      platforms: [
        { id: 'leetcode', displayName: 'LeetCode', anonymousBrowse: true },
        { id: 'leetcodecn', displayName: '力扣', anonymousBrowse: true },
      ],
      userContest: { rating: 1800, attendedContestsCount: 3 },
      counts,
    })
    const wrapper = mount(ProblemsApp)
    await flushPromises()
    await openAccountMenu(wrapper)
    expect(counts.userContest).toBe(1)

    // 切平台:竞赛分缓存随平台切换失效,重拉(WP77:默认平台已显式为力扣中国,先切 leetcode)
    await wrapper.findAll('select')[0].setValue('leetcode')
    await flushPromises()
    expect(counts.userContest).toBe(2)
    expect(wrapper.find('.accounts__rating').text()).toBe('竞赛分 1800')

    // 切回:同样重拉(单槽缓存,平台切换即失效)
    await wrapper.findAll('select')[0].setValue('leetcodecn')
    await flushPromises()
    expect(counts.userContest).toBe(3)
  })

  it('refreshes ratings: toast + user-contest cache cleared + list refetched', async () => {
    const counts = { list: 0, userContest: 0, refresh: 0 }
    handler = ratingAwareHandler({
      userContest: { rating: 1500, attendedContestsCount: 5 },
      counts,
    })
    const wrapper = mount(ProblemsApp)
    await flushPromises()
    await openAccountMenu(wrapper)
    expect(counts.list).toBe(1)
    expect(counts.userContest).toBe(1)

    await wrapper.find('.accounts__refresh').trigger('click')
    await flushPromises()

    expect(counts.refresh).toBe(1)
    expect(counts.list).toBe(2)
    expect(counts.userContest).toBe(2)
    const toast = wrapper.find('.toast')
    expect(toast.classes()).toContain('toast--ok')
    expect(toast.text()).toContain('2596')
    expect(wrapper.find('.accounts__refresh').attributes('disabled')).toBeUndefined()
  })

  it('shows an error toast with the backend message when refresh fails, without reloading', async () => {
    const counts = { list: 0, refresh: 0 }
    handler = ratingAwareHandler({
      refresh: { status: 502, body: { error: 'refresh-failed', message: 'zerotrac down' } },
      counts,
    })
    const wrapper = mount(ProblemsApp)
    await flushPromises()
    await openAccountMenu(wrapper)
    expect(counts.list).toBe(1)

    await wrapper.find('.accounts__refresh').trigger('click')
    await flushPromises()

    const toast = wrapper.find('.toast')
    expect(toast.classes()).toContain('toast--error')
    expect(toast.text()).toContain('zerotrac down')
    expect(counts.list).toBe(1)
  })

  it('guards against re-entry while a refresh is pending', async () => {
    let releaseRefresh: (() => void) | null = null
    const base = ratingAwareHandler({ counts: { refresh: 0 } })
    handler = async (url) => {
      if (url.startsWith('/api/rating/refresh')) {
        await new Promise<void>((resolve) => {
          releaseRefresh = resolve
        })
      }
      return base(url)
    }
    const wrapper = mount(ProblemsApp)
    await flushPromises()
    await openAccountMenu(wrapper)

    await wrapper.find('.accounts__refresh').trigger('click')
    await flushPromises()

    // 挂起期间:按钮禁用 + 进行中文案,无 toast
    const pending = wrapper.find('.accounts__refresh')
    expect(pending.attributes('disabled')).toBeDefined()
    expect(pending.text()).toContain('刷新评分中')
    expect(wrapper.find('.toast').exists()).toBe(false)

    releaseRefresh!()
    await flushPromises()
    expect(wrapper.find('.accounts__refresh').attributes('disabled')).toBeUndefined()
    expect(wrapper.find('.toast--ok').exists()).toBe(true)
  })
})
