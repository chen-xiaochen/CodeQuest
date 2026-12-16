/**
 * 页面渲染冒烟:七个页面 + 落地页 mount 后标题存在。
 * 同时覆盖 theme.ts 的 data-theme 切换通道与落地页 echo 探测超时兜底(WP8)。
 */
import { afterEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import ProblemsApp from '../../src/pages/problems/App.vue'
import ContestApp from '../../src/pages/contest/App.vue'
import StatsApp from '../../src/pages/stats/App.vue'
import SearchApp from '../../src/pages/search/App.vue'
import ProblemViewApp from '../../src/pages/problem-view/App.vue'
import SubmissionsApp from '../../src/pages/submissions/App.vue'
import TestCasesApp from '../../src/pages/testcases/App.vue'
import LandingApp from '../../src/landing/App.vue'

const CASES = [
  ['problems', ProblemsApp, '题库'],
  ['contest', ContestApp, '竞赛'],
  ['stats', StatsApp, '统计'],
  ['search', SearchApp, '本地搜索'],
  ['problem-view', ProblemViewApp, '题面'],
  ['submissions', SubmissionsApp, '提交记录'],
] as const

describe('页面渲染冒烟', () => {
  afterEach(() => {
    document.documentElement.removeAttribute('data-theme')
  })

  for (const [name, app, title] of CASES) {
    it(`${name} 页面 mount 后标题存在`, () => {
      const wrapper = mount(app)
      expect(wrapper.text()).toContain(title)
      expect(wrapper.find('h1').exists()).toBe(true)
    })
  }

  it('testcases 页面 mount 后标题存在', async () => {
    window.history.replaceState({}, '', '/testcases/')
    const wrapper = mount(TestCasesApp)
    await flushPromises()
    expect(wrapper.text()).toContain('测试用例')
    wrapper.unmount()
  })

  it('landing 落地页 mount 后标题存在', () => {
    const wrapper = mount(LandingApp)
    expect(wrapper.find('h1').text()).toContain('OJ Hub')
  })

  it('landing 落地页列出八页面入口', () => {
    const wrapper = mount(LandingApp)
    const links = wrapper.findAll('.landing__link')
    expect(links.length).toBe(8)
    expect(wrapper.text()).toContain('测试用例')
    expect(wrapper.text()).toContain('AI 伴学')
  })

  it('landing 落地页 echo 探测 5s 超时兜底「未收到回复」', async () => {
    vi.useFakeTimers()
    // 有 cqSend 注入但不回复 = 真实桥无响应形态,5s 后兜底
    window.cqSend = () => {}
    const wrapper = mount(LandingApp)
    const echoButton = wrapper.findAll('.landing__probes button')[1]
    await echoButton.trigger('click')
    expect(wrapper.text()).toContain('等待 bridge:echo:reply 回复')

    vi.advanceTimersByTime(5000)
    vi.useRealTimers()
    await flushPromises()
    expect(wrapper.text()).toContain('未收到回复')

    wrapper.unmount()
    delete window.cqSend
  })
})
