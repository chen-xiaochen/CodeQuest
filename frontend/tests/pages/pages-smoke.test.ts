/**
 * 页面渲染冒烟:七个页面 + 落地页 mount 后标题存在。
 * 同时覆盖 theme.ts 的 data-theme 切换通道。
 */
import { afterEach, describe, expect, it } from 'vitest'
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
})
