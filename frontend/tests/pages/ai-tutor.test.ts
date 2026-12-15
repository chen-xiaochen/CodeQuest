/**
 * 2.3.0:AI 伴学独立页——未配置引导 / 全量生成 / 缓存续看 / 解锁计数 N/8 / 重新生成。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { resetGlobalBridgeHook } from '../../src/bridge/cq-bridge'
import AiTutorApp from '../../src/pages/ai-tutor/App.vue'

const CONFIGURED_BODY = { configured: true, model: 'deepseek-chat', language: 'java' }
const UNCONFIGURED_BODY = { configured: false, language: 'java' }

/** 完整 8 层 + 特殊用例应答(stub 与后端协议对齐)。 */
const LAYERS_BODY = {
  layers: Array.from({ length: 8 }, (_, i) => ({ stage: i + 1, title: `层${i + 1}`, content: `**内容 ${i + 1}**` })),
  testCases: [
    { input: '[2,7]', expected: '[0,1]' },
    { input: '[3,3]', expected: '[0,1]' },
  ],
}

/** cqSend 桥发送 stub(断言导入桥消息)。 */
let sentMessages: Array<{ topic: string; payload: Record<string, unknown> }> = []

function stubFetch(configured: boolean): void {
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: string | URL | Request) => {
      const url = String(input)
      if (url.includes('/api/ai/config')) {
        return new Response(JSON.stringify(configured ? CONFIGURED_BODY : UNCONFIGURED_BODY), { status: 200 })
      }
      if (url.includes('/api/ai/hints')) {
        return new Response(JSON.stringify(LAYERS_BODY), { status: 200 })
      }
      return new Response(JSON.stringify({ error: 'http-error', message: 'HTTP 404' }), { status: 404 })
    }),
  )
}

/** URL 带 problem 参数挂载(`platform\tremoteId` 串;附桥发送 stub)。 */
function mountTutor(problem = 'leetcode\ttwo-sum'): ReturnType<typeof mount> {
  window.history.replaceState({}, '', `/ai-tutor/?problem=${encodeURIComponent(problem)}`)
  sentMessages = []
  // 信封协议:cqSend(JSON.stringify({topic, payload})),payload 为字符串化 JSON
  vi.stubGlobal('cqSend', (message: string) => {
    const envelope = JSON.parse(message) as { topic?: string; payload?: string | Record<string, unknown> }
    if (envelope.topic) {
      const payload =
        typeof envelope.payload === 'string' ? (JSON.parse(envelope.payload) as Record<string, unknown>) : envelope.payload ?? {}
      sentMessages.push({ topic: envelope.topic, payload })
    }
  })
  return mount(AiTutorApp)
}

beforeEach(() => {
  localStorage.clear()
})

afterEach(() => {
  vi.unstubAllGlobals()
  resetGlobalBridgeHook()
  localStorage.clear()
})

