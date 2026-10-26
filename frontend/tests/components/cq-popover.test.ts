/**
 * WP77:通用弹层组件测试——默认关闭/开合切换/Esc 关闭/点击外关闭/aria 状态。
 */
import { afterEach, describe, expect, it } from 'vitest'
import { nextTick } from 'vue'
import { enableAutoUnmount, mount } from '@vue/test-utils'
import CqPopover from '../../src/components/CqPopover.vue'

enableAutoUnmount(afterEach)

function mountPopover(): ReturnType<typeof mount> {
  return mount(CqPopover, {
    props: { label: '账号' },
    slots: { default: '<ul class="menu"><li>力扣</li></ul>' },
  })
}

function trigger(wrapper: ReturnType<typeof mount>) {
  return wrapper.find('button')
}

describe('CqPopover', () => {
  it('默认关闭:浮层不渲染,trigger 带 aria-haspopup 且 aria-expanded=false', () => {
    const wrapper = mountPopover()
    expect(wrapper.find('.cq-popover__panel').exists()).toBe(false)
    const btn = trigger(wrapper)
    expect(btn.attributes('aria-haspopup')).toBe('true')
    expect(btn.attributes('aria-expanded')).toBe('false')
    expect(btn.text()).toContain('账号')
  })

  it('点击 trigger 开合切换:浮层渲染默认 slot 内容,aria-expanded 随动', async () => {
    const wrapper = mountPopover()
    await trigger(wrapper).trigger('click')
    expect(wrapper.find('.cq-popover__panel').exists()).toBe(true)
    expect(wrapper.text()).toContain('力扣')
    expect(trigger(wrapper).attributes('aria-expanded')).toBe('true')

    await trigger(wrapper).trigger('click')
    expect(wrapper.find('.cq-popover__panel').exists()).toBe(false)
    expect(trigger(wrapper).attributes('aria-expanded')).toBe('false')
  })

  it('Esc 关闭打开的浮层', async () => {
    const wrapper = mountPopover()
    await trigger(wrapper).trigger('click')
    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }))
    await nextTick()
    expect(wrapper.find('.cq-popover__panel').exists()).toBe(false)
  })

  it('点击浮层内部不关,点击浮层外关闭', async () => {
    const wrapper = mountPopover()
    await trigger(wrapper).trigger('click')
    // 点击浮层内部:不关
    await wrapper.find('.cq-popover__panel').trigger('mousedown')
    expect(wrapper.find('.cq-popover__panel').exists()).toBe(true)
    // 点击组件外(document.body):关闭
    document.body.dispatchEvent(new MouseEvent('mousedown', { bubbles: true }))
    await nextTick()
    expect(wrapper.find('.cq-popover__panel').exists()).toBe(false)
  })
})
