<script setup lang="ts">
/**
 * 题库列表组件:渲染题目行(状态徽标、题号/标题/副标题、知识点中文 chips、评分五档着色、难度徽标)。
 * 纯展示与点击转发,打开题面的桥调用由父组件承担。
 */
import type { ProblemListItem, ProblemTag } from '../../lib/api'
import { difficultyClass } from '../../lib/difficulty'
import {
  RATING_TONE_LABELS,
  formatRating,
  ratingTone,
  type RatingColorMode,
  type RatingFields,
  type RatingTone,
} from '../../lib/lcRatingColor'
import { LC_TAGS } from '../../lib/lcTags'
import { statusIconOf, type ProblemStatusFields } from '../../lib/problemStatus'
import CqIcon from '../../components/CqIcon.vue'

const props = defineProps<{
  items: (ProblemListItem & ProblemStatusFields)[]
  showRatingColumn: boolean
  ratingColorMode: RatingColorMode
  /** 当前平台用户竞赛分(分差着色基准;null 时自动退化为绝对档)。 */
  userRating: number | null
}>()

const emit = defineEmits<{
  (e: 'open', item: ProblemListItem): void
}>()

/**
 * 行内知识点展示名:中文优先——nameCn 缺失时按英文名查 LC_TAGS 中文名;
 * 无中文映射的英文标签跳过(与筛选弹层「仅收录带中文名的精选主题」同口径)。
 */
const ZH_BY_EN: ReadonlyMap<string, string> = new Map(
  LC_TAGS.map((tag) => [tag.en.trim().toLowerCase(), tag.zh]),
)

function knowledgeTags(tags: ProblemTag[]): string[] {
  const labels: string[] = []
  for (const tag of tags) {
    const zh = tag.nameCn || ZH_BY_EN.get(tag.name.trim().toLowerCase())
    if (zh) labels.push(zh)
  }
  return labels
}

/** 当前着色设置下该行档位(off/无分 → null);分差模式无用户竞赛分自动退化绝对档。 */
function activeRatingTone(item: RatingFields): RatingTone | null {
  if (props.ratingColorMode === 'off') return null
  const userRating = props.ratingColorMode === 'diff' ? props.userRating : null
  return ratingTone(item.rating ?? null, userRating)
}

function ratingToneClass(item: RatingFields): string {
  const tone = activeRatingTone(item)
  return tone === null ? '' : `rating-num--${tone}`
}

function ratingTitle(item: RatingFields): string {
  const tone = activeRatingTone(item)
  return tone === null ? '无评分' : `评分 ${formatRating(item.rating)}(${RATING_TONE_LABELS[tone]})`
}
</script>

<template>
  <ul v-if="items.length > 0" class="problems" aria-label="题目列表">
    <li v-for="item in items" :key="item.remoteId">
      <!-- 单行行布局(状态徽标 | 题号 | 标题 | 标签 | 难度),各行等高、标题严格对齐 -->
      <button type="button" class="problems__row" @click="emit('open', item)">
        <span
          class="status-icon"
          :class="`status-icon--${statusIconOf(item).kind}`"
          :title="statusIconOf(item).title"
          :aria-label="statusIconOf(item).title || undefined"
        >
          <svg
            v-if="statusIconOf(item).kind === 'locked'"
            class="status-icon__lock"
            viewBox="0 0 16 16"
            width="12"
            height="12"
            aria-hidden="true"
          >
            <path
              d="M4.5 7V5a3.5 3.5 0 1 1 7 0v2h1v7h-9V7h1zm2 0h3V5a1.5 1.5 0 1 0-3 0v2z"
              fill="currentColor"
            />
          </svg>
          <CqIcon v-else-if="statusIconOf(item).kind === 'ac'" name="check" :size="10" />
        </span>
        <span class="problems__main">
          <span class="problems__headline">
            <span class="problems__remote">{{ item.remoteId }}</span>
            <span class="problems__title">
              {{ item.title }}
              <!-- 副标题(另一语言形态,CN 中文主标题 + 英文辅;缺失侧不渲染) -->
              <span v-if="item.titleSecondary" class="problems__title-alt">{{ item.titleSecondary }}</span>
            </span>
          </span>
          <!-- 知识点中文 chips(一行不够自动换多行;无中文映射的英文标签不展示) -->
          <span v-if="knowledgeTags(item.tags).length > 0" class="problems__tags">
            <span v-for="label in knowledgeTags(item.tags)" :key="label" class="problems__tag">{{ label }}</span>
          </span>
        </span>
        <span class="problems__meta">
          <!-- 评分列(五档文字着色;无分 '-' 不着色;显隐经评分设置弹层控制) -->
          <span
            v-if="showRatingColumn"
            class="rating-num"
            :class="ratingToneClass(item)"
            :title="ratingTitle(item)"
          >
            {{ formatRating(item.rating) }}
          </span>
          <span class="diff-badge" :class="difficultyClass(item.difficulty)">{{ item.difficulty }}</span>
        </span>
      </button>
    </li>
  </ul>
