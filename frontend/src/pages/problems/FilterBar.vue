<script lang="ts">
/**
 * WP78(方案 A):筛选行组件——状态/难度/题单三个正式下拉 + 知识点/高级筛选/
 * 评分设置三个 CqPopover 弹层 + 排序正式下拉。状态含新增第 5 档「未通过(非AC)」
 * (NOT_AC,本地过滤语义);排序五档中题号/难度带 sortBy 服务端重拉(分页归零,
 * 由父组件 reload 承担),评分档本地排序;题单/公司模式下题号/难度 disabled。
 * 排序档位常量由此导出,App.vue 消费(单一事实源)。
 */

/** WP70/WP78:排序五态——默认/题号/难度(服务端 sortBy)与评分↑↓(本地)。 */
export type SortMode = '' | 'id' | 'difficulty' | 'rating-asc' | 'rating-desc'

export const SORT_LABELS: Record<SortMode, string> = {
  '': '默认序',
  id: '题号',
  difficulty: '难度',
  'rating-asc': '评分↑',
  'rating-desc': '评分↓',
}

/** 服务端排序档(题号/难度;触发 reload 带 sortBy 参数)。 */
export function isServerSort(mode: SortMode): mode is 'id' | 'difficulty' {
  return mode === 'id' || mode === 'difficulty'
}

const DIFFICULTY_OPTIONS = ['', 'easy', 'medium', 'hard'] as const

const DIFFICULTY_LABELS: Record<string, string> = {
  '': '全部难度',
  easy: '简单',
  medium: '中等',
  hard: '困难',
}

/** WP42:面试期间(旧 InterviewParameterAction 的 slug 逐字事实;默认 30 天同旧 UI)。 */
export const PERIOD_OPTIONS = [
  { value: 'thirty-days', label: '近 30 天' },
  { value: 'three-months', label: '近 3 个月' },
  { value: 'six-months', label: '近 6 个月' },
  { value: 'more-than-six-months', label: '半年以上' },
  { value: 'all', label: '全部时间' },
] as const

/** 着色模式三选(默认分差;分差基准 = 用户竞赛分)。 */
export const RATING_COLOR_MODES: Array<{ value: 'diff' | 'absolute' | 'off'; label: string }> = [
  { value: 'diff', label: '分差' },
  { value: 'absolute', label: '绝对' },
  { value: 'off', label: '关闭' },
]
</script>

<script setup lang="ts">
import CqPopover from '../../components/CqPopover.vue'
import type { CompanySummary, FavoritesResult } from '../../lib/api'
import type { RatingColorMode } from '../../lib/lcRatingColor'
import { LC_TAGS, lcTagName } from '../../lib/lcTags'
import type { ProblemStatusFilter } from '../../lib/problemStatus'

// 纯本地筛选状态(v-model 双向):状态(本地过滤)/评分显隐/着色/区间。
const statusFilter = defineModel<ProblemStatusFilter>('statusFilter', { required: true })
const showRatingColumn = defineModel<boolean>('showRatingColumn', { required: true })
const ratingColorMode = defineModel<RatingColorMode>('ratingColorMode', { required: true })
const ratingMin = defineModel<string | number>('ratingMin', { required: true })
const ratingMax = defineModel<string | number>('ratingMax', { required: true })

// 变更需触发服务端行为的筛选状态(v-model + change 事件交父组件 reload)。
const difficulty = defineModel<string>('difficulty', { required: true })
const favorite = defineModel<string>('favorite', { required: true })
const company = defineModel<string>('company', { required: true })
const period = defineModel<string>('period', { required: true })
const selectedTags = defineModel<string[]>('selectedTags', { required: true })
const sortMode = defineModel<SortMode>('sortMode', { required: true })

defineProps<{
  /** 题单清单(能力探测;null/空 = 平台无该能力,不渲染下拉)。 */
  favorites: FavoritesResult | null
  /** 公司清单(能力探测;空 = 不渲染高级筛选弹层)。 */
  companies: CompanySummary[]
  /** 力扣系平台(知识点弹层仅对 leetcode/leetcodecn 渲染)。 */
  isLeetCode: boolean
  /** 服务端排序可用(题单/公司模式下题号/难度档 disabled 而非隐藏)。 */
  serverSortAvailable: boolean
}>()

const emit = defineEmits<{
  (e: 'changeDifficulty'): void
  (e: 'changeFavorite'): void
  (e: 'changeCompany'): void
  (e: 'changePeriod'): void
  (e: 'changeSort', previous: SortMode, next: SortMode): void
  (e: 'changeTags'): void
}>()

/**
 * 显式 select setter(不与 v-model 混用 @change,避免监听器挂接顺序影响
 * 事件里读到的新旧值):先写 model 再发 change 事件,父组件 reload 读到的
 * 一定是新值;排序额外回传旧档位供服务端重拉判定。
 */
