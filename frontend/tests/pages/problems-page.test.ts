/**
 * WP20:problems 页真实列表渲染(端点 mock)——行渲染/难度徽标/分页追加/
 * 点击行发 nav:openProblem 桥消息/错误态。
 * WP49:账号区显式登录/退出按钮、平台下拉门控与力扣中国回落、静默恢复时序、
 * 「平台题库｜本地搜索」子视图切换;文案中文化。
 * WP78(方案 A):账号区/公司+期间收进弹层(先开 trigger 再断言);筛选行
 * select 顺序变为 平台/状态/难度/题单/排序;状态第 5 档 NOT_AC(非 AC)。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import ProblemsApp from '../../src/pages/problems/App.vue'
import {
  TOPIC_AUTH_LOGIN,
  TOPIC_AUTH_LOGIN_RESULT,
  TOPIC_AUTH_LOGOUT,
  TOPIC_AUTH_LOGOUT_RESULT,
  resetGlobalBridgeHook,
} from '../../src/bridge/cq-bridge'

type FetchHandler = (url: string) => { status: number; body: unknown } | undefined

let handler: FetchHandler = () => undefined

function jsonResponse(
  status: number,
  body: unknown,
): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  })
}

beforeEach(() => {
  handler = () => undefined
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input)
      const result = handler(url)
      return result ? jsonResponse(result.status, result.body) : jsonResponse(404, { error: 'not-mocked' })
    }),
  )
})

afterEach(() => {
  vi.unstubAllGlobals()
  delete window.cqSend
  window.__cqBridge = undefined
  resetGlobalBridgeHook()
})

function mockListPage(items: Array<Record<string, unknown>>, hasMore = true): void {
  handler = (url) => {
    if (url.startsWith('/api/platforms')) {
      return {
        status: 200,
        body: { platforms: [{ id: 'leetcode', displayName: 'LeetCode', anonymousBrowse: true }, { id: 'leetcodecn', displayName: '力扣', anonymousBrowse: true }] },
      }
    }
    if (url.startsWith('/api/problems')) {
      const offset = Number(new URLSearchParams(url.split('?')[1]).get('offset') ?? '0')
      return { status: 200, body: { platform: 'leetcode', offset, limit: 50, items, hasMore } }
    }
    return undefined
  }
}

const ROWS = [
  {
    remoteId: 'two-sum',
    title: 'Two Sum',
    difficulty: 'Easy',
    url: 'https://leetcode.com/problems/two-sum/',
    // 1.6.0:tags 为对象数组(name + 可选中文名,展示侧 nameCn ?? name)
    tags: [
      { name: 'Array', nameCn: '数组' },
      { name: 'Hash Table', nameCn: null },
    ],
  },
  {
    remoteId: 'trapping-rain-water',
    title: 'Trapping Rain Water',
    difficulty: 'Hard',
    url: 'https://leetcode.com/problems/trapping-rain-water/',
    tags: [],
  },
]

/** 行 remoteId 清单(本地过滤断言用)。 */
function rowIds(wrapper: ReturnType<typeof mount>): string[] {
  return wrapper.findAll('.problems__row .problems__remote').map((node) => node.text().trim())
}