</template>

<style scoped>
/* 评分列数值(五档文字色;变量定义在 theme.css,亮暗两套) */
.rating-num {
  flex: none;
  min-width: 30px;
  text-align: right;
  font-size: 11px;
  font-family: var(--cq-mono);
  color: var(--cq-muted);
}

.rating-num--instant {
  color: var(--cq-rating-instant);
  font-weight: 500;
}

.rating-num--warmup {
  color: var(--cq-rating-warmup);
  font-weight: 500;
}

.rating-num--normal {
  color: var(--cq-rating-normal);
  font-weight: 500;
}

.rating-num--strain {
  color: var(--cq-rating-strain);
  font-weight: 500;
}

.rating-num--retreat {
  color: var(--cq-rating-retreat);
  font-weight: 500;
}

.problems {
  list-style: none;
  margin: 12px 0 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.problems__row {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 12px;
  width: 100%;
  text-align: left;
  padding: 8px 12px;
  border: 1px solid var(--cq-border);
  border-radius: 8px;
  background: var(--cq-panel);
  color: var(--cq-fg);
  cursor: pointer;
}

.problems__row:hover {
  border-color: var(--cq-accent);
  background: var(--cq-panel-raised);
}

/* 状态徽标列——AC = 绿底白色 check 图标(实心圆) / TRIED = 警告色空心圆(尝试过但未通过) / 会员 = 锁形图标 / UNSOLVED = 灰色细空心圆 */
.status-icon {
  display: inline-flex;
  margin-top: 3px;
  align-items: center;
  justify-content: center;
  flex: 0 0 16px;
  width: 16px;
  height: 16px;
  border-radius: 50%;
  line-height: 1;
  user-select: none;
}

.status-icon--ac {
  background: var(--cq-diff-easy);
  color: var(--cq-bg);
  font-size: 11px;
  font-weight: 800;
}

.status-icon--tried {
  border: 2px solid var(--cq-warning);
}

.status-icon--unsolved {
  border: 1px solid var(--cq-border);
}

.status-icon--locked {
  border-radius: 0;
  color: var(--cq-muted);
}

.status-icon__lock {
  color: var(--cq-muted);
}

/* 题号/标题/标签全部单行化,各行等高、标题基线对齐 */
.problems__remote {
  flex: 0 1 96px;
  min-width: 48px;
  font-size: 11px;
  color: var(--cq-muted);
  font-family: var(--cq-mono);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.problems__title {
  flex: 1 1 auto;
  min-width: 0;
  font-size: 13px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

/* 副标题(标题另一语言形态,CN 中文为主英文为辅) */
.problems__title-alt {
  margin-left: 8px;
  font-size: 11px;
  color: var(--cq-muted);
}

/* 行主体:左侧标题+知识点两行栈(flex:1 吃满),右侧评分/难度固定列不参与压缩 */
.problems__main {
  flex: 1 1 auto;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.problems__headline {
  display: flex;
  align-items: baseline;
  gap: 8px;
  min-width: 0;
}

/* 右列:固定宽内容(评分+难度徽标),永不溢出/换行 */
.problems__meta {
  display: flex;
  align-items: center;
  gap: 8px;
  flex: 0 0 auto;
  margin-top: 1px;
}

/* 知识点中文 chips:一行不够自动换多行 */
.problems__tags {
  display: flex;
  flex-wrap: wrap;
  gap: 3px 5px;
}

.problems__tag {
  padding: 0 7px;
  border: 1px solid var(--cq-border);
  border-radius: 999px;
  font-size: 11px;
  line-height: 18px;
  color: var(--cq-muted);
  white-space: nowrap;
}

/* 窄宽:隐藏副标题,题号按内容收窄,把宽度让给标题 */
@media (max-width: 480px) {
  .problems__title-alt {
    display: none;
  }

  .problems__remote {
    flex: 0 0 auto;
    min-width: 0;
    max-width: 72px;
  }
}
</style>