function selectValue(event: Event): string {
  return (event.target as HTMLSelectElement).value
}

function onDifficultyChange(event: Event): void {
  difficulty.value = selectValue(event)
  emit('changeDifficulty')
}

function onFavoriteChange(event: Event): void {
  favorite.value = selectValue(event)
  emit('changeFavorite')
}

function onCompanyChange(event: Event): void {
  company.value = selectValue(event)
  emit('changeCompany')
}

function onPeriodChange(event: Event): void {
  period.value = selectValue(event)
  emit('changePeriod')
}

/** 排序切档:换出/换入服务端档都需重拉(分页归零),评分档间切换纯本地。 */
function onSortChange(event: Event): void {
  const previous = sortMode.value
  const next = selectValue(event) as SortMode
  sortMode.value = next
  emit('changeSort', previous, next)
}

const STATUS_OPTIONS: Array<{ value: ProblemStatusFilter; label: string }> = [
  { value: '', label: '全部状态' },
  { value: 'AC', label: '已解决' },
  { value: 'TRIED', label: '已尝试' },
  { value: 'UNSOLVED', label: '未解决' },
  { value: 'NOT_AC', label: '未通过(非AC)' },
]

const SORT_OPTIONS = Object.entries(SORT_LABELS) as Array<[SortMode, string]>

/** 知识点弹层回显:选中数。 */
function tagCount(): number {
  return selectedTags.value.length
}

function tagLabel(): string {
  const count = tagCount()
  return count > 0 ? `知识点 (${count})✓` : '知识点'
}

/** 知识点 chip 切换(数组共享引用,splice/push 后父组件 reload)。 */
function toggleTag(slug: string): void {
  const index = selectedTags.value.indexOf(slug)
  if (index >= 0) {
    selectedTags.value.splice(index, 1)
  } else {
    selectedTags.value.push(slug)
  }
  emit('changeTags')
}
</script>

