<script lang="ts">
/**
 * WP2:统一图标组件——name prop + 内部 SVG path 表(16 个,全部手写,不引外部依赖)。
 * 14×14 viewBox、currentColor、stroke-width 1.4、fill none、圆角端点,与题面页
 * 既有内联 SVG(review/hints 图标钮)同风格;size 默认 12;一律装饰性 aria-hidden。
 */
export type CqIconName =
  | 'check'
  | 'star'
  | 'starOutline'
  | 'spark'
  | 'plus'
  | 'minus'
  | 'externalLink'
  | 'user'
  | 'gear'
  | 'caret'
  | 'close'
  | 'arrowLeft'
  | 'arrowRight'
  | 'refresh'
  | 'run'
  | 'upload'
</script>

<script setup lang="ts">
withDefaults(defineProps<{ name: CqIconName; size?: number }>(), { size: 12 })

/** name → path d 列表;filled = currentColor 实心(star/run),其余 stroke 描边。 */
const ICONS: Record<CqIconName, { paths: string[]; filled?: boolean }> = {
  check: { paths: ['M2.6 7.4 5.8 10.6 11.4 3.4'] },
  star: { paths: ['M7 1.5 8.6 5.3 12.7 5.7 9.6 8.3 10.5 12.4 7 10.2 3.5 12.4 4.4 8.3 1.3 5.7 5.4 5.3Z'], filled: true },
  starOutline: { paths: ['M7 1.5 8.6 5.3 12.7 5.7 9.6 8.3 10.5 12.4 7 10.2 3.5 12.4 4.4 8.3 1.3 5.7 5.4 5.3Z'] },
  spark: { paths: ['M7 1.5C7.7 4.3 9.7 6.3 12.5 7 9.7 7.7 7.7 9.7 7 12.5 6.3 9.7 4.3 7.7 1.5 7 4.3 6.3 6.3 4.3 7 1.5Z'] },
  plus: { paths: ['M7 3v8M3 7h8'] },
  minus: { paths: ['M3 7h8'] },
  externalLink: {
    paths: [
      'M8.8 1.8h3.4v3.4',
      'M5.8 8.2 12.2 1.8',
      'M10.5 7.6v3.5a1.2 1.2 0 0 1-1.2 1.2H2.9a1.2 1.2 0 0 1-1.2-1.2V4.7a1.2 1.2 0 0 1 1.2-1.2h3.5',
    ],
  },
  user: {
    paths: [
      'M4.8 4.9a2.2 2.2 0 0 1 4.4 0a2.2 2.2 0 0 1-4.4 0',
      'M2.9 12.1c.4-2.6 2.1-3.9 4.1-3.9s3.7 1.3 4.1 3.9',
    ],
  },
  gear: {
    paths: [
      'M10.92 5.65 12.58 5.08 11.45 3.13 10.13 4.28 7.79 2.93 8.13 1.21 5.87 1.21 6.21 2.93 3.87 4.28 2.55 3.13 1.42 5.08 3.08 5.65 3.08 8.35 1.42 8.92 2.55 10.87 3.87 9.72 6.21 11.07 5.87 12.79 8.13 12.79 7.79 11.07 10.13 9.72 11.45 10.87 12.58 8.92 10.92 8.35Z',
      'M4.95 7a2.05 2.05 0 0 1 4.1 0a2.05 2.05 0 0 1-4.1 0',
    ],
  },
  caret: { paths: ['M3.5 5.6 7 9.1 10.5 5.6'] },
  close: { paths: ['M3.8 3.8 10.2 10.2M10.2 3.8 3.8 10.2'] },
  arrowLeft: { paths: ['M11.5 7H2.5M5.5 4 2.5 7l3 3'] },
  arrowRight: { paths: ['M2.5 7h9M8.5 4l3 3-3 3'] },
  refresh: {
    paths: [
      'M12.25 7A5.25 5.25 0 1 1 7 1.75c1.47 0 2.88.58 3.93 1.6l1.32 1.32',
      'M12.25 1.75v2.92H9.33',
    ],
  },
  run: { paths: ['M5 2.8v8.4L11.4 7Z'], filled: true },
  upload: {
    paths: [
      'M12.25 8.75v2.33a1.17 1.17 0 0 1-1.17 1.17H2.92a1.17 1.17 0 0 1-1.17-1.17V8.75',
      'M9.9 4.7 7 1.8 4.1 4.7',
      'M7 1.8v7',
    ],
  },
}
</script>

<template>
  <svg
    class="cq-icon"
    :class="`cq-icon--${name}`"
    viewBox="0 0 14 14"
    :width="size"
    :height="size"
    aria-hidden="true"
    focusable="false"
  >
    <path
      v-for="(d, index) in ICONS[name].paths"
      :key="index"
      :d="d"
      :fill="ICONS[name].filled ? 'currentColor' : 'none'"
      :stroke="ICONS[name].filled ? undefined : 'currentColor'"
      stroke-width="1.4"
      stroke-linecap="round"
      stroke-linejoin="round"
    />
  </svg>
</template>

<style scoped>
/* 行内基线对齐(与文字混排),flex 容器内不被压缩 */
.cq-icon {
  display: inline-block;
  flex: none;
  vertical-align: -0.125em;
}
</style>
