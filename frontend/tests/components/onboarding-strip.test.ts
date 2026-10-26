/**
 * WP77:新用户引导条测试——无记忆首显/关闭写记忆/已记忆渲染 null。
 */
import { beforeEach, describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import OnboardingStrip from '../../src/components/OnboardingStrip.vue'

const COPY = '浏览无需登录 · 点题目看题面 · 一键开刷生成工作区 · 提交时再登录'

beforeEach(() => {
  localStorage.clear()
})

describe('OnboardingStrip', () => {
  it('无记忆时首次渲染引导文案', () => {
    const wrapper = mount(OnboardingStrip)
    expect(wrapper.find('.onboarding').exists()).toBe(true)
    expect(wrapper.text()).toContain(COPY)
  })

  it('点击关闭:写入 cq-problems-onboarded=1 且本组件不再渲染', async () => {
    const wrapper = mount(OnboardingStrip)
    await wrapper.find('.onboarding__close').trigger('click')
    expect(localStorage.getItem('cq-problems-onboarded')).toBe('1')
    expect(wrapper.find('.onboarding').exists()).toBe(false)
  })

  it('已记忆(=1)挂载即不渲染(null)', () => {
    localStorage.setItem('cq-problems-onboarded', '1')
    const wrapper = mount(OnboardingStrip)
    expect(wrapper.find('.onboarding').exists()).toBe(false)
    expect(wrapper.text()).toBe('')
  })
})