describe('problems page', () => {
  it('shows knowledge tags as Chinese chips, skipping unmapped English tags', async () => {
    mockListPage([
      {
        remoteId: 'niche-tag-problem',
        title: 'Niche Tags',
        difficulty: 'Medium',
        url: 'u',
        tags: [
          { name: 'Dynamic Programming', nameCn: null }, // LC_TAGS 中文名映射
          { name: 'Some Niche Topic', nameCn: null }, // 无中文映射 → 不展示
          { name: 'Monotonic Stack', nameCn: '单调栈' }, // nameCn 优先
        ],
      },
    ])
    const wrapper = mount(ProblemsApp)
    await flushPromises()

    const chips = wrapper.findAll('.problems__tag')
    expect(chips.length).toBe(2)
    expect(chips[0].text()).toBe('动态规划')
    expect(chips[1].text()).toBe('单调栈')
    expect(wrapper.text()).not.toContain('Some Niche Topic')
    expect(wrapper.text()).not.toContain('Dynamic Programming')
  })

  it('renders list rows with title, difficulty badge tone and tags', async () => {
    mockListPage(ROWS)
    const wrapper = mount(ProblemsApp)
    await flushPromises()

    const rows = wrapper.findAll('.problems__row')
    expect(rows.length).toBe(2)
    expect(rows[0].text()).toContain('Two Sum')
    expect(rows[0].text()).toContain('two-sum')
    expect(rows[0].find('.diff-badge--easy').exists()).toBe(true)
    // 1.9.x:知识点中文 chips——nameCn 优先,缺失按英文名查 LC_TAGS 中文名('Hash Table'→'哈希表')
    const chips = rows[0].findAll('.problems__tag')
    expect(chips.length).toBe(2)
    expect(chips[0].text()).toBe('数组')
    expect(chips[1].text()).toBe('哈希表')
    expect(rows[1].find('.diff-badge--hard').exists()).toBe(true)
  })

  it('appends next page when clicking load more', async () => {
    const pages = [ROWS, ROWS.map((row) => ({ ...row, remoteId: `${row.remoteId}-p2` }))]
    handler = (url) => {
      if (url.startsWith('/api/platforms')) {
        return { status: 200, body: { platforms: [{ id: 'leetcode', displayName: 'LeetCode', anonymousBrowse: true }] } }
      }
      if (url.startsWith('/api/problems')) {
        const offset = Number(new URLSearchParams(url.split('?')[1]).get('offset') ?? '0')
        const page = offset === 0 ? pages[0] : pages[1]
        return { status: 200, body: { platform: 'leetcode', offset, limit: 50, items: page, hasMore: offset === 0 } }
      }
      return undefined
    }
    const wrapper = mount(ProblemsApp)
    await flushPromises()

    expect(wrapper.findAll('.problems__row').length).toBe(2)
    await wrapper.find('.pager__more').trigger('click')
    await flushPromises()

    expect(wrapper.findAll('.problems__row').length).toBe(4)
    expect(wrapper.text()).toContain('two-sum-p2')
  })

  it('sends nav:openProblem bridge message with platformId and remoteId on row click', async () => {
    mockListPage(ROWS)
    const sent: string[] = []
    window.cqSend = (message: string) => {
      sent.push(message)
    }
    const wrapper = mount(ProblemsApp)
    await flushPromises()

    await wrapper.findAll('.problems__row')[0].trigger('click')

    expect(sent.length).toBe(1)
    const envelope = JSON.parse(sent[0]) as { topic: string; payload: string }
    expect(envelope.topic).toBe('nav:openProblem')
    // WP77:默认平台显式优先力扣中国
    expect(JSON.parse(envelope.payload)).toEqual({ platformId: 'leetcodecn', remoteId: 'two-sum' })
  })

  it('shows error state with backend error code', async () => {
    handler = (url) => {
      if (url.startsWith('/api/platforms')) {
        return { status: 200, body: { platforms: [{ id: 'leetcode', displayName: 'LeetCode', anonymousBrowse: true }] } }
      }
      if (url.startsWith('/api/problems')) {
        return { status: 401, body: { error: 'auth-expired', message: 'login required' } }
      }
      return undefined
    }
    const wrapper = mount(ProblemsApp)
    await flushPromises()

    expect(wrapper.find('.state--error').text()).toContain('auth-expired')
  })

  it('shows Login entry on auth-expired and reloads after auth:login succeeds (1.0.x)', async () => {
    let listHits = 0
    handler = (url) => {
      if (url.startsWith('/api/platforms')) {
        return { status: 200, body: { platforms: [{ id: 'leetcode', displayName: 'LeetCode', anonymousBrowse: true }] } }
      }
      if (url.startsWith('/api/problems')) {
        listHits += 1
        if (listHits === 1) {
          return { status: 401, body: { error: 'auth-expired', message: 'login required' } }
        }
        return { status: 200, body: { platform: 'leetcode', offset: 0, limit: 50, items: ROWS, hasMore: false } }
      }
      return undefined
    }
    const sends: Array<{ topic: string; payload: unknown }> = []
    window.cqSend = (message: string) => {
      const envelope = JSON.parse(message) as { topic: string; payload: string }
      sends.push({ topic: envelope.topic, payload: JSON.parse(envelope.payload) })
    }

    const wrapper = mount(ProblemsApp)
    await flushPromises()

    const state = wrapper.find('.state--error')
    const loginBtn = state.find('.state__login')
    expect(loginBtn.exists()).toBe(true)

    await loginBtn.trigger('click')
    expect(sends).toEqual([{ topic: TOPIC_AUTH_LOGIN, payload: { platform: 'leetcode' } }])
    expect(listHits).toBe(1)

    window.__cqBridge!.emit({
      topic: TOPIC_AUTH_LOGIN_RESULT,
      payload: JSON.stringify({ ok: true, platform: 'leetcode' }),
    })
    await flushPromises()

    expect(listHits).toBe(2)
    expect(wrapper.findAll('.problems__row').length).toBe(2)
    expect(wrapper.find('.state--error').exists()).toBe(false)
  })

  it('forwards keyword and difficulty filters in the query string', async () => {
    const calls: string[] = []
    handler = (url) => {
      if (url.startsWith('/api/platforms')) {
        return { status: 200, body: { platforms: [{ id: 'leetcode', displayName: 'LeetCode', anonymousBrowse: true }] } }
      }
      if (url.startsWith('/api/problems')) {
        calls.push(url)
        return { status: 200, body: { platform: 'leetcode', offset: 0, limit: 50, items: [], hasMore: false } }
      }
      return undefined
    }
    const wrapper = mount(ProblemsApp)
    await flushPromises()

    await wrapper.find('input[type="search"]').setValue('two')
    // WP78 筛选行顺序:平台(0)/状态(1)/难度(2)
    await wrapper.findAll('select')[2].setValue('easy')
    await wrapper.find('input[type="search"]').trigger('keydown.enter')
    await flushPromises()

    expect(calls.length).toBeGreaterThanOrEqual(2)
    const last = calls[calls.length - 1]
    expect(last).toContain('keyword=two')
    expect(last).toContain('difficulty=easy')
  })

  it('debounces keyword input into a single request after 300ms', async () => {
    const listCalls: string[] = []
    handler = (url) => {
      if (url.startsWith('/api/platforms')) {
        return { status: 200, body: { platforms: [{ id: 'leetcode', displayName: 'LeetCode', anonymousBrowse: true }] } }
      }
      if (url.startsWith('/api/problems')) {
        listCalls.push(url)
        return { status: 200, body: { platform: 'leetcode', offset: 0, limit: 50, items: [], hasMore: false } }
      }
      return undefined
    }
    vi.useFakeTimers()
    try {
      const wrapper = mount(ProblemsApp)
      await flushPromises()
      const before = listCalls.length

      const input = wrapper.find('input[type="search"]')
      await input.setValue('t')
      await input.setValue('tw')
      await input.setValue('two')
      await vi.advanceTimersByTimeAsync(299)
      expect(listCalls.length).toBe(before)

      await vi.advanceTimersByTimeAsync(1)
      expect(listCalls.length).toBe(before + 1)
      expect(listCalls[listCalls.length - 1]).toContain('keyword=two')
      wrapper.unmount()
    } finally {
      vi.useRealTimers()
    }
  })

  it('enter key searches immediately and cancels the pending debounce', async () => {
    const listCalls: string[] = []
    handler = (url) => {
      if (url.startsWith('/api/platforms')) {
        return { status: 200, body: { platforms: [{ id: 'leetcode', displayName: 'LeetCode', anonymousBrowse: true }] } }
      }
      if (url.startsWith('/api/problems')) {
        listCalls.push(url)
        return { status: 200, body: { platform: 'leetcode', offset: 0, limit: 50, items: [], hasMore: false } }
      }
      return undefined
    }
    vi.useFakeTimers()
    try {
      const wrapper = mount(ProblemsApp)
      await flushPromises()
      const before = listCalls.length

      const input = wrapper.find('input[type="search"]')
      await input.setValue('two')
      await input.trigger('keydown.enter')
      await flushPromises()
      expect(listCalls.length).toBe(before + 1)
      expect(listCalls[listCalls.length - 1]).toContain('keyword=two')

      await vi.advanceTimersByTimeAsync(1000)
      expect(listCalls.length).toBe(before + 1)
      wrapper.unmount()
    } finally {
      vi.useRealTimers()
    }
  })

  it('renders the reset button only while a keyword or filter is active', async () => {
    mockListPage(STATUS_ROWS, false)
    const wrapper = mount(ProblemsApp)
    await flushPromises()
    const resetButton = () => wrapper.findAll('button').find((btn) => btn.text() === '重置')

    expect(wrapper.find('button[type="submit"]').exists()).toBe(false)
    expect(resetButton()).toBeUndefined()

    await wrapper.findAll('select')[1].setValue('TRIED')
    expect(resetButton()).toBeDefined()

    await resetButton()!.trigger('click')
    await flushPromises()
    expect(wrapper.findAll('.problems__row').length).toBe(4)
    expect(resetButton()).toBeUndefined()

    await wrapper.find('input[type="search"]').setValue('two')
    expect(resetButton()).toBeDefined()
    wrapper.unmount()
  })

  // -----------------------------------------------------------------
  // WP37:状态列与本地筛选
  // -----------------------------------------------------------------

  const STATUS_ROWS = [
    { remoteId: 'ac-one', title: 'AC One', difficulty: 'Easy', url: 'u1', tags: [], status: 'AC' },
    { remoteId: 'tried-one', title: 'Tried One', difficulty: 'Medium', url: 'u2', tags: [], status: 'TRIED' },
    { remoteId: 'fresh-one', title: 'Fresh One', difficulty: 'Easy', url: 'u3', tags: [] },
    { remoteId: 'locked-one', title: 'Locked One', difficulty: 'Hard', url: 'u4', tags: [], status: 'AC', paidOnly: true },
  ]

  it('renders the status icon column per row (lock > ac > tried > unsolved)', async () => {
    mockListPage(STATUS_ROWS, false)
    const wrapper = mount(ProblemsApp)
    await flushPromises()

    const rows = wrapper.findAll('.problems__row')
    expect(rows.length).toBe(4)
    expect(rows[0].find('.status-icon--ac').exists()).toBe(true)
    expect(rows[0].find('.status-icon').attributes('title')).toBe('已解决')
    expect(rows[1].find('.status-icon--tried').exists()).toBe(true)
    expect(rows[1].find('.status-icon').attributes('title')).toBe('已尝试')
    // 未做:灰色细空心圆 + 「未解决」提示(1.2.1 起有可见标识)
    expect(rows[2].find('.status-icon--unsolved').exists()).toBe(true)
    expect(rows[2].find('.status-icon').attributes('title')).toBe('未解决')
    // 会员题:锁优先于刷题状态(即使 status=AC)
    expect(rows[3].find('.status-icon--locked').exists()).toBe(true)
    expect(rows[3].find('.status-icon--locked').attributes('title')).toBe('会员题(已锁定)')
    expect(rows[3].find('.status-icon--ac').exists()).toBe(false)
  })

  it('filters loaded rows by status locally without refetching', async () => {
    let listCalls = 0
    handler = (url) => {
      if (url.startsWith('/api/platforms')) {
        return { status: 200, body: { platforms: [{ id: 'leetcode', displayName: 'LeetCode', anonymousBrowse: true }] } }
      }
      if (url.startsWith('/api/problems')) {
        listCalls += 1
        return { status: 200, body: { platform: 'leetcode', offset: 0, limit: 50, items: STATUS_ROWS, hasMore: false } }
      }
      return undefined
    }
    const wrapper = mount(ProblemsApp)
    await flushPromises()

    expect(wrapper.findAll('.problems__row').length).toBe(4)
    const callsAfterLoad = listCalls

    // WP78:状态下拉居筛选行第 2 个(平台(0)/状态(1))
    const statusSelect = wrapper.findAll('select')[1]
    await statusSelect.setValue('AC')
    expect(wrapper.findAll('.problems__row').length).toBe(2)
    expect(wrapper.text()).toContain('ac-one')
    expect(wrapper.text()).toContain('locked-one')
    expect(wrapper.text()).not.toContain('tried-one')

    await statusSelect.setValue('TRIED')
    expect(wrapper.findAll('.problems__row').length).toBe(1)

    await statusSelect.setValue('UNSOLVED')
    expect(wrapper.findAll('.problems__row').length).toBe(1)
    expect(wrapper.text()).toContain('fresh-one')

    await statusSelect.setValue('')
    expect(wrapper.findAll('.problems__row').length).toBe(4)

    // 本地过滤:筛选全程零新请求
    expect(listCalls).toBe(callsAfterLoad)
  })

  // WP78:「未通过(非AC)」第 5 档——TRIED/UNSOLVED/缺省 status 都保留,仅 AC 隐藏
  it('NOT_AC status option keeps TRIED/UNSOLVED/missing rows and drops only AC', async () => {
    mockListPage(STATUS_ROWS, false)
    const wrapper = mount(ProblemsApp)
    await flushPromises()

    await wrapper.findAll('select')[1].setValue('NOT_AC')

    expect(rowIds(wrapper)).toEqual(['tried-one', 'fresh-one'])
    // 本地筛选激活:分页计数合并为 可见/总数
    expect(wrapper.find('.pager__count').text()).toContain('2/4')
  })

  it('notes that the status filter only applies to loaded items', async () => {
    mockListPage(STATUS_ROWS, false)
    const wrapper = mount(ProblemsApp)
    await flushPromises()

    expect(wrapper.find('.filter-note').exists()).toBe(false)
    await wrapper.findAll('select')[1].setValue('AC')
    expect(wrapper.find('.filter-note').exists()).toBe(true)
    expect(wrapper.find('.filter-note').text()).toContain('已加载条目')

    await wrapper.findAll('select')[1].setValue('')
    expect(wrapper.find('.filter-note').exists()).toBe(false)
  })

  it('shows a dedicated empty hint when no loaded item matches the filter', async () => {
    const onlyAc = [STATUS_ROWS[0]]
    mockListPage(onlyAc, false)
    const wrapper = mount(ProblemsApp)
    await flushPromises()

    await wrapper.findAll('select')[1].setValue('TRIED')

    expect(wrapper.findAll('.problems__row').length).toBe(0)
    expect(wrapper.find('.state').text()).toContain('没有已加载条目匹配状态筛选')
  })

  it('reset clears the status filter along with the other filters', async () => {
    mockListPage(STATUS_ROWS, false)
    const wrapper = mount(ProblemsApp)
    await flushPromises()

    await wrapper.findAll('select')[1].setValue('TRIED')
    expect(wrapper.findAll('.problems__row').length).toBe(1)

    await wrapper.findAll('button').find((btn) => btn.text() === '重置')!.trigger('click')
    await flushPromises()

    expect(wrapper.findAll('.problems__row').length).toBe(4)
  })

  // -----------------------------------------------------------------
  // WP38/WP49/WP78:账号弹层(全部平台常驻;显式「登录/退出」按钮;收进弹层)
  // -----------------------------------------------------------------

  /** WP78:账号区收进弹层——先点 trigger 展开(行内类名沿用 .accounts__*)。 */
  async function openAccountMenu(wrapper: ReturnType<typeof mount>): Promise<void> {
    await wrapper.find('.account-menu .cq-popover__trigger').trigger('click')
  }

  it('keeps account rows inside a popover: closed by default, trigger toggles open/close', async () => {
    mockListPage(ROWS, false)
    handler = withAuthStatus(handler, [
      { platform: 'leetcode', loggedIn: true, userId: null },
      { platform: 'leetcodecn', loggedIn: false, userId: null },
    ])
    const wrapper = mount(ProblemsApp)
    await flushPromises()

    // 收纳:默认弹层关闭,首屏无平铺账号行;trigger 回显 已登录数/总数(前置 user 图标)
    expect(wrapper.find('.accounts__item').exists()).toBe(false)
    const trigger = wrapper.find('.account-menu .cq-popover__trigger')
    expect(trigger.text()).toContain('账号 1/2')

    await trigger.trigger('click')
    expect(wrapper.findAll('.accounts__item').length).toBe(2)

    await trigger.trigger('click')
    expect(wrapper.find('.accounts__item').exists()).toBe(false)
  })

  it('renders account rows for every platform with explicit login/logout buttons', async () => {
    mockListPage(ROWS, false)
    handler = withAuthStatus(handler, [
      { platform: 'leetcode', loggedIn: true, userId: null },
      { platform: 'leetcodecn', loggedIn: false, userId: null },
    ])
    const wrapper = mount(ProblemsApp)
    await flushPromises()
    await openAccountMenu(wrapper)

    const rows = wrapper.findAll('.accounts__item')
    expect(rows.length).toBe(2)
    expect(rows[0].classes()).toContain('accounts__item--on')
    expect(rows[0].text()).toContain('LeetCode')
    expect(rows[0].find('.accounts__action').text()).toBe('退出')
    expect(rows[1].classes()).not.toContain('accounts__item--on')
    expect(rows[1].text()).toContain('力扣')
    expect(rows[1].find('.accounts__action').text()).toBe('登录')
  })

  it('shows the platform userId on a logged-in row when available', async () => {
    mockListPage(ROWS, false)
    handler = withAuthStatus(handler, [
      { platform: 'leetcode', loggedIn: true, userId: 'alice' },
    ])
    const wrapper = mount(ProblemsApp)
    await flushPromises()
    await openAccountMenu(wrapper)

    const row = wrapper.find('.accounts__item')
    expect(row.text()).toContain('alice')
  })

  it('suffixes logged-in platforms with a check badge in the toolbar platform dropdown', async () => {
    mockListPage(ROWS, false)
    handler = withAuthStatus(handler, [
      { platform: 'leetcode', loggedIn: true, userId: null },
      { platform: 'leetcodecn', loggedIn: false, userId: null },
    ])
    const wrapper = mount(ProblemsApp)
    await flushPromises()

    // WP78 工具栏行:平台下拉选项带登录文字标注,未登录平台照常可选可浏览
    const options = wrapper.findAll('select')[0].findAll('option')
    expect(options[0].text()).toContain('已登录')
    expect(options[1].text()).not.toContain('已登录')
  })

  it('sends auth:login when clicking the login button of a logged-out platform', async () => {
    mockListPage(ROWS, false)
    handler = withAuthStatus(handler, [
      { platform: 'leetcode', loggedIn: true, userId: null },
      { platform: 'leetcodecn', loggedIn: false, userId: null },
    ])
    const sends: Array<{ topic: string; payload: unknown }> = []
    window.cqSend = (message: string) => {
      const envelope = JSON.parse(message) as { topic: string; payload: string }
      sends.push({ topic: envelope.topic, payload: JSON.parse(envelope.payload) })
    }
    const wrapper = mount(ProblemsApp)
    await flushPromises()
    await openAccountMenu(wrapper)

    await wrapper.findAll('.accounts__action')[1].trigger('click')

    expect(sends).toEqual([{ topic: TOPIC_AUTH_LOGIN, payload: { platform: 'leetcodecn' } }])
  })

  it('sends auth:logout when clicking the logout button and refreshes status after the result', async () => {
    mockListPage(ROWS, false)
    const statusHits = { value: 0 }
    handler = (url) => {
      if (url.startsWith('/api/auth/status')) {
        statusHits.value += 1
        return {
          status: 200,
          body: { items: [{ platform: 'leetcode', loggedIn: true, userId: null }] },
        }
      }
      return mockListPageHandler(url)
    }
    const sends: Array<{ topic: string; payload: unknown }> = []
    window.cqSend = (message: string) => {
      const envelope = JSON.parse(message) as { topic: string; payload: string }
      sends.push({ topic: envelope.topic, payload: JSON.parse(envelope.payload) })
    }
    const wrapper = mount(ProblemsApp)
    await flushPromises()
    expect(statusHits.value).toBe(1)

    await openAccountMenu(wrapper)
    await wrapper.find('.accounts__action').trigger('click')
    expect(sends).toEqual([{ topic: TOPIC_AUTH_LOGOUT, payload: { platform: 'leetcode' } }])

    window.__cqBridge!.emit({
      topic: TOPIC_AUTH_LOGOUT_RESULT,
      payload: JSON.stringify({ ok: true, platform: 'leetcode' }),
    })
    await flushPromises()

    expect(statusHits.value).toBe(2)
  })

  it('refreshes auth status after auth:login-result from an account-area login', async () => {
    mockListPage(ROWS, false)
    const statusHits = { value: 0 }
    handler = (url) => {
      if (url.startsWith('/api/auth/status')) {
        statusHits.value += 1
        return {
          status: 200,
          body: { items: [{ platform: 'leetcode', loggedIn: false, userId: null }] },
        }
      }
      return mockListPageHandler(url)
    }
    window.cqSend = () => {}
    const wrapper = mount(ProblemsApp)
    await flushPromises()

    await openAccountMenu(wrapper)
    await wrapper.find('.accounts__action').trigger('click')
    window.__cqBridge!.emit({
      topic: TOPIC_AUTH_LOGIN_RESULT,
      payload: JSON.stringify({ ok: true, platform: 'leetcode' }),
    })
    await flushPromises()

    expect(statusHits.value).toBe(2)
  })

  // -----------------------------------------------------------------
  // WP42/WP78:公司+期间收进「高级筛选」弹层(能力探测式渲染)
  // -----------------------------------------------------------------

  const COMPANIES = [
    { slug: 'amazon', name: 'Amazon', questionCount: 40 },
    { slug: 'google', name: 'Google', questionCount: 30 },
  ]

  /** 平台为 leetcode 时回公司清单,其余平台 404(能力探测)。 */
  function companyAwareHandler(listCalls?: string[]): FetchHandler {
    return (url) => {
      if (url.startsWith('/api/platforms')) {
        return {
          status: 200,
          body: {
            platforms: [
              { id: 'leetcode', displayName: 'LeetCode', anonymousBrowse: true },
              { id: 'codeforces', displayName: 'Codeforces', anonymousBrowse: true },
            ],
          },
        }
      }
      if (url.startsWith('/api/companies')) {
        const platform = new URLSearchParams(url.split('?')[1] ?? '').get('platform')
        if (platform === 'leetcode') {
          return { status: 200, body: { platform, items: COMPANIES } }
        }
        return { status: 404, body: { error: 'unknown-platform' } }
      }
      if (url.startsWith('/api/problems')) {
        listCalls?.push(url)
        return { status: 200, body: { platform: 'leetcode', offset: 0, limit: 50, items: ROWS, hasMore: false } }
      }
      return undefined
    }
  }

  /** 打开「高级筛选」弹层(公司+期间收进弹层;能力平台才渲染 trigger)。 */
  async function openAdvanced(wrapper: ReturnType<typeof mount>): Promise<void> {
    await wrapper.find('.filter-bar__advanced .cq-popover__trigger').trigger('click')
  }

  it('renders the company dropdown inside the advanced popover only for company-capable platforms', async () => {
    handler = companyAwareHandler()
    const wrapper = mount(ProblemsApp)
    await flushPromises()

    await openAdvanced(wrapper)

    const companySelect = wrapper.find('.filter-bar__company select')
    expect(companySelect.exists()).toBe(true)
    expect(companySelect.text()).toContain('全部公司')
    expect(companySelect.text()).toContain('Amazon (40)')
    expect(companySelect.text()).toContain('Google (30)')
    // 未选公司:期间下拉不出现
    expect(wrapper.find('.filter-bar__period').exists()).toBe(false)

    // 切到无公司能力的平台:高级筛选弹层整体隐藏
    await wrapper.findAll('select')[0].setValue('codeforces')
    await flushPromises()
    expect(wrapper.find('.filter-bar__advanced').exists()).toBe(false)
  })

  it('refetches with company and default period when a company is selected', async () => {
    const listCalls: string[] = []
    handler = companyAwareHandler(listCalls)
    const wrapper = mount(ProblemsApp)
    await flushPromises()

    await openAdvanced(wrapper)
    await wrapper.find('.filter-bar__company select').setValue('amazon')
    await flushPromises()

    const last = listCalls[listCalls.length - 1]
    expect(last).toContain('company=amazon')
    expect(last).toContain('period=thirty-days')
  })

  it('exposes the period select in company mode and updates the period param', async () => {
    const listCalls: string[] = []
    handler = companyAwareHandler(listCalls)
    const wrapper = mount(ProblemsApp)
    await flushPromises()

    await openAdvanced(wrapper)
    await wrapper.find('.filter-bar__company select').setValue('amazon')
    await flushPromises()
    const periodSelect = wrapper.find('.filter-bar__period select')
    expect(periodSelect.exists()).toBe(true)
    expect(periodSelect.text()).toContain('近 30 天')
    expect(periodSelect.text()).toContain('全部时间')

    await periodSelect.setValue('all')
    await flushPromises()

    const last = listCalls[listCalls.length - 1]
    expect(last).toContain('company=amazon')
    expect(last).toContain('period=all')
  })

  it('clears the company selection when switching to a non-company platform', async () => {
    const listCalls: string[] = []
    handler = companyAwareHandler(listCalls)
    const wrapper = mount(ProblemsApp)
    await flushPromises()

    await openAdvanced(wrapper)
    await wrapper.find('.filter-bar__company select').setValue('amazon')
    await flushPromises()
    expect(listCalls[listCalls.length - 1]).toContain('company=amazon')

    await wrapper.findAll('select')[0].setValue('codeforces')
    await flushPromises()

    const last = listCalls[listCalls.length - 1]
    expect(last).not.toContain('company=')
    expect(last).not.toContain('period=')
  })

  it('notes that keyword is ignored in company list mode', async () => {
    handler = companyAwareHandler()
    const wrapper = mount(ProblemsApp)
    await flushPromises()

    expect(wrapper.findAll('.filter-note').length).toBe(0)
    await openAdvanced(wrapper)
    await wrapper.find('.filter-bar__company select').setValue('amazon')
    await wrapper.find('input[type="search"]').setValue('two')
    await flushPromises()

    const notes = wrapper.findAll('.filter-note').map((note) => note.text())
    expect(notes.some((text) => text.includes('公司题单模式下关键字被忽略'))).toBe(true)
    wrapper.unmount()
  })

  it('clears the company filter on reset', async () => {
    const listCalls: string[] = []
    handler = companyAwareHandler(listCalls)
    const wrapper = mount(ProblemsApp)
    await flushPromises()

    await openAdvanced(wrapper)
    await wrapper.find('.filter-bar__company select').setValue('amazon')
    await flushPromises()
    expect(listCalls[listCalls.length - 1]).toContain('company=amazon')

    await wrapper.findAll('button').find((btn) => btn.text() === '重置')!.trigger('click')
    await flushPromises()

    expect(listCalls[listCalls.length - 1]).not.toContain('company=')
  })

  // -----------------------------------------------------------------
  // WP57/WP78:题单下拉(力扣系平台;学习计划+我的题单两组;与高级筛选互斥)
  // -----------------------------------------------------------------

  const STUDY_PLANS = [
    { slug: 'top-100-liked', name: '热题 100' },
    { slug: 'leetcode-75', name: 'LeetCode 75' },
  ]
  const MY_FAVORITES = [{ slug: 'my-favorites', name: '我的收藏', questionCount: 12 }]

  /**
   * WP57:题单/公司/列表 handler——力扣系平台(leetcode/leetcodecn)回题单与公司,
   * codeforces 404(能力探测);listCalls 记录列表请求。
   */
  function favoriteAwareHandler(
    listCalls?: string[],
    myFavorites: Array<Record<string, unknown>> = MY_FAVORITES,
  ): FetchHandler {
    return (url) => {
      if (url.startsWith('/api/platforms')) {
        return {
          status: 200,
          body: {
            platforms: [
              { id: 'leetcode', displayName: 'LeetCode', anonymousBrowse: true },
              { id: 'leetcodecn', displayName: '力扣', anonymousBrowse: true },
              { id: 'codeforces', displayName: 'Codeforces', anonymousBrowse: true },
            ],
          },
        }
      }
      if (url.startsWith('/api/favorites')) {
        const platform = new URLSearchParams(url.split('?')[1] ?? '').get('platform')
        if (platform === 'leetcode' || platform === 'leetcodecn') {
          return { status: 200, body: { platform, studyPlans: STUDY_PLANS, myFavorites } }
        }
        return { status: 404, body: { error: 'unknown-platform' } }
      }
      if (url.startsWith('/api/companies')) {
        const platform = new URLSearchParams(url.split('?')[1] ?? '').get('platform')
        if (platform === 'leetcode' || platform === 'leetcodecn') {
          return { status: 200, body: { platform, items: COMPANIES } }
        }
        return { status: 404, body: { error: 'unknown-platform' } }
      }
      if (url.startsWith('/api/problems')) {
        listCalls?.push(url)
        const platform = new URLSearchParams(url.split('?')[1] ?? '').get('platform') ?? 'leetcode'
        return { status: 200, body: { platform, offset: 0, limit: 50, items: ROWS, hasMore: false } }
      }
      return undefined
    }
  }

  it('renders the favorite dropdown with two optgroups on leetcode platforms only', async () => {
    handler = favoriteAwareHandler()
    const wrapper = mount(ProblemsApp)
    await flushPromises()

    const field = wrapper.find('.filter-bar__favorite')
    expect(field.exists()).toBe(true)
    expect(field.find('select').text()).toContain('全部题库')
    const groups = field.findAll('optgroup')
    expect(groups.map((group) => group.attributes('label'))).toEqual(['学习计划', '我的题单'])
    expect(groups[0].text()).toContain('热题 100')
    expect(groups[1].text()).toContain('我的收藏 (12)')

    // 切到无题单能力的平台:下拉隐藏
    await wrapper.findAll('select')[0].setValue('codeforces')
    await flushPromises()
    expect(wrapper.find('.filter-bar__favorite').exists()).toBe(false)
  })

  it('hides the my-favorites optgroup when myFavorites degrades to empty', async () => {
    handler = favoriteAwareHandler(undefined, [])
    const wrapper = mount(ProblemsApp)
    await flushPromises()

    const groups = wrapper.findAll('.filter-bar__favorite optgroup')
    expect(groups.map((group) => group.attributes('label'))).toEqual(['学习计划'])
    expect(groups[0].text()).toContain('热题 100')
  })

  it('queries with favorite slug and clears company and period when a favorite is selected', async () => {
    const listCalls: string[] = []
    handler = favoriteAwareHandler(listCalls)
    const wrapper = mount(ProblemsApp)
    await flushPromises()

    // 先选公司(高级筛选弹层内,带默认期间),再选题单 → favorite 传参,company/period 被清空
    await openAdvanced(wrapper)
    await wrapper.find('.filter-bar__company select').setValue('amazon')
    await flushPromises()
    expect(listCalls[listCalls.length - 1]).toContain('company=amazon')
    expect(listCalls[listCalls.length - 1]).toContain('period=thirty-days')

    await wrapper.find('.filter-bar__favorite select').setValue('top-100-liked')
    await flushPromises()

    const last = listCalls[listCalls.length - 1]
    expect(last).toContain('favorite=top-100-liked')
    expect(last).not.toContain('company=')
    expect(last).not.toContain('period=')
  })

  it('clears the favorite selection when a company is selected', async () => {
    const listCalls: string[] = []
    handler = favoriteAwareHandler(listCalls)
    const wrapper = mount(ProblemsApp)
    await flushPromises()

    await wrapper.find('.filter-bar__favorite select').setValue('top-100-liked')
    await flushPromises()
    expect(listCalls[listCalls.length - 1]).toContain('favorite=top-100-liked')

    await openAdvanced(wrapper)
    await wrapper.find('.filter-bar__company select').setValue('amazon')
    await flushPromises()

    const last = listCalls[listCalls.length - 1]
    expect(last).toContain('company=amazon')
    expect(last).toContain('period=thirty-days')
    expect(last).not.toContain('favorite=')
  })

  it('notes that keyword is ignored in favorite list mode', async () => {
    handler = favoriteAwareHandler()
    const wrapper = mount(ProblemsApp)
    await flushPromises()

    await wrapper.find('.filter-bar__favorite select').setValue('top-100-liked')
    await wrapper.find('input[type="search"]').setValue('two')
    await flushPromises()

    const notes = wrapper.findAll('.filter-note').map((note) => note.text())
    expect(notes.some((text) => text.includes('题单模式下关键字被忽略'))).toBe(true)
    wrapper.unmount()
  })

  it('clears the favorite filter when switching platforms', async () => {
    const listCalls: string[] = []
    handler = favoriteAwareHandler(listCalls)
    const wrapper = mount(ProblemsApp)
    await flushPromises()

    await wrapper.find('.filter-bar__favorite select').setValue('top-100-liked')
    await flushPromises()
    expect(listCalls[listCalls.length - 1]).toContain('favorite=top-100-liked')

    await wrapper.findAll('select')[0].setValue('leetcodecn')
    await flushPromises()

    const last = listCalls[listCalls.length - 1]
    expect(last).toContain('platform=leetcodecn')
    expect(last).not.toContain('favorite=')
  })

  // 切平台静默重置筛选:有非默认项被清时 filter-note 说明原因;无被清项不出提示
  it('notes that switching platforms reset the filters only when something was cleared', async () => {
    handler = favoriteAwareHandler()
    const wrapper = mount(ProblemsApp)
    await flushPromises()

    // 默认无筛选:切平台没有需要说明的被清项,不出提示
    await wrapper.findAll('select')[0].setValue('leetcode')
    await flushPromises()
    expect(wrapper.find('.filter-note').exists()).toBe(false)

    // 选题单后切平台:题单被静默清掉 → filter-note 追加重置说明
    await wrapper.find('.filter-bar__favorite select').setValue('top-100-liked')
    await flushPromises()
    await wrapper.findAll('select')[0].setValue('leetcodecn')
    await flushPromises()

    const note = wrapper.find('.filter-note')
    expect(note.exists()).toBe(true)
    expect(note.text()).toContain('已切换平台,筛选条件已重置')
    wrapper.unmount()
  })

  // -----------------------------------------------------------------
  // WP49:平台下拉门控 + 力扣中国回落 + 静默恢复 + 子视图切换
  // -----------------------------------------------------------------

  // WP77 门控翻转:可见=anonymousBrowse 过滤(与登录态无关),COM 在此标 false 仅为验证过滤机制
  const GATE_PLATFORMS = [
    { id: 'leetcode', displayName: 'LeetCode', anonymousBrowse: false },
    { id: 'leetcodecn', displayName: '力扣', anonymousBrowse: true },
    { id: 'codeforces', displayName: 'Codeforces', anonymousBrowse: true },
  ]

  /** 门控用 handler:三平台 + 列表按 platform 参数回显;listCalls 记录列表请求。 */
  function gateHandler(listCalls?: string[]): FetchHandler {
    return (url) => {
      if (url.startsWith('/api/platforms')) {
        return { status: 200, body: { platforms: GATE_PLATFORMS } }
      }
      if (url.startsWith('/api/problems')) {
        listCalls?.push(url)
        const platform = new URLSearchParams(url.split('?')[1] ?? '').get('platform') ?? 'leetcode'
        return { status: 200, body: { platform, offset: 0, limit: 50, items: ROWS, hasMore: false } }
      }
      return undefined
    }
  }

  it('lists anonymous-browsable platforms in the dropdown regardless of login state', async () => {
    const listCalls: string[] = []
    handler = withAuthStatus(gateHandler(listCalls), [
      { platform: 'leetcode', loggedIn: true, userId: 'u1' },
      { platform: 'leetcodecn', loggedIn: false, userId: null },
      { platform: 'codeforces', loggedIn: false, userId: null },
    ])
    const wrapper = mount(ProblemsApp)
    await flushPromises()

    // 全未登录(除 leetcode):匿名平台照常可见,非匿名(leetcode)被滤除;回落提示条已删除
    const select = wrapper.findAll('select')[0]
    expect(select.text()).toContain('力扣')
    expect(select.text()).toContain('Codeforces')
    expect(select.text()).not.toContain('LeetCode')
    expect(wrapper.find('.fallback-hint').exists()).toBe(false)
    // 默认选中力扣中国(WP77 显式优先,不取第一可见项)
    expect(listCalls[0]).toContain('platform=leetcodecn')
  })

  it('defaults to 力扣中国 explicitly, not to the first logged-in platform', async () => {
    const listCalls: string[] = []
    const platforms = [
      { id: 'codeforces', displayName: 'Codeforces', anonymousBrowse: true },
      { id: 'leetcodecn', displayName: '力扣', anonymousBrowse: true },
    ]
    handler = withAuthStatus(
      (url) => {
        if (url.startsWith('/api/platforms')) {
          return { status: 200, body: { platforms } }
        }
        if (url.startsWith('/api/problems')) {
          listCalls.push(url)
          const platform = new URLSearchParams(url.split('?')[1] ?? '').get('platform') ?? ''
          return { status: 200, body: { platform, offset: 0, limit: 50, items: ROWS, hasMore: false } }
        }
        return undefined
      },
      [{ platform: 'codeforces', loggedIn: true, userId: 'cf_user' }],
    )
    const wrapper = mount(ProblemsApp)
    await flushPromises()

    // codeforces 已登录且居首,默认仍取力扣中国(旧语义会取 codeforces)
    expect(listCalls[0]).toContain('platform=leetcodecn')
    const select = wrapper.findAll('select')[0]
    expect(select.element.value).toBe('leetcodecn')
    expect(wrapper.find('.fallback-hint').exists()).toBe(false)
  })

  it('filters to anonymous platforms identically when the auth status endpoint is unavailable', async () => {
    handler = gateHandler()
    const wrapper = mount(ProblemsApp)
    await flushPromises()

    // 端点失败不再影响门控(与登录态无关):仍仅匿名平台可见
    const select = wrapper.findAll('select')[0]
    expect(select.text()).toContain('力扣')
    expect(select.text()).toContain('Codeforces')
    expect(select.text()).not.toContain('LeetCode')
    expect(wrapper.find('.fallback-hint').exists()).toBe(false)
  })

  it('does not re-gate after the silent auth refresh restores a login', async () => {
    const listCalls: string[] = []
    const refreshed = { value: false }
    handler = (url) => {
      if (url.startsWith('/api/auth/status')) {
        return {
          status: 200,
          body: {
            items: GATE_PLATFORMS.map((entry) => ({
              platform: entry.id,
              loggedIn: false,
              userId: null,
            })),
          },
        }
      }
      if (url.startsWith('/api/auth/refresh')) {
        refreshed.value = true
        return {
          status: 200,
          body: { items: [{ platform: 'leetcode', loggedIn: true, userId: 'restored' }] },
        }
      }
      return gateHandler(listCalls)(url)
    }
    const wrapper = mount(ProblemsApp)
    await flushPromises()

    // 静默恢复后:门控不变(与登录态无关),下拉仍仅匿名平台,默认仍力扣中国;
    // 仅账号区行更新登录态(弹层内)
    expect(refreshed.value).toBe(true)
    const select = wrapper.findAll('select')[0]
    expect(select.text()).toContain('力扣')
    expect(select.text()).toContain('Codeforces')
    expect(select.text()).not.toContain('LeetCode')
    expect(select.element.value).toBe('leetcodecn')
    expect(listCalls[listCalls.length - 1]).toContain('platform=leetcodecn')
    await openAccountMenu(wrapper)
    expect(wrapper.find('.accounts__item').text()).toContain('restored')
  })

  it('switches between 平台题库 and 本地搜索 subviews keeping both alive', async () => {
    const searchItems = [
      {
        platform: 'leetcode',
        remoteId: 'two-sum',
        title: 'Two Sum',
        difficulty: 'easy',
        url: 'u',
        tags: [],
        matchedSources: ['title'],
      },
    ]
    handler = (url) => {
      if (url.startsWith('/api/search')) {
        return { status: 200, body: { offset: 0, limit: 50, total: 1, items: searchItems, hasMore: false, tags: [] } }
      }
      if (url.startsWith('/api/tags')) {
        return { status: 200, body: { tags: [] } }
      }
      return mockListPageHandler(url)
    }
    const wrapper = mount(ProblemsApp)
    await flushPromises()

    // 初始:平台题库子视图;本地搜索惰性未挂载
    // (jsdom getComputedStyle 不反映 inline display,isVisible 不可用,断 inline style)
    expect(wrapper.find('.platform-view').attributes('style')).toBeUndefined()
    expect(wrapper.find('.search-panel').exists()).toBe(false)

    const tabs = wrapper.findAll('.subviews__tab')
    // WP64:第三个「复习」tab(today 未 mock → 404 → 计数 0,无徽标,纯文案)
    expect(tabs.map((tab) => tab.text())).toEqual(['平台题库', '本地搜索', '复习'])
    await tabs[1].trigger('click')
    await flushPromises()

    // 互斥显示:平台视图隐藏,搜索面板出现并渲染结果
    expect(wrapper.find('.platform-view').attributes('style')).toContain('display: none')
    expect(wrapper.find('.search-panel').attributes('style')).toBeUndefined()
    expect(wrapper.findAll('.results__row').length).toBe(1)

    // 切回:平台视图保留原列表(状态本地保持)
    await wrapper.findAll('.subviews__tab')[0].trigger('click')
    expect(wrapper.find('.platform-view').attributes('style')).not.toContain('display: none')
    expect(wrapper.find('.search-panel').attributes('style')).toContain('display: none')
    expect(wrapper.findAll('.problems__row').length).toBe(2)
  })
})

