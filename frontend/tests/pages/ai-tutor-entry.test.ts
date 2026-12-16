/**
 * 2.5.0:题面页「AI 伴学」就地生成入口——三态状态机(idle → generating → ready)。
 * 点按不跳转:pending 期间按钮 loading 且不发 ai:tutor:open → 后台生成 8 层并写
 * 缓存(共享 ai-tutor/generate 通道)→ 完成 toast「AI 伴学已就绪」→ 再点才发
 * ai:tutor:open 跳转;失败 toast 错误文案并复位可重试;已有 layers 缓存时挂载即 ready。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import ProblemViewApp from '../../src/pages/problem-view/App.vue'
import { clearUserContestCache } from '../../src/lib/api'
import { resetGlobalBridgeHook } from '../../src/bridge/cq-bridge'

type MockResponse = { status: number; body: unknown; text?: string }
type FetchHandler = (
  url: string,
  init?: RequestInit,
) => MockResponse | undefined | Promise<MockResponse | undefined>

let handler: FetchHandler = () => undefined
let requests: Array<{ url: string; method: string }> = []
/** cqSend 桥发送记录(信封协议)。 */
let sentMessages: Array<{ topic: string; payload: Record<string, unknown> }> = []

function jsonResponse(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  })
}

/** AI 生成应答(与 ai-tutor.test.ts 的 stub 协议对齐;testCases 走导入桥)。 */
const AI_LAYERS_BODY = {
  layers: Array.from({ length: 8 }, (_, i) => ({ stage: i + 1, title: `层${i + 1}`, content: `**内容 ${i + 1}**` })),
  testCases: [{ input: '[2,7]', expected: '[0,1]' }],
}

beforeEach(() => {
  handler = () => undefined
  requests = []
  localStorage.clear()
  clearUserContestCache()
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input)
      requests.push({ url, method: init?.method ?? 'GET' })
      const result = await handler(url, init)
      if (!result) return jsonResponse(404, { error: 'not-mocked' })
      if (result.text !== undefined) return new Response(result.text, { status: result.status })
      return jsonResponse(result.status, result.body)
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

/** 题面(detail 带 questionId;AI 生成端点可覆盖)。 */
function makeDetail(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    platform: 'leetcode',
    remoteId: 'two-sum',
    title: 'Two Sum',
    difficulty: 'Easy',
    url: 'https://leetcode.com/problems/two-sum/',
    content: '<p>Given an array.</p>',
    contentFormat: 'HTML',
    source: 'cache',
    questionId: '1',
    ...overrides,
  }
}

/** 题面页端点集(detail/solutions/custom.css/review today + AI hints 可覆盖)。 */
function problemViewHandler(options: { detail?: MockResponse; aiHints?: MockResponse } = {}): FetchHandler {
  return (url) => {
    if (url.includes('/api/ai/hints')) {
      return options.aiHints ?? { status: 200, body: AI_LAYERS_BODY }
    }
    if (url.includes('/solutions')) {
      return { status: 200, body: { platform: 'leetcode', remoteId: 'two-sum', items: [] } }
    }
    if (url.startsWith('/api/problem/')) {
      return options.detail ?? { status: 200, body: makeDetail() }
    }
    if (url.startsWith('/api/custom.css')) {
      return { status: 200, body: '', text: '' }
    }
    if (url.startsWith('/api/review/today')) {
      return { status: 200, body: { overdue: [], today: [], upcoming: [], totalTracked: 0 } }
    }
    return undefined
  }
}

/** 挂载题面页(附桥发送记录 stub)。 */
function openProblemView(query = 'platform=leetcode&remoteId=two-sum'): ReturnType<typeof mount> {
  window.history.replaceState({}, '', `/problem-view/?${query}`)
  sentMessages = []
  vi.stubGlobal('cqSend', (message: string) => {
    const envelope = JSON.parse(message) as { topic?: string; payload?: string | Record<string, unknown> }
    if (envelope.topic) {
      const payload =
        typeof envelope.payload === 'string' ? (JSON.parse(envelope.payload) as Record<string, unknown>) : envelope.payload ?? {}
      sentMessages.push({ topic: envelope.topic, payload })
    }
  })
  return mount(ProblemViewApp)
}

const tutorBtn = (wrapper: ReturnType<typeof mount>) => wrapper.find('.statement-header__ai')

