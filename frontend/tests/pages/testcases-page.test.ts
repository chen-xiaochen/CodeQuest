/**
 * 1.5.0:testcases 页(右窗「测试用例」tab)——URL challengeId 拉列表/来源徽标/
 * 行内编辑 CRUD 调用/云端测试结果区三态(空/汇总表格/CE 全文)/桥推送采纳新挑战。
 */
import { afterEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import TestCasesApp from '../../src/pages/testcases/App.vue'
import { TOPIC_CHALLENGE_BUSY, TOPIC_TESTRUN_RESULT, resetGlobalBridgeHook } from '../../src/bridge/cq-bridge'

interface CaseRow {
  id: string
  input: string
  expected: string
  source: 'PLATFORM' | 'USER'
}

let items: CaseRow[] = []
let posted: Array<Record<string, unknown>> = []
let deleted: string[] = []

let activeWrapper: { unmount: () => void } | null = null

afterEach(() => {
  activeWrapper?.unmount()
  activeWrapper = null
  resetGlobalBridgeHook()
  window.__cqBridge = undefined // 旧单例 emit 闭包与新实例断链,清钩子重装
  vi.unstubAllGlobals()
  items = []
  posted = []
  deleted = []
})

function stubFetch(): void {
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input)
      if (url.includes('/api/testcases') && (!init || init.method === undefined || init.method === 'GET')) {
        return new Response(
          JSON.stringify({ challengeId: 'c-1', challengeName: '两数之和', items }),
          { status: 200 },
        )
      }
      if (init?.method === 'POST' && url.includes('/api/testcases/update')) {
        const body = JSON.parse(String(init.body)) as Record<string, unknown>
        const hit = items.find((it) => it.id === body.id)
        if (hit) {
          hit.input = String(body.input)
          hit.expected = String(body.expected)
        }
        return new Response(JSON.stringify({ ok: true }), { status: 200 })
      }
      if (init?.method === 'POST' && url.includes('/api/testcases')) {
        posted.push(JSON.parse(String(init.body)) as Record<string, unknown>)
        return new Response(JSON.stringify({ ok: true }), { status: 200 })
      }
      if (init?.method === 'DELETE') {
        deleted.push(new URL(url, 'http://localhost').searchParams.get('id') ?? '')
        return new Response(JSON.stringify({ ok: true }), { status: 200 })
      }
      return new Response(JSON.stringify({ error: 'not-found' }), { status: 404 })
    }),
  )
}

async function mountWithChallenge(): Promise<ReturnType<typeof mount>> {
  window.history.replaceState({}, '', '/testcases/?challengeId=c-1')
  stubFetch()
  const wrapper = mount(TestCasesApp)
  activeWrapper = wrapper
  await flushPromises()
  return wrapper
}

