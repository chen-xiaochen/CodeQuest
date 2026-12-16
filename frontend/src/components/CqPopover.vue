<script setup lang="ts">
/**
 * WP77:轻量通用弹层(Trigger 按钮 + 浮层,默认 slot 承载内容)。
 * 账号菜单/筛选弹层等(WP78)复用;不引外部依赖,样式走 --cq-* 变量。
 */
import { onBeforeUnmount, onMounted, ref } from 'vue'
import CqIcon, { type CqIconName } from './CqIcon.vue'

/** WP2:可选前置图标名(渲染在 label 前,如账号弹层 user/评分设置 gear)。 */
defineProps<{ label?: string; icon?: CqIconName }>()

const open = ref(false)
const root = ref<HTMLElement | null>(null)

function toggle(): void {
  open.value = !open.value
}

function close(): void {
  open.value = false
}

function onKeydown(event: KeyboardEvent): void {
  if (open.value && event.key === 'Escape') close()
}

function onDocMouseDown(event: MouseEvent): void {
  if (open.value && root.value && !root.value.contains(event.target as Node)) close()
}

onMounted(() => {
  document.addEventListener('keydown', onKeydown)
  document.addEventListener('mousedown', onDocMouseDown)
})

onBeforeUnmount(() => {
  document.removeEventListener('keydown', onKeydown)
  document.removeEventListener('mousedown', onDocMouseDown)
})
</script>

<template>
  <div ref="root" class="cq-popover">
    <button
      type="button"
      class="cq-popover__trigger"
      :aria-expanded="open"
      aria-haspopup="true"
      @click="toggle"
    >
      <CqIcon v-if="icon" :name="icon" />{{ label
      }}<span class="cq-popover__caret" aria-hidden="true"><CqIcon name="caret" :size="8" /></span>
    </button>
    <div v-if="open" class="cq-popover__panel">
      <slot />
    </div>
  </div>
</template>

<style scoped>
.cq-popover {
  position: relative;
  display: inline-block;
}

.cq-popover__trigger {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 4px 10px;
  border: 1px solid var(--cq-border);
  border-radius: 6px;
  background: var(--cq-panel);
  color: var(--cq-fg);
  font-size: 12px;
  cursor: pointer;
}

.cq-popover__trigger:hover {
  border-color: var(--cq-accent);
  color: var(--cq-accent);
}

.cq-popover__caret {
  color: var(--cq-muted);
  font-size: 10px;
}

.cq-popover__panel {
  position: absolute;
  top: calc(100% + 4px);
  right: 0;
  z-index: 30;
  min-width: 100%;
  padding: 8px;
  border: 1px solid var(--cq-border);
  border-radius: 8px;
  background: var(--cq-panel-raised);
  box-shadow: 0 4px 16px rgba(0, 0, 0, 0.16);
}
</style>