<template>
  <div class="filter-bar">
    <!-- WP78:状态五档(含「未通过(非AC)」;本地过滤,不触发请求) -->
    <label class="filter-bar__field filter-bar__status">
      <span class="filter-bar__label">状态</span>
      <select v-model="statusFilter">
        <option v-for="option in STATUS_OPTIONS" :key="option.value" :value="option.value">
          {{ option.label }}
        </option>
      </select>
    </label>

    <label class="filter-bar__field filter-bar__difficulty">
      <span class="filter-bar__label">难度</span>
      <select :value="difficulty" @change="onDifficultyChange">
        <option v-for="option in DIFFICULTY_OPTIONS" :key="option" :value="option">
          {{ DIFFICULTY_LABELS[option] }}
        </option>
      </select>
    </label>

    <!-- WP57:题单下拉(力扣系平台渲染;学习计划+我的题单两组;与公司互斥) -->
    <label
      v-if="favorites !== null && (favorites.studyPlans.length > 0 || favorites.myFavorites.length > 0)"
      class="filter-bar__field filter-bar__favorite"
    >
      <span class="filter-bar__label">题单</span>
      <select :value="favorite" @change="onFavoriteChange">
        <option value="">全部题库</option>
        <optgroup label="学习计划">
          <option v-for="entry in favorites.studyPlans" :key="entry.slug" :value="entry.slug">
            {{ entry.name }}
          </option>
        </optgroup>
        <!-- 我的题单:未登录/拉取失败后端降级为空数组,空组不渲染 -->
        <optgroup v-if="favorites.myFavorites.length > 0" label="我的题单">
          <option v-for="entry in favorites.myFavorites" :key="entry.slug" :value="entry.slug">
            {{ entry.name }} ({{ entry.questionCount }})
          </option>
        </optgroup>
      </select>
    </label>

    <!-- WP78:知识点弹层多选 chips(72 项;按钮回显选中数;仅力扣系平台) -->
    <CqPopover
      v-if="isLeetCode"
      :label="tagLabel()"
      class="filter-bar__tags"
    >
      <div class="filter-bar__tags-scroll" aria-label="知识点筛选">
        <button
          v-for="tag in LC_TAGS"
          :key="tag.slug"
          type="button"
          class="filter-bar__chip"
          :class="{ 'filter-bar__chip--on': selectedTags.includes(tag.slug) }"
          :aria-pressed="selectedTags.includes(tag.slug)"
          :title="tag.en"
          @click="toggleTag(tag.slug)"
        >
          {{ lcTagName(tag) }}
        </button>
      </div>
    </CqPopover>

    <!-- WP78:高级筛选弹层(公司+期间;公司模式激活时 trigger 高亮) -->
    <CqPopover
      v-if="companies.length > 0"
      label="高级筛选"
      class="filter-bar__advanced"
      :class="{ 'filter-bar__advanced--on': company !== '' }"
    >
      <div class="filter-bar__advanced-body">
        <label class="filter-bar__field filter-bar__company">
          <span class="filter-bar__label">公司</span>
          <select :value="company" @change="onCompanyChange">
            <option value="">全部公司</option>
            <option v-for="entry in companies" :key="entry.slug" :value="entry.slug">
              {{ entry.name }} ({{ entry.questionCount }})
            </option>
          </select>
        </label>
        <!-- WP42:面试期间(仅公司模式;默认 30 天) -->
        <label v-if="company !== ''" class="filter-bar__field filter-bar__period">
          <span class="filter-bar__label">期间</span>
          <select :value="period" @change="onPeriodChange">
            <option v-for="option in PERIOD_OPTIONS" :key="option.value" :value="option.value">
              {{ option.label }}
            </option>
          </select>
        </label>
        <p class="filter-bar__advanced-note">公司模式与题单互斥;公司题单下关键字被忽略。</p>
      </div>
    </CqPopover>

    <!-- WP78:排序正式下拉(题号/难度带 sortBy 重拉;评分档本地;题单/公司模式禁用档) -->
    <label class="filter-bar__field filter-bar__sort">
      <span class="filter-bar__label">排序</span>
      <select
        :value="sortMode"
        :title="sortMode === 'rating-asc' || sortMode === 'rating-desc' ? '评分排序仅对已加载条目生效' : undefined"
        @change="onSortChange"
      >
        <option
          v-for="[value, label] in SORT_OPTIONS"
          :key="value"
          :value="value"
          :disabled="(value === 'id' || value === 'difficulty') && !serverSortAvailable"
        >
          {{ label }}
        </option>
      </select>
    </label>

    <!-- WP78:评分设置弹层(列显隐/着色模式/区间;localStorage 键沿用,持久化在 App) -->
    <CqPopover label="⚙ 评分设置" class="filter-bar__settings">
      <div class="filter-bar__settings-body">
        <label class="rating-ctrl__check">
          <input v-model="showRatingColumn" type="checkbox" />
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
              @click="ratingColorMode = mode.value"
            >
              {{ mode.label }}
            </button>
          </div>
          <div class="rating-range" title="评分区间仅作用于已加载条目">
            <input
              v-model="ratingMin"
              type="number"
              min="0"
              max="4000"
              step="1"
              placeholder="最低"
              aria-label="评分下限"
            />
            <span class="rating-range__sep">–</span>
            <input
              v-model="ratingMax"
              type="number"
              min="0"
              max="4000"
              step="1"
              placeholder="最高"
              aria-label="评分上限"
            />
          </div>
        </template>
      </div>
    </CqPopover>
  </div>
</template>

<style scoped>
/* WP78:筛选行(第二行)——下拉+弹层 trigger 一行排布 */
.filter-bar {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  align-items: flex-end;
}

.filter-bar__field {
  display: flex;
  flex-direction: column;
  gap: 3px;
  font-size: 12px;
  color: var(--cq-muted);
}

.filter-bar__label {
  font-size: 11px;
}

.filter-bar__field select,
.filter-bar__field input {
  padding: 4px 8px;
  border: 1px solid var(--cq-border);
  border-radius: 6px;
  background: var(--cq-panel-raised);
  color: var(--cq-fg);
  font-size: 13px;
}

/* 知识点弹层:chips 进滚动容器 */
.filter-bar__tags-scroll {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  width: 340px;
  max-height: 240px;
  overflow-y: auto;
}

.filter-bar__chip {
  padding: 2px 10px;
  border: 1px solid var(--cq-border);
  border-radius: 999px;
  background: var(--cq-panel-raised);
  color: var(--cq-fg);
  font-size: 12px;
  cursor: pointer;
}

.filter-bar__chip:hover {
  border-color: var(--cq-accent);
}

.filter-bar__chip--on {
  background: var(--cq-accent);
  border-color: var(--cq-accent);
  color: var(--cq-accent-fg);
}

/* 高级筛选:公司模式激活时 trigger 高亮 */
.filter-bar__advanced--on :deep(.cq-popover__trigger) {
  border-color: var(--cq-accent);
  color: var(--cq-accent);
  font-weight: 600;
}

.filter-bar__advanced-body {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 220px;
}

.filter-bar__advanced-note {
  margin: 0;
  font-size: 11px;
  color: var(--cq-muted);
}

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
  padding: 4px 6px;
  border: 1px solid var(--cq-border);
  border-radius: 6px;
  background: var(--cq-panel-raised);
  color: var(--cq-fg);
  font-size: 12px;
}

.rating-range__sep {
  color: var(--cq-muted);
}
</style>