describe('testcases page', () => {
  it('renders empty state when no challenge is selected', async () => {
    window.history.replaceState({}, '', '/testcases/')
    const wrapper = mount(TestCasesApp)
    await flushPromises()

    expect(wrapper.text()).toContain('先在「题面」页打开题目')
  })

  it('loads list with source badges and challenge name', async () => {
    items = [
      { id: 't-1', input: '[2,7,11,15]\n9', expected: '', source: 'PLATFORM' },
      { id: 't-2', input: '1 2 3', expected: '6', source: 'USER' },
    ]
    const wrapper = await mountWithChallenge()

    expect(wrapper.text()).toContain('两数之和')
    expect(wrapper.findAll('.case__summary')).toHaveLength(2)
    expect(wrapper.find('.badge--platform').text()).toBe('平台样例')
    expect(wrapper.find('.badge--user').text()).toBe('手动')
  })

  it('creates a case via editor and reloads', async () => {
    const wrapper = await mountWithChallenge()
    await wrapper.find('.toolbar__add').trigger('click')

    const draft = wrapper.find('textarea')
    await draft.setValue('3 4')
    await wrapper.find('.case__actions .btn--primary').trigger('click')
    await flushPromises()

    expect(posted).toHaveLength(1)
    expect(posted[0]).toMatchObject({ challengeId: 'c-1', input: '3 4' })
  })

  it('updates an existing case through inline editor', async () => {
    items = [{ id: 't-1', input: 'old', expected: 'x', source: 'USER' }]
    const wrapper = await mountWithChallenge()

    await wrapper.find('.case__summary').trigger('click')
    const editor = wrapper.findAll('textarea')
    await editor[0]!.setValue('new input')
    await wrapper.find('.case__actions .btn--primary').trigger('click')
    await flushPromises()

    expect(items[0]!.input).toBe('new input')
  })

  it('deletes a case from inline editor', async () => {
    items = [{ id: 't-9', input: 'a', expected: 'b', source: 'USER' }]
    const wrapper = await mountWithChallenge()

    await wrapper.find('.case__summary').trigger('click')
    await wrapper.find('.btn--danger').trigger('click')
    await flushPromises()

    expect(deleted).toEqual(['t-9'])
  })

  it('shows placeholder before first cloud test result', async () => {
    const wrapper = await mountWithChallenge()

    expect(wrapper.find('.results').text()).toContain('提交测试')
    expect(wrapper.find('.results__table').exists()).toBe(false)
  })

  it('renders pushed summary table from testrun:result bridge event', async () => {
    const wrapper = await mountWithChallenge()

    expect(wrapper.find('.results__title').text()).toBe('云端测试结果')

    window.__cqBridge?.emit(
      JSON.stringify({
        topic: TOPIC_TESTRUN_RESULT,
        payload: JSON.stringify({
          challengeId: 'c-1',
          passed: 1,
          total: 2,
          rows: [
            { input: '1', expected: '2', actual: '2', passed: true },
            { input: '3', expected: '4', actual: '5', passed: false },
          ],
        }),
      }),
    )
    await flushPromises()

    expect(wrapper.find('.results__summary').text()).toContain('1/2')
    expect(wrapper.findAll('.results__table tbody tr')).toHaveLength(2)
    expect(wrapper.find('.mark--pass').text()).toBe('通过')
    expect(wrapper.find('.mark--fail').text()).toBe('失败')
  })

  it('titles example-run results distinctly when mode=examples pushed', async () => {
    const wrapper = await mountWithChallenge()

    window.__cqBridge?.emit(
      JSON.stringify({
        topic: TOPIC_TESTRUN_RESULT,
        payload: JSON.stringify({
          challengeId: 'c-1',
          passed: 2,
          total: 3,
          mode: 'examples',
          rows: [
            { input: '[2,7,11,15]\n9', expected: '[0,1]', actual: '[0,1]', passed: true },
            { input: '[3,2,4]\n6', expected: '[1,0]', actual: '[1,0]', passed: true },
            { input: '[3,3]\n6', expected: '[2,0]', actual: '[0,2]', passed: false },
          ],
        }),
      }),
    )
    await flushPromises()

    expect(wrapper.find('.results__title').text()).toBe('全部示例测试结果')
    expect(wrapper.find('.results__summary').text()).toContain('2/3')
    expect(wrapper.findAll('.results__table tbody tr')).toHaveLength(3)
  })

  it('drops late result pushed for another challenge (2.4.1)', async () => {
    const wrapper = await mountWithChallenge()

    // 上一题(他题挑战)云测迟到完成:推送到达时页面已切到 c-1——结果与劫持均不得生效
    window.__cqBridge?.emit(
      JSON.stringify({
        topic: TOPIC_TESTRUN_RESULT,
        payload: JSON.stringify({
          challengeId: 'c-old',
          passed: 9,
          total: 9,
          rows: [{ input: 'x', expected: 'y', actual: 'y', passed: true }],
        }),
      }),
    )
    await flushPromises()

    // 结果区不混入他题数据,页面 challengeId 不被劫持回旧题
    expect(wrapper.find('.results__summary').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('9/9')
    expect(wrapper.text()).toContain('两数之和') // 仍是 c-1 的用例列表

    // 他题 busy 广播不影响本页(busy 已按 challengeId 过滤,同守卫语义)
    window.__cqBridge?.emit(
      JSON.stringify({
        topic: TOPIC_CHALLENGE_BUSY,
        payload: JSON.stringify({ kind: 'test', challengeId: 'c-old', running: true }),
      }),
    )
    await flushPromises()
    expect(wrapper.find('.toolbar .btn[disabled]').exists()).toBe(false)
  })

  it('renders compile error text instead of table when errorText pushed', async () => {
    const wrapper = await mountWithChallenge()

    window.__cqBridge?.emit(
      JSON.stringify({
        topic: TOPIC_TESTRUN_RESULT,
        payload: JSON.stringify({
          challengeId: 'c-1',
          passed: 0,
          total: 0,
          rows: [],
          errorKind: 'compile',
          errorText: 'Line 3: expectation failed',
        }),
      }),
    )
    await flushPromises()

    expect(wrapper.find('.results__error').text()).toContain('Line 3: expectation failed')
    expect(wrapper.find('.results__table').exists()).toBe(false)
    expect(wrapper.text()).toContain('编译错误')
  })

  it('sends testrun:run with payload when toolbar buttons clicked', async () => {
    const cqSend = vi.fn()
    window.cqSend = cqSend
    const wrapper = await mountWithChallenge()
    cqSend.mockClear()

    const buttons = wrapper.findAll('.toolbar .btn')
    expect(buttons.map((b) => b.text())).toEqual(['提交测试', '全示例测试', '提交'])

    await buttons[0]!.trigger('click')
    await buttons[1]!.trigger('click')
    const sent = cqSend.mock.calls.map((call) => JSON.parse(String(call[0])))
    expect(sent).toEqual([
      { topic: 'testrun:run', payload: JSON.stringify({ challengeId: 'c-1', mode: 'cases' }) },
      { topic: 'testrun:run', payload: JSON.stringify({ challengeId: 'c-1', mode: 'examples' }) },
    ])
    await buttons[2]!.trigger('click')
    expect(JSON.parse(String(cqSend.mock.calls[2]![0])).topic).toBe('submission:submit')
  })

  it('disables three action buttons while busy and restores after', async () => {
    const wrapper = await mountWithChallenge()
    const buttons = wrapper.findAll('.toolbar .btn')

    const busy = (running: boolean): void => {
      window.__cqBridge?.emit(
        JSON.stringify({
          topic: TOPIC_CHALLENGE_BUSY,
          payload: JSON.stringify({ kind: 'test', challengeId: 'c-1', running }),
        }),
      )
    }
    busy(true)
    await flushPromises()
    expect(buttons[0]!.text()).toBe('测试中…')
    expect(buttons[0]!.attributes('disabled')).toBeDefined()
    expect(buttons[1]!.attributes('disabled')).toBeDefined()
    expect(buttons[2]!.attributes('disabled')).toBeUndefined()

    busy(false)
    await flushPromises()
    expect(buttons[0]!.text()).toBe('提交测试')
    expect(buttons[1]!.attributes('disabled')).toBeUndefined()
  })

  it('disables action buttons when no challenge is selected', async () => {
    window.history.replaceState({}, '', '/testcases/')
    const wrapper = mount(TestCasesApp)
    await flushPromises()

    const buttons = wrapper.findAll('.toolbar .btn')
    expect(buttons).toHaveLength(3)
    buttons.forEach((b) => expect(b.attributes('disabled')).toBeDefined())
  })

  it('clears bridge readiness polling timer on unmount', () => {
    vi.useFakeTimers()
    try {
      window.cqSend = undefined
      window.history.replaceState({}, '', '/testcases/?challengeId=c-1')
      stubFetch()
      const wrapper = mount(TestCasesApp)
      activeWrapper = wrapper

      expect(vi.getTimerCount()).toBe(1)
      wrapper.unmount()
      activeWrapper = null

      const cqSend = vi.fn()
      window.cqSend = cqSend
      vi.advanceTimersByTime(6000)

      expect(cqSend).not.toHaveBeenCalled()
      expect(vi.getTimerCount()).toBe(0)
    } finally {
      window.cqSend = undefined
      vi.useRealTimers()
    }
  })
})