describe('ai-tutor page', () => {
  it('shows problem-less state when query param missing', async () => {
    stubFetch(true)
    window.history.replaceState({}, '', '/ai-tutor/')
    const wrapper = mount(AiTutorApp)
    await flushPromises()

    expect(wrapper.text()).toContain('尚未选择题目')
  })

  it('shows setup guide when unconfigured, and refresh re-probes', async () => {
    let configured = false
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

    configured = true
    await wrapper.findAll('.tutor-btn')[1].trigger('click')
    await flushPromises()

    expect(wrapper.text()).toContain('生成全部提示')
  })

  it('generates all layers in one request, caches them, and auto-imports special test cases', async () => {
    stubFetch(true)
    const wrapper = mountTutor()
    await flushPromises()

    expect(wrapper.text()).toContain('生成全部提示（8 层）')
    expect(wrapper.find('.tutor-layer').exists()).toBe(false)

    await wrapper.find('.tutor-btn').trigger('click')
    await flushPromises()

    expect(wrapper.findAll('.tutor-layer').length).toBe(8)
    expect(wrapper.text()).toContain('已解锁 0/8 层') // 生成完默认全收起
    const cached = JSON.parse(localStorage.getItem('cq-ai-tutor-layers:leetcode:two-sum') ?? '{}') as {
      layers: unknown[]
      testCases: unknown[]
    }
    expect(cached.layers).toHaveLength(8)
    expect(cached.testCases).toHaveLength(2)

    // 特殊用例自动导入:桥消息 + 回推成功提示
    const importMsg = sentMessages.find((m) => m.topic === 'ai:importTestCases')
    expect(importMsg).toMatchObject({ payload: { platform: 'leetcode', remoteId: 'two-sum' } })
    expect((importMsg?.payload.cases as unknown[]).length).toBe(2)

    const handler = (wrapper.vm.$ as unknown as { setupState: { handleImportResult: (p: unknown) => void } }).setupState
      .handleImportResult
    handler({ ok: true, count: 2 })
    await flushPromises()
    expect(wrapper.text()).toContain('已导入 2 个特殊测试用例')
  })

  it('restores cached layers without spending tokens', async () => {
    localStorage.setItem(
      'cq-ai-tutor-layers:leetcode:two-sum',
      JSON.stringify({ layers: LAYERS_BODY.layers, testCases: LAYERS_BODY.testCases }),
    )
    localStorage.setItem('cq-ai-tutor-unlocked:leetcode:two-sum', JSON.stringify([1, 2]))
    stubFetch(true)
    const wrapper = mountTutor()
    await flushPromises()

    expect(wrapper.findAll('.tutor-layer').length).toBe(8)
    expect(wrapper.text()).toContain('已解锁 2/8 层') // 解锁进度随缓存恢复
    expect(sentMessages.filter((m) => m.topic === 'ai:importTestCases')).toHaveLength(0) // 恢复不重导入
  })

  it('counts unlocked layers on details toggle and persists', async () => {
    stubFetch(true)
    const wrapper = mountTutor()
    await flushPromises()

    await wrapper.find('.tutor-btn').trigger('click')
    await flushPromises()

    // 点开第 1 层 → 计入解锁徽标(jsdom 不自动翻 open,手动置属性再触发 toggle)
    const first = wrapper.find('.tutor-layer')
    ;(first.element as HTMLDetailsElement).open = true
    await first.trigger('toggle')
    await flushPromises()

    expect(wrapper.text()).toContain('已解锁 1/8 层')
    expect(localStorage.getItem('cq-ai-tutor-unlocked:leetcode:two-sum')).toContain('1')
  })

  it('regenerate clears layers cache and unlocked progress', async () => {
    localStorage.setItem(
      'cq-ai-tutor-layers:leetcode:two-sum',
      JSON.stringify({ layers: LAYERS_BODY.layers, testCases: LAYERS_BODY.testCases }),
    )
    localStorage.setItem('cq-ai-tutor-unlocked:leetcode:two-sum', JSON.stringify([1, 2, 3]))
    stubFetch(true)
    const wrapper = mountTutor()
    await flushPromises()

    expect(wrapper.text()).toContain('已解锁 3/8 层')

    await wrapper.find('.tutor-btn--ghost').trigger('click')
    await flushPromises()

    expect(wrapper.find('.tutor-layer').exists()).toBe(false)
    expect(wrapper.text()).toContain('生成全部提示（8 层）')
    expect(localStorage.getItem('cq-ai-tutor-layers:leetcode:two-sum')).toBeNull()
    expect(localStorage.getItem('cq-ai-tutor-unlocked:leetcode:two-sum')).toBeNull()
  })

  it('code review sends bridge request and renders four sections on result', async () => {
    stubFetch(true)
    const wrapper = mountTutor()
    await flushPromises()

    // 先生成 8 层(解锁刻度徽标需 layers 存在)
    const generateBtn = wrapper.findAll('.tutor-btn').find((b) => b.text().includes('生成全部提示'))
    await generateBtn!.trigger('click')
    await flushPromises()

    const reviewBtn = wrapper.findAll('.tutor-btn').find((b) => b.text().includes('诊断我的代码'))
    expect(reviewBtn).toBeTruthy()
    await reviewBtn!.trigger('click')
    await flushPromises()

    // 桥消息已发(Kotlin 侧现读代码,前端只传定位)
    expect(sentMessages.find((m) => m.topic === 'ai:codeReview')).toMatchObject({
      payload: { platform: 'leetcode', remoteId: 'two-sum' },
    })

    // 回推四块 → 渲染(details 收起,不计数)
    const handler = (wrapper.vm.$ as unknown as { setupState: { handleCodeReviewResult: (p: unknown) => void } }).setupState
      .handleCodeReviewResult
    handler({
      ok: true,
      sections: [
        { stage: 1, title: '代码解读', content: '**解读**' },
        { stage: 2, title: '问题诊断', content: '无问题' },
        { stage: 3, title: '修改建议', content: '无建议' },
        { stage: 4, title: '优化方向', content: '已最优' },
      ],
    })
    await flushPromises()
    const reviewDetails = wrapper.findAll('.tutor-review .tutor-layer')
    expect(reviewDetails.length).toBe(4)
    expect(wrapper.text()).toContain('代码解读')
    // 点开诊断块不计入 8 层解锁刻度
    ;(reviewDetails[0].element as HTMLDetailsElement).open = true
    await reviewDetails[0].trigger('toggle')
    await flushPromises()
    expect(wrapper.text()).toContain('已解锁 0/8 层')
  })

  it('code review shows guidance error when not started coding', async () => {
    stubFetch(true)
    const wrapper = mountTutor()
    await flushPromises()

    const handler = (wrapper.vm.$ as unknown as { setupState: { handleCodeReviewResult: (p: unknown) => void } }).setupState
      .handleCodeReviewResult
    handler({ ok: false, error: '尚未开刷该题或入口文件为空——先「一键开刷」写下代码再来诊断' })
    await flushPromises()

    expect(wrapper.text()).toContain('先「一键开刷」')
  })
})
