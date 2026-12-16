/**
 * 1.5.0:testcases 页(右窗「测试用例」tab)——URL challengeId 拉列表/来源徽标/
 * 行内编辑 CRUD 调用/云端测试结果区三态(空/汇总表格/CE 全文)/桥推送采纳新挑战。
 * 2.5.0:三钮图标与 title、删除两步确认(5s 超时还原)、多行摘要「(N 行)」标记、
 * busy 60s 超时兜底 toast、提交成功 toast。
 */
import { afterEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { nextTick } from 'vue'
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

  it('deletes a case only after two-step confirm click', async () => {
    items = [{ id: 't-9', input: 'a', expected: 'b', source: 'USER' }]
    const wrapper = await mountWithChallenge()

    await wrapper.find('.case__summary').trigger('click')
    const del = wrapper.find('.btn--danger')
    await del.trigger('click')
    await flushPromises()
    // 首点只进入确认态,不删
    expect(deleted).toEqual([])
    expect(del.text()).toBe('确认删除？')

    await del.trigger('click')
    await flushPromises()
    expect(deleted).toEqual(['t-9'])
  })

  it('restores delete button text after 5s confirm timeout', async () => {
    // 只 fake setTimeout/ clearTimeout:flushPromises 走真实 setImmediate 不被冻结
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    try {
      items = [{ id: 't-9', input: 'a', expected: 'b', source: 'USER' }]
      const wrapper = await mountWithChallenge()
      await wrapper.find('.case__summary').trigger('click')
      const del = wrapper.find('.btn--danger')
      await del.trigger('click')
      expect(del.text()).toBe('确认删除？')

      vi.advanceTimersByTime(5000)
      await nextTick()
      expect(del.text()).toBe('删除')
      expect(deleted).toEqual([])
    } finally {
      vi.useRealTimers()
    }
  })

  it('marks multiline case summaries with line count', async () => {
    items = [
      { id: 't-1', input: '[2,7,11,15]\n9', expected: '[0,1]', source: 'PLATFORM' },
      { id: 't-2', input: '1 2 3', expected: 'a\nb\nc', source: 'USER' },
    ]
    const wrapper = await mountWithChallenge()

    const rows = wrapper.findAll('.case__summary')
    expect(rows[0]!.find('.case__input').text()).toBe('[2,7,11,15]（2 行）')
    expect(rows[0]!.find('.case__expected').text()).toBe('[0,1]')
    expect(rows[1]!.find('.case__input').text()).toBe('1 2 3')
    expect(rows[1]!.find('.case__expected').text()).toBe('a（3 行）')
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
    // 2.5.0:三钮图标与 title 语义区分(测试类=run,提交=upload)
    expect(wrapper.findAll('.toolbar .cq-icon--run')).toHaveLength(2)
    expect(wrapper.find('.toolbar .cq-icon--upload').exists()).toBe(true)
    expect(buttons[0]!.attributes('title')).toBe('用当前用例跑云端测试')
    expect(buttons[1]!.attributes('title')).toBe('用题面全部示例跑云端测试')
    expect(buttons[2]!.attributes('title')).toBe('提交到平台评测')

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

  it('shows submitted toast when submit busy ends via bridge push', async () => {
    const wrapper = await mountWithChallenge()
    const busy = (running: boolean): void => {
      window.__cqBridge?.emit(
        JSON.stringify({
          topic: TOPIC_CHALLENGE_BUSY,
          payload: JSON.stringify({ kind: 'submit', challengeId: 'c-1', running }),
        }),
      )
    }

    busy(true)
    await flushPromises()
    expect(wrapper.findAll('.toolbar .btn')[2]!.text()).toBe('提交中…')

    // busy true→false 终态推送 = 提交成功信号 → toast
    busy(false)
    await flushPromises()
    const toast = wrapper.find('.toast')
    expect(toast.text()).toBe('已提交，结果将出现在提交记录')
    expect(toast.classes()).toContain('toast--ok')
  })

  it('auto-resets busy buttons with timeout toast when result push is lost', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    try {
      const wrapper = await mountWithChallenge()
      window.__cqBridge?.emit(
        JSON.stringify({
          topic: TOPIC_CHALLENGE_BUSY,
          payload: JSON.stringify({ kind: 'test', challengeId: 'c-1', running: true }),
        }),
      )
      await flushPromises()
      const run = wrapper.findAll('.toolbar .btn')[0]!
      expect(run.text()).toBe('测试中…')
      expect(run.attributes('disabled')).toBeDefined()

      // 60s 无 testrun:result / busy 终态推送:自动复位 + 超时 toast
      vi.advanceTimersByTime(60_000)
      await nextTick()
      expect(run.text()).toBe('提交测试')
      expect(run.attributes('disabled')).toBeUndefined()
      const toast = wrapper.find('.toast')
      expect(toast.text()).toBe('等待云端结果超时，请稍后刷新')
      expect(toast.classes()).toContain('toast--error')
    } finally {
      vi.useRealTimers()
    }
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
