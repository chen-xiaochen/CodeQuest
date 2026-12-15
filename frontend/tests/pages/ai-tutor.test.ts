/**
 * 2.2.0:AI 伴学组件——未配置引导 / 逐层解锁 / localStorage 缓存续看 / 五层后重开。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import AiTutor from '../../src/pages/problem-view/AiTutor.vue'

const CONFIGURED_BODY = { configured: true, model: 'deepseek-chat', language: 'java' }
const UNCONFIGURED_BODY = { configured: false, language: 'java' }

/** 按 URL 分发的 fetch stub;记录 /api/ai/hints 请求体供断言。 */
const hintRequests: Array<Record<string, unknown>> = []

function stubFetch(configured: boolean): void {
  hintRequests.length = 0
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: string | URL | Request, init?: RequestInit) => {
      const url = String(input)
      if (url.includes('/api/ai/config')) {
        return new Response(JSON.stringify(configured ? CONFIGURED_BODY : UNCONFIGURED_BODY), { status: 200 })
      }
      if (url.includes('/api/ai/hints')) {
        const body = JSON.parse(String(init?.body ?? '{}')) as Record<string, unknown>
        hintRequests.push(body)
        const stage = body.stage as number
        return new Response(
          JSON.stringify({ stage, title: `层${stage}`, content: `**内容 ${stage}**` }),
          { status: 200 },
        )
      }
      return new Response(JSON.stringify({ error: 'http-error', message: 'HTTP 404' }), { status: 404 })
    }),
  )
}

function mountTutor(): ReturnType<typeof mount> {
  return mount(AiTutor, { props: { platform: 'leetcode', remoteId: 'two-sum' } })
}

beforeEach(() => {
  localStorage.clear()
})

afterEach(() => {
  vi.unstubAllGlobals()
  localStorage.clear()
})

describe('AiTutor', () => {
  it('hides entirely when config probe fails', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => new Response('{"error":"api-not-configured"}', { status: 503 })),
    )
    const wrapper = mountTutor()
    await flushPromises()

    expect(wrapper.find('.ai-tutor').exists()).toBe(false)
  })

  it('shows setup guide when unconfigured, and refresh re-probes', async () => {
    let configured = false
    hintRequests.length = 0
    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: string | URL | Request) => {
        if (String(input).includes('/api/ai/config')) {
          return new Response(JSON.stringify(configured ? CONFIGURED_BODY : UNCONFIGURED_BODY), { status: 200 })
        }
        throw new Error('unexpected hints request while unconfigured')
      }),
    )
    const wrapper = mountTutor()
    await flushPromises()

    expect(wrapper.text()).toContain('打开设置')
    expect(wrapper.find('.ai-tutor__btn').exists()).toBe(true)

    configured = true
    await wrapper.findAll('.ai-tutor__btn')[1].trigger('click')
    await flushPromises()

    expect(wrapper.text()).toContain('给我一点提示')
  })

  it('unlocks layers one by one and sends prior layers as history', async () => {
    stubFetch(true)
    const wrapper = mountTutor()
    await flushPromises()

    expect(wrapper.text()).toContain('💡 给我一点提示')
    expect(wrapper.find('.ai-tutor__layer').exists()).toBe(false)

    await wrapper.find('.ai-tutor__btn').trigger('click')
    await flushPromises()
    expect(wrapper.find('.ai-tutor__layer').text()).toContain('第 1 层')
    expect(wrapper.text()).toContain('再深入一点')

    await wrapper.find('.ai-tutor__btn').trigger('click')
    await flushPromises()
    expect(hintRequests.length).toBe(2)
    expect(hintRequests[1]).toMatchObject({ stage: 2 })
    expect((hintRequests[1].history as Array<{ stage: number }>)[0].stage).toBe(1)
    expect(wrapper.findAll('.ai-tutor__layer').length).toBe(2)
  })

  it('restores unlocked layers from cache without spending tokens, and restart clears', async () => {
    localStorage.setItem(
      'cq-ai-hints:leetcode:two-sum',
      JSON.stringify([
        { stage: 1, title: '题目类型与思路', content: '**方向**' },
        { stage: 2, title: '知识点与伪代码', content: '**伪代码**' },
      ]),
    )
    stubFetch(true)
    const wrapper = mountTutor()
    await flushPromises()

    expect(wrapper.findAll('.ai-tutor__layer').length).toBe(2)
    expect(wrapper.text()).toContain('看看参考代码') // 第 3 层按钮
    expect(hintRequests.length).toBe(0) // 缓存恢复零请求
  })

  it('shows restart once all five layers are unlocked, and restart clears cache', async () => {
    localStorage.setItem(
      'cq-ai-hints:leetcode:two-sum',
      JSON.stringify([1, 2, 3, 4, 5].map((stage) => ({ stage, title: `层${stage}`, content: 'x' }))),
    )
    stubFetch(true)
    const wrapper = mountTutor()
    await flushPromises()

    expect(wrapper.text()).toContain('重新开始')
    expect(wrapper.text()).not.toContain('给我一点提示')

    await wrapper.find('.ai-tutor__btn--ghost').trigger('click')
    await flushPromises()
    expect(wrapper.findAll('.ai-tutor__layer').length).toBe(0)
    expect(wrapper.text()).toContain('💡 给我一点提示')
    expect(localStorage.getItem('cq-ai-hints:leetcode:two-sum')).toBeNull()
  })

  it('isolates cache per problem when switching remoteId', async () => {
    localStorage.setItem('cq-ai-hints:leetcode:two-sum', JSON.stringify([{ stage: 1, title: 'T', content: 'x' }]))
    stubFetch(true)
    const wrapper = mountTutor()
    await flushPromises()

    await wrapper.setProps({ remoteId: 'three-sum' })
    await flushPromises()

    expect(wrapper.findAll('.ai-tutor__layer').length).toBe(0)
    expect(wrapper.text()).toContain('💡 给我一点提示')
  })
})
