<script lang="ts">
/** 评分列显隐与着色模式的 localStorage 持久化键。 */
const RATING_COLUMN_KEY = 'cq-problems-rating-column'
const RATING_COLOR_KEY = 'cq-problems-rating-color-mode'

/** 着色模式三选(默认分差;分差基准 = 用户竞赛分)。 */
export const RATING_COLOR_MODES: Array<{ value: 'diff' | 'absolute' | 'off'; label: string }> = [
  { value: 'diff', label: '分差' },
  { value: 'absolute', label: '绝对' },
  { value: 'off', label: '关闭' },
]

function readRatingSetting<T extends string>(key: string, valid: ReadonlyArray<T>, fallback: T): T {
  try {
    const value = localStorage.getItem(key)
    return valid.includes(value as T) ? (value as T) : fallback
  } catch {
    return fallback
  }
}

function writeRatingSetting(key: string, value: string): void {
  try {
    localStorage.setItem(key, value)
  } catch {
    // 隐私模式等 localStorage 不可用场景:仅影响记忆,不影响本次切换
  }
}
</script>

<script setup lang="ts">
/**
 * 评分设置弹层:承载评分列显隐、着色模式(localStorage 持久化)与评分区间输入。
 * 显隐与着色模式的状态与读写收口在本组件,初始化和切换均通过 emit 同步给父组件。
 */
import { ref } from 'vue'
import CqPopover from '../../components/CqPopover.vue'
import type { RatingColorMode } from '../../lib/lcRatingColor'

defineProps<{
  ratingMin: string | number
  ratingMax: string | number
}>()

const emit = defineEmits<{
  (e: 'changeShowColumn', visible: boolean): void
  (e: 'changeColorMode', mode: RatingColorMode): void
  (e: 'changeRatingMin', value: string | number): void
  (e: 'changeRatingMax', value: string | number): void
}>()

const showRatingColumn = ref(readRatingSetting(RATING_COLUMN_KEY, ['1', '0'] as const, '1') === '1')
const ratingColorMode = ref<RatingColorMode>(
  readRatingSetting(RATING_COLOR_KEY, ['diff', 'absolute', 'off'] as const, 'diff'),
)

// 初始化时同步持久化状态给父组件,确保首屏渲染与 localStorage 一致
emit('changeShowColumn', showRatingColumn.value)
emit('changeColorMode', ratingColorMode.value)

function onToggleColumn(event: Event): void {
  const visible = (event.target as HTMLInputElement).checked
  showRatingColumn.value = visible
  writeRatingSetting(RATING_COLUMN_KEY, visible ? '1' : '0')
  emit('changeShowColumn', visible)
}

function selectColorMode(mode: RatingColorMode): void {
  ratingColorMode.value = mode
  writeRatingSetting(RATING_COLOR_KEY, mode)
  emit('changeColorMode', mode)
}

function onRatingMinInput(event: Event): void {
  emit('changeRatingMin', (event.target as HTMLInputElement).value)
}

function onRatingMaxInput(event: Event): void {
  emit('changeRatingMax', (event.target as HTMLInputElement).value)
}
</script>

<template>
  <!-- 评分设置弹层(列显隐/着色模式/区间;类名沿用 .filter-bar__settings) -->
  <CqPopover icon="gear" label="评分设置" class="filter-bar__settings">
    <div class="filter-bar__settings-body">
      <label class="rating-ctrl__check">
        <input :checked="showRatingColumn" type="checkbox" @change="onToggleColumn" />
        显示评分列
      </label>
      <template v-if="showRatingColumn">
        <div class="rating-ctrl__chips" role="group" aria-label="评分着色模式">
          <button
            v-for="mode in RATING_COLOR_MODES"
            :key="mode.value"
            type="button"
            class="rating-chip"
            :class="{ 'rating-chip--on': ratingColorMode === mode.value }"
            :aria-pressed="ratingColorMode === mode.value"
            @click="selectColorMode(mode.value)"
          >
            {{ mode.label }}
          </button>
        </div>
        <!-- 区间过滤范围说明:常驻小字(不再只靠 hover title) -->
        <div class="rating-range">
          <input
            :value="ratingMin"
            type="number"
            min="0"
            max="4000"
            step="1"
            placeholder="最低"
            aria-label="评分下限"
            @input="onRatingMinInput"
          />
          <span class="rating-range__sep">–</span>
          <input
            :value="ratingMax"
            type="number"
            min="0"
            max="4000"
            step="1"
            placeholder="最高"
            aria-label="评分上限"
            @input="onRatingMaxInput"
          />
        </div>
        <p class="rating-range__note">评分区间仅作用于已加载条目</p>
      </template>
    </div>
  </CqPopover>
</template>

<style scoped>
/* 评分设置弹层 */
.filter-bar__settings-body {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 200px;
}

.rating-ctrl__check {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 12px;
  color: var(--cq-fg);
  white-space: nowrap;
  cursor: pointer;
}

.rating-ctrl__chips {
  display: inline-flex;
  gap: 4px;
}

.rating-chip {
  padding: 2px 8px;
  border: 1px solid var(--cq-border);
  border-radius: 999px;
  background: var(--cq-panel-raised);
  color: var(--cq-fg);
  font-size: 11px;
  cursor: pointer;
  white-space: nowrap;
}

.rating-chip:hover {
  border-color: var(--cq-accent);
}

.rating-chip--on {
  background: var(--cq-accent);
  border-color: var(--cq-accent);
  color: var(--cq-accent-fg);
}

.rating-range {
  display: flex;
  align-items: center;
  gap: 4px;
}

.rating-range input {
  width: 72px;
  font-size: 12px;
}

.rating-range__sep {
  color: var(--cq-muted);
}

/* 区间过滤范围说明(常驻 11px 小字) */
.rating-range__note {
  margin: 0;
  font-size: 11px;
  color: var(--cq-muted);
}
</style>