/** 在既有 handler 外层叠加 /api/auth/status mock(WP38)。 */
function withAuthStatus(
  inner: FetchHandler,
  items: Array<{ platform: string; loggedIn: boolean; userId: string | null }>,
): FetchHandler {
  return (url) => {
    if (url.startsWith('/api/auth/status')) {
      return { status: 200, body: { items } }
    }
    return inner(url)
  }
}

/** mockListPage 的 handler 主体(供用例复用/叠加)。 */
function mockListPageHandler(url: string): { status: number; body: unknown } | undefined {
  if (url.startsWith('/api/platforms')) {
    return {
      status: 200,
      body: { platforms: [{ id: 'leetcode', displayName: 'LeetCode', anonymousBrowse: true }, { id: 'leetcodecn', displayName: '力扣', anonymousBrowse: true }] },
    }
  }
  if (url.startsWith('/api/problems')) {
    return { status: 200, body: { platform: 'leetcode', offset: 0, limit: 50, items: ROWS, hasMore: false } }
  }
  return undefined
}

describe('problems page list race', () => {
  it('ignores a late list response from the previous platform after switching platform', async () => {
    let releaseFirst = (): void => {}
    const firstGate = new Promise<void>((resolve) => {
      releaseFirst = resolve
    })
    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL) => {
        const url = String(input)
        if (url.startsWith('/api/platforms')) {
          return jsonResponse(200, {
            platforms: [
              { id: 'leetcode', displayName: 'LeetCode', anonymousBrowse: true },
              { id: 'leetcodecn', displayName: '力扣', anonymousBrowse: true },
            ],
          })
        }
        if (url.startsWith('/api/problems?')) {
          const platform = new URLSearchParams(url.split('?')[1]).get('platform')
          if (platform === 'leetcodecn') {
            await firstGate
            return jsonResponse(200, { platform, offset: 0, limit: 50, items: [ROWS[0]], hasMore: false })
          }
          return jsonResponse(200, {
            platform,
            offset: 0,
            limit: 50,
            items: [{ ...ROWS[1], remoteId: 'lc-only' }],
            hasMore: false,
          })
        }
        return jsonResponse(404, { error: 'not-mocked' })
      }),
    )

    const wrapper = mount(ProblemsApp)
    await flushPromises()
    await wrapper.findAll('select')[0].setValue('leetcode')
    await flushPromises()
    expect(rowIds(wrapper)).toEqual(['lc-only'])

    releaseFirst()
    await flushPromises()
    expect(rowIds(wrapper)).toEqual(['lc-only'])
  })
})
