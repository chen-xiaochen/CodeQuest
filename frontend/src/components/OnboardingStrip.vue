<script setup lang="ts">
/**
 * WP77:新用户引导条——无 localStorage 记忆时首显,关闭写 '1' 后不再出现。
 * 本组件仅交付本体,由 WP78 挂载进题库页。
 */
import { ref } from 'vue'
import CqIcon from './CqIcon.vue'

/** 关闭记忆键('1'=已关闭不再显示);读写 try/catch 同 App.vue 既有惯例。 */
const STORAGE_KEY = 'cq-problems-onboarded'

function readDismissed(): boolean {
  try {
    return localStorage.getItem(STORAGE_KEY) === '1'
  } catch {
    return false
  }
}

const visible = ref(!readDismissed())

function dismiss(): void {
  visible.value = false
  try {
    localStorage.setItem(STORAGE_KEY, '1')
  } catch {
    // 隐私模式等 localStorage 不可用场景:仅影响下次是否重显
  }
}
</script>

<template>
  <p v-if="visible" class="onboarding">
    <span class="onboarding__text">浏览无需登录 · 点题目看题面 · 一键开刷生成工作区 · 提交时再登录</span>
    <button type="button" class="onboarding__close" aria-label="关闭引导" @click="dismiss"><CqIcon name="close" /></button>
  </p>
</template>

<style scoped>
.onboarding {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 0 0 10px;
  padding: 8px 12px;
  border: 1px solid var(--cq-accent);
  border-radius: 8px;
  background: var(--cq-accent-soft);
  color: var(--cq-fg);
  font-size: 12px;
}

.onboarding__text {
  flex: 1;
}

.onboarding__close {
  padding: 2px 4px;
  border: none;
  background: transparent;
  color: var(--cq-accent);
  font-size: 12px;
  cursor: pointer;
}

.onboarding__close:hover {
  color: var(--cq-fg);
}
</style>