describe('problem-view AI tutor entry (2.5.0)', () => {
  it('generates in place on first click, opens the AI tab only after ready + toast', async () => {
    // /api/ai/hints 挂门闩,先断言 pending 期行为再放行
    let releaseHints: (() => void) | null = null
    const base = problemViewHandler()
    handler = async (url, init) => {
      if (url.includes('/api/ai/hints')) {
        await new Promise<void>((resolve) => {
          releaseHints = resolve
        })
      }
      return base(url, init)
    }
    const wrapper = openProblemView()
    await flushPromises()

    // idle:「AI 伴学」胶囊,点击不跳转
    expect(tutorBtn(wrapper).text()).toContain('AI 伴学')
    await tutorBtn(wrapper).trigger('click')
    await flushPromises()

    // generating:loading 文案 + spark 图标 + 禁用;不发 ai:tutor:open(2.5.1 去 spinner 动画——JCEF GPU 黑屏)
    expect(tutorBtn(wrapper).text()).toContain('AI 分析中…')
    expect(tutorBtn(wrapper).find('.cq-icon--spark').exists()).toBe(true)
    expect(tutorBtn(wrapper).attributes('disabled')).toBeDefined()
    expect(sentMessages.find((m) => m.topic === 'ai:tutor:open')).toBeUndefined()

    releaseHints!()
    await flushPromises()

    // ready:「查看 AI 伴学」+ check 图标 + 完成 toast;缓存已写、特殊用例走导入桥
    expect(tutorBtn(wrapper).text()).toContain('查看 AI 伴学')
    expect(tutorBtn(wrapper).find('.cq-icon--check').exists()).toBe(true)
    expect(wrapper.find('.toast--ok').text()).toContain('AI 伴学已就绪')
    const cached = JSON.parse(localStorage.getItem('cq-ai-tutor-layers:leetcode:two-sum') ?? '{}') as {
      layers: unknown[]
      testCases: unknown[]
    }
    expect(cached.layers).toHaveLength(8)
    expect(sentMessages.find((m) => m.topic === 'ai:importTestCases')).toMatchObject({
      payload: { platform: 'leetcode', remoteId: 'two-sum' },
    })
    expect(sentMessages.find((m) => m.topic === 'ai:tutor:open')).toBeUndefined() // 完成不自动跳转

    // 再点:才发 ai:tutor:open 跳转右窗 AI tab
    await tutorBtn(wrapper).trigger('click')
    await flushPromises()
    expect(sentMessages.find((m) => m.topic === 'ai:tutor:open')).toMatchObject({
      payload: { platform: 'leetcode', remoteId: 'two-sum' },
    })
  })

  it('resets to idle with an error toast when generation fails, and retry works', async () => {
    handler = problemViewHandler({
      aiHints: { status: 500, body: { error: 'ai-error', message: '生成超时' } },
    })
    const wrapper = openProblemView()
    await flushPromises()

    await tutorBtn(wrapper).trigger('click')
    await flushPromises()

    // 失败:错误 toast + 按钮复位「AI 伴学」可重试,未跳转
    expect(wrapper.find('.toast--error').text()).toContain('[ai-error] 生成超时')
    expect(tutorBtn(wrapper).text()).toContain('AI 伴学')
    expect(tutorBtn(wrapper).attributes('disabled')).toBeUndefined()
    expect(sentMessages.find((m) => m.topic === 'ai:tutor:open')).toBeUndefined()

    // 重试放行为成功:进 ready
    handler = problemViewHandler()
    await tutorBtn(wrapper).trigger('click')
    await flushPromises()
    expect(tutorBtn(wrapper).text()).toContain('查看 AI 伴学')
  })

  it('mounts directly in ready state when the problem already has cached layers', async () => {
    localStorage.setItem(
      'cq-ai-tutor-layers:leetcode:two-sum',
      JSON.stringify({ layers: AI_LAYERS_BODY.layers, testCases: [] }),
    )
    handler = problemViewHandler()
    const wrapper = openProblemView()
    await flushPromises()

    // 挂载即就绪:免二次生成(零 AI 请求),再点即跳转
    expect(tutorBtn(wrapper).text()).toContain('查看 AI 伴学')
    expect(requests.some((r) => r.url.includes('/api/ai/hints'))).toBe(false)
    await tutorBtn(wrapper).trigger('click')
    await flushPromises()
    expect(sentMessages.find((m) => m.topic === 'ai:tutor:open')).toMatchObject({
      payload: { platform: 'leetcode', remoteId: 'two-sum' },
    })
  })
})
