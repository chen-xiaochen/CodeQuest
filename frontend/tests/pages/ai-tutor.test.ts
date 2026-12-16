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
    // 2.5.0:生成完成第 1 层自动展开并计入解锁(1/8 起步)
    expect(wrapper.text()).toContain('已解锁 1/8 层')
    expect((wrapper.findAll('.tutor-layer')[0].element as HTMLDetailsElement).open).toBe(true)
    expect((wrapper.findAll('.tutor-layer')[1].element as HTMLDetailsElement).open).toBe(false)
    // 完成 toast「已生成 N 层提示」
    expect(wrapper.text()).toContain('已生成 8 层提示')
    const cached = JSON.parse(localStorage.getItem('cq-ai-tutor-layers:leetcode:two-sum') ?? '{}') as {
      layers: unknown[]
      testCases: unknown[]
    }
    expect(cached.layers).toHaveLength(8)
    expect(cached.testCases).toHaveLength(2)
    // 自动展开第 1 层已持久化进解锁缓存
    expect(JSON.parse(localStorage.getItem('cq-ai-tutor-unlocked:leetcode:two-sum') ?? '[]')).toEqual([1])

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

  it('auto-expands the first layer when unlocked cache is missing but layers cached', async () => {
    // 题面页生成后首次进 AI 页:unlocked 缓存缺失 → 自动展开+计入第 1 层
    localStorage.setItem(
      'cq-ai-tutor-layers:leetcode:two-sum',
      JSON.stringify({ layers: LAYERS_BODY.layers, testCases: LAYERS_BODY.testCases }),
    )
    stubFetch(true)
    const wrapper = mountTutor()
    await flushPromises()

    expect(wrapper.findAll('.tutor-layer').length).toBe(8)
    expect(wrapper.text()).toContain('已解锁 1/8 层')
    expect((wrapper.findAll('.tutor-layer')[0].element as HTMLDetailsElement).open).toBe(true)
    expect((wrapper.findAll('.tutor-layer')[1].element as HTMLDetailsElement).open).toBe(false)
    expect(JSON.parse(localStorage.getItem('cq-ai-tutor-unlocked:leetcode:two-sum') ?? '[]')).toEqual([1])
    expect(sentMessages.filter((m) => m.topic === 'ai:importTestCases')).toHaveLength(0) // 恢复不重导入
  })

  it('restores strictly when unlocked cache exists as an empty array (no auto-expand)', async () => {
    localStorage.setItem('cq-ai-tutor-layers:leetcode:two-sum', JSON.stringify({ layers: LAYERS_BODY.layers }))
    localStorage.setItem('cq-ai-tutor-unlocked:leetcode:two-sum', JSON.stringify([]))
    stubFetch(true)
    const wrapper = mountTutor()
    await flushPromises()

    expect(wrapper.text()).toContain('已解锁 0/8 层') // 空数组 = 缓存存在,严格按缓存恢复
    expect((wrapper.findAll('.tutor-layer')[0].element as HTMLDetailsElement).open).toBe(false)
  })

  it('counts unlocked layers on details toggle and persists', async () => {
    stubFetch(true)
    const wrapper = mountTutor()
    await flushPromises()

    await wrapper.find('.tutor-btn').trigger('click')
    await flushPromises()

    // 第 1 层生成完已自动展开计入(1/8 起步);点开第 2 层 → 2/8 并持久化
    expect(wrapper.text()).toContain('已解锁 1/8 层')
    const second = wrapper.findAll('.tutor-layer')[1]
    ;(second.element as HTMLDetailsElement).open = true
    await second.trigger('toggle')
    await flushPromises()

    expect(wrapper.text()).toContain('已解锁 2/8 层')
    expect(localStorage.getItem('cq-ai-tutor-unlocked:leetcode:two-sum')).toContain('2')
  })

  it('regenerate is one-click: 8 layers return with no intermediate empty state, guarded while pending', async () => {
    // /api/ai/hints 挂在门闩上,先观察 pending 期行为再放行
    let releaseHints: (() => void) | null = null
    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: string | URL | Request) => {
        const url = String(input)
        if (url.includes('/api/ai/config')) {
          return new Response(JSON.stringify(CONFIGURED_BODY), { status: 200 })
        }
        if (url.includes('/api/ai/hints')) {
          await new Promise<void>((resolve) => {
            releaseHints = resolve
          })
          return new Response(JSON.stringify(LAYERS_BODY), { status: 200 })
        }
        return new Response(JSON.stringify({}), { status: 404 })
      }),
    )
    localStorage.setItem(
      'cq-ai-tutor-layers:leetcode:two-sum',
      JSON.stringify({ layers: LAYERS_BODY.layers, testCases: LAYERS_BODY.testCases }),
    )
    localStorage.setItem('cq-ai-tutor-unlocked:leetcode:two-sum', JSON.stringify([1, 2, 3]))
    const wrapper = mountTutor()
    await flushPromises()

    expect(wrapper.text()).toContain('已解锁 3/8 层')

    await wrapper.find('.tutor-btn--ghost').trigger('click')
    await flushPromises()

    // pending 期:按钮禁用防重入、页头徽标换「AI 生成中…」、旧 8 层保持显示(无中间空态)
    const regenBtn = wrapper.find('.tutor-btn--ghost')
    expect(regenBtn.attributes('disabled')).toBeDefined()
    expect(wrapper.text()).toContain('AI 生成中…')
    expect(wrapper.findAll('.tutor-layer').length).toBe(8)
    // 缓存已清(重新生成花 token,刻意为之)
    expect(localStorage.getItem('cq-ai-tutor-layers:leetcode:two-sum')).toBeNull()
    expect(localStorage.getItem('cq-ai-tutor-unlocked:leetcode:two-sum')).toBeNull()

    releaseHints!()
    await flushPromises()

    // 完成:8 层直接回来,解锁进度重置 1/8 + 完成 toast,按钮恢复可点
    expect(wrapper.findAll('.tutor-layer').length).toBe(8)
    expect(wrapper.text()).toContain('已解锁 1/8 层')
    expect(wrapper.text()).toContain('已生成 8 层提示')
    expect(wrapper.find('.tutor-btn--ghost').attributes('disabled')).toBeUndefined()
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
    // 2.5.0:诊断成功首块自动展开 + 完成 toast
    expect(reviewDetails[0].attributes('open')).toBeDefined()
    expect(reviewDetails[1].attributes('open')).toBeUndefined()
    expect(wrapper.text()).toContain('AI 诊断完成')
    // 点开诊断块不计入 8 层解锁刻度(仍为生成完成的 1/8)
    ;(reviewDetails[2].element as HTMLDetailsElement).open = true
    await reviewDetails[2].trigger('toggle')
    await flushPromises()
    expect(wrapper.text()).toContain('已解锁 1/8 层')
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
