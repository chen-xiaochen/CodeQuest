<script setup lang="ts">
/**
 * 本地搜索面板(WP49 从 search/App.vue 抽出,题库页「本地搜索」子视图与
 * /search/ 独立路由页共用):关键字(FTS5 三源:标题/题面/题解笔记)+ 标签多选
 * (AND)+ 平台过滤(`/api/search`);标签面板数据来自 `/api/tags`。
 * 结果行带命中来源 chips(标题/题面/题解),点击经桥 nav:openProblem 打开
 * 题面工具窗口;分页走加载更多(offset 累加)。
 * WP37:状态徽标列(会员锁形图标 / AC check / 已尝试空心圆 / 空未做)+ 状态下拉——本地过滤
 * 已加载项(端点不加参数;后页未加载项不参与,筛选激活时 UI 注明)。
 * WP49:文案中文化。
 * WP8(2.5.0):标签面板加关键字过滤输入框 + 已选标签 chips 置顶(点击取消);
 * 三套 pill(tags__chip/platform-badge/source-chip)归一 .chip 基元;「题解」
 * chip 去绿改中性;TRIED 圈改 warning 1.5px 描边;平台下拉失败独立小字提示。
 */
import { computed, onMounted, ref } from 'vue'
import { TOPIC_NAV_OPEN_PROBLEM, cqBridge } from '../../bridge/cq-bridge'
import {
  describeError,
  fetchPlatforms,
  fetchSearch,
  fetchTags,
  type PlatformSummary,
  type ProblemTag,
  type SearchItem,
  type SearchMatchSource,
  type TagSummary,
} from '../../lib/api'
import { difficultyClass } from '../../lib/difficulty'
import {
  filterByStatus,
  statusIconOf,
  type ProblemStatusFields,
  type ProblemStatusFilter,
} from '../../lib/problemStatus'
import CqIcon from '../../components/CqIcon.vue'

const PAGE_SIZE = 50

/** 命中来源 → 展示文案。 */
const SOURCE_LABELS: Record<SearchMatchSource, string> = {
  title: '标题',
  content: '题面',
  note: '题解',
}

const bridge = cqBridge()

const platforms = ref<PlatformSummary[]>([])
/** 平台清单加载失败:独立显示在下拉上方小字,不与结果区 error 混排。 */
const platformError = ref('')
const platform = ref('')
const keyword = ref('')
const selectedTags = ref<string[]>([])
const availableTags = ref<TagSummary[]>([])
/** 标签面板关键字过滤(纯前端,不发请求)。 */
const tagFilter = ref('')
/** WP37:状态下拉(本地过滤;'' = 全部)。 */
const statusFilter = ref<ProblemStatusFilter>('')
const items = ref<(SearchItem & ProblemStatusFields)[]>([])
const total = ref(0)
const offset = ref(0)
const hasMore = ref(false)
const loading = ref(false)
const error = ref('')
/** 是否已执行过至少一次检索(区分首屏提示与结果空态)。 */
const searched = ref(false)

/** 标签面板可见项:按名称/中文名不区分大小写子串过滤。 */
const visibleTags = computed(() => {
  const query = tagFilter.value.trim().toLowerCase()
  if (!query) return availableTags.value
  return availableTags.value.filter(
    (tag) =>
      tag.name.toLowerCase().includes(query) ||
      (tag.nameCn ?? '').toLowerCase().includes(query),
  )
})

/** 已选标签展示名:回查面板数据取中文名,缺失兜底原名。 */
function selectedTagLabel(name: string): string {
  return availableTags.value.find((tag) => tag.name === name)?.nameCn || name
}

const hasFilters = computed(
  () => keyword.value.trim().length > 0 || selectedTags.value.length > 0 || platform.value !== '',
)

/** WP37:本地过滤后的可见行(仅作用于已加载项;不发请求、不影响分页游标)。 */
const visibleItems = computed(() => filterByStatus(items.value, statusFilter.value))

async function loadPage(append: boolean): Promise<void> {
  loading.value = true
  error.value = ''
  try {
    const result = await fetchSearch({
      keyword: keyword.value.trim() || undefined,
      tags: selectedTags.value,
      platform: platform.value || undefined,
      limit: PAGE_SIZE,
      offset: offset.value,
    })
    items.value = append ? [...items.value, ...result.items] : result.items
    total.value = result.total
    hasMore.value = result.hasMore
    offset.value += result.items.length
    searched.value = true
  } catch (cause) {
    error.value = describeError(cause)
  } finally {
    loading.value = false
  }
}

function reload(): void {
  items.value = []
  offset.value = 0
  total.value = 0
  hasMore.value = false
  void loadPage(false)
}

function toggleTag(name: string): void {
  const index = selectedTags.value.indexOf(name)
  if (index >= 0) {
    selectedTags.value.splice(index, 1)
  } else {
    selectedTags.value.push(name)
  }
  reload()
}

function resetFilters(): void {
  keyword.value = ''
  selectedTags.value = []
  platform.value = ''
  statusFilter.value = ''
  reload()
}

function openProblem(item: SearchItem): void {
  bridge.send(TOPIC_NAV_OPEN_PROBLEM, {
    platformId: item.platform,
    remoteId: item.remoteId,
  })
}

/** 1.6.0:标签展示名——中文优先,英文兜底(tag 行经 CN 数据 enrich 后带中文名)。 */
function tagLabel(tag: ProblemTag): string {
  return tag.nameCn || tag.name
}

onMounted(async () => {
  // 浏览模式首屏(全部近期题目)+ 标签面板;平台下拉失败不阻塞检索
  reload()
  try {
    platforms.value = await fetchPlatforms()
  } catch (cause) {
    platformError.value = describeError(cause)
  }
  try {
    availableTags.value = await fetchTags()
  } catch {
    // 标签面板失败不阻塞关键字检索(reload 的错误态已覆盖关键路径)
  }
})
</script>

<template>
  <div class="search-panel">
    <form class="filters" @submit.prevent="reload">
      <label class="filters__field">
        <span>平台</span>
        <!-- 平台清单加载失败:下拉上方小字,独立于结果区错误 -->
        <span v-if="platformError" class="filters__platform-error" role="alert">
          平台列表加载失败:{{ platformError }}
        </span>
        <select v-model="platform" @change="reload">
          <option value="">全部平台</option>
          <option v-for="entry in platforms" :key="entry.id" :value="entry.id">
            {{ entry.displayName }}
          </option>
        </select>
      </label>
      <label class="filters__field filters__field--grow">
        <span>关键字</span>
        <input
          v-model="keyword"
          type="search"
          placeholder="检索标题、题面与题解笔记…"
        />
      </label>
      <!-- WP37:状态筛选为本地过滤(仅作用于已加载项),不触发请求 -->
      <label class="filters__field">
        <span>状态</span>
        <select v-model="statusFilter">
          <option value="">全部状态</option>
          <option value="AC">已解决</option>
          <option value="TRIED">已尝试</option>
          <option value="UNSOLVED">未解决</option>
        </select>
      </label>
      <div class="filters__actions">
        <button type="submit" :disabled="loading">搜索</button>
        <button type="button" :disabled="loading" @click="resetFilters">重置</button>
      </div>
    </form>

    <p v-if="statusFilter !== ''" class="filter-note">
      状态筛选仅作用于已加载条目——加载更多可扩大范围。
    </p>

    <fieldset v-if="availableTags.length > 0" class="tags" aria-label="标签筛选">
      <legend class="tags__legend">标签(多选,全部满足)</legend>
      <!-- 已选标签置顶区:点击 chip 取消选择,免在长列表里找选中项 -->
      <div v-if="selectedTags.length > 0" class="tags__selected">
        <button
          v-for="name in selectedTags"
          :key="name"
          type="button"
          class="chip tags__selected-chip"
          :title="`取消选择 ${selectedTagLabel(name)}`"
          @click="toggleTag(name)"
        >
          {{ selectedTagLabel(name) }} <CqIcon name="close" :size="9" />
        </button>
      </div>
      <input
        v-model="tagFilter"
        type="search"
        class="tags__filter"
        placeholder="过滤标签…"
        aria-label="过滤标签"
      />
      <template v-if="visibleTags.length > 0">
        <button
          v-for="tag in visibleTags"
          :key="tag.name"
          type="button"
          class="chip tags__chip"
          :class="{ 'tags__chip--on': selectedTags.includes(tag.name) }"
          :aria-pressed="selectedTags.includes(tag.name)"
          :title="tag.nameCn ? tag.name : undefined"
          @click="toggleTag(tag.name)"
        >
          {{ tag.nameCn || tag.name }} <span class="tags__count">{{ tag.count }}</span>
        </button>
      </template>
      <p v-else class="tags__empty">无匹配标签。</p>
    </fieldset>

    <p v-if="error" class="state state--error" role="alert">{{ error }}</p>
    <p v-else-if="loading && items.length === 0" class="state">正在检索…</p>
    <p v-else-if="searched && !loading && visibleItems.length === 0 && statusFilter !== ''" class="state">
      没有已加载条目匹配状态筛选,请加载更多或清除筛选。
    </p>
    <p v-else-if="searched && !loading && items.length === 0 && hasFilters" class="state">
      没有匹配结果,请调整关键字、标签或平台后重试。
    </p>
    <p v-else-if="searched && !loading && items.length === 0" class="state">
      本地库还没有已缓存的题目,先到题库页浏览以缓存题面。
    </p>

    <ul v-if="visibleItems.length > 0" class="results" aria-label="搜索结果">
      <li v-for="item in visibleItems" :key="`${item.platform}:${item.remoteId}`">
        <!-- 修复反馈:单行行布局(状态徽标 | 平台+题号 | 标题 | 命中来源/标签/难度),各行等高、标题严格对齐 -->
        <button type="button" class="results__row" @click="openProblem(item)">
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
          <span class="results__ident">
            <span class="chip platform-badge">{{ item.platform }}</span>
            <span class="results__id">{{ item.remoteId }}</span>
          </span>
          <span class="results__title">
            {{ item.title }}
            <!-- 1.6.0:副标题(标题另一语言形态;缺失侧不渲染) -->
            <span v-if="item.titleSecondary" class="results__title-alt">{{ item.titleSecondary }}</span>
          </span>
          <span class="results__meta">
            <span class="results__sources">
              <span
                v-for="source in item.matchedSources"
                :key="source"
                class="chip source-chip"
                :class="`source-chip--${source}`"
              >
                {{ SOURCE_LABELS[source] }}
              </span>
            </span>
            <span v-if="item.tags.length > 0" class="results__tags">{{ item.tags.map(tagLabel).join(' · ') }}</span>
            <span class="diff-badge" :class="difficultyClass(item.difficulty)">{{ item.difficulty }}</span>
          </span>
        </button>
      </li>
    </ul>

    <div v-if="items.length > 0" class="pager">
      <span class="pager__count">
        已加载 {{ statusFilter === '' ? items.length : `${visibleItems.length}/${items.length}` }} / 共 {{ total }} 条
      </span>
      <button
        v-if="hasMore"
        type="button"
        class="pager__more"
        :disabled="loading"
        @click="loadPage(true)"
      >
        {{ loading ? '正在加载…' : '加载更多' }}
      </button>
      <span v-else class="pager__done">已到底部</span>
    </div>
  </div>
</template>

<style scoped>
.filters {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  align-items: flex-end;
  padding: 10px;
  border: 1px solid var(--cq-border);
  border-radius: 8px;
  background: var(--cq-panel);
}

.filters__field {
  display: flex;
  flex-direction: column;
  gap: 4px;
  font-size: 12px;
  color: var(--cq-muted);
}

/* 平台清单加载失败:下拉上方小字 */
.filters__platform-error {
  font-size: 11px;
  color: var(--cq-danger);
}

.filters__field--grow {
  flex: 1;
  min-width: 200px;
}

.filters__actions {
  display: flex;
  gap: 6px;
}

.filters__actions button {
  padding: 5px 14px;
  border: 1px solid var(--cq-border);
  border-radius: 6px;
  background: var(--cq-panel-raised);
  color: var(--cq-fg);
  cursor: pointer;
}

.filters__actions button[type='submit'] {
  background: var(--cq-accent);
  border-color: var(--cq-accent);
  color: var(--cq-accent-fg);
}

.filters__actions button:disabled {
  opacity: 0.55;
  cursor: default;
}

.tags {
  margin: 10px 0 0;
  padding: 8px 10px;
  border: 1px solid var(--cq-border);
  border-radius: 8px;
  background: var(--cq-panel);
}

.tags__legend {
  font-size: 11px;
  color: var(--cq-muted);
  padding: 0 4px;
}

/* 已选标签置顶区 */
.tags__selected {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  margin: 4px 0 6px;
}

.tags__selected-chip {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  cursor: pointer;
}

.tags__selected-chip:hover {
  border-color: var(--cq-danger);
}

.tags__filter {
  margin: 4px 0 6px;
  width: 160px;
  font-size: 12px;
}

.tags__empty {
  margin: 4px 0 2px;
  font-size: 11px;
  color: var(--cq-muted);
}

/* 标签 chip:基元归一 .chip(边框/圆角/底色由基元供给),此处只留可点行内排布差异 */
.tags__chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  margin: 2px 4px 2px 0;
  padding: 2px 10px;
  cursor: pointer;
}

.tags__chip:hover {
  border-color: var(--cq-accent);
}

.tags__chip--on {
  background: var(--cq-accent);
  border-color: var(--cq-accent);
  color: var(--cq-accent-fg);
}

.tags__chip--on .tags__count {
  color: var(--cq-accent-fg);
  opacity: 0.8;
}

.tags__count {
  font-size: 10px;
  color: var(--cq-muted);
}

.results {
  list-style: none;
  margin: 12px 0 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.results__row {
  display: flex;
  justify-content: space-between;
  align-items: center;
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

.results__row:hover {
  border-color: var(--cq-accent);
  background: var(--cq-panel-raised);
}

/* WP37:状态徽标列——修复反馈后改为实心/空心圆徽标,一眼可辨:
   AC = 绿底白色 check 图标(实心圆) / TRIED = 主题色空心圆 / 会员 = 锁形图标 / 空 未做 */
.status-icon {
  display: inline-flex;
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
  /* 1.5px warning 描边:与 UNSOLVED 的 1px 中性细圈拉开区分 */
  border: 1.5px solid var(--cq-warning);
}

/* 1.2.1:未解决 = 灰色细空心圆(与 problems 页同步) */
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

/* WP37:本地过滤范围说明(筛选激活时) */
.filter-note {
  margin: 8px 0 0;
  font-size: 12px;
  color: var(--cq-muted);
}

/* 修复反馈:平台+题号/标题/右侧元信息全部单行化,各行等高、标题基线对齐 */
.results__ident {
  display: flex;
  align-items: center;
  gap: 6px;
  flex: 0 1 200px;
  min-width: 110px;
  font-size: 11px;
  color: var(--cq-muted);
  white-space: nowrap;
  overflow: hidden;
}

.results__title {
  flex: 1 1 auto;
  min-width: 0;
  font-size: 13px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

/* 1.6.0:副标题(标题另一语言形态) */
.results__title-alt {
  margin-left: 8px;
  font-size: 11px;
  color: var(--cq-muted);
}

.results__id {
  font-family: var(--cq-mono);
}

/* 平台徽标:基元归一 .chip,此处只留紧凑大写小字差异 */
.platform-badge {
  padding: 0 6px;
  font-size: 10px;
  text-transform: uppercase;
  letter-spacing: 0.04em;
  color: var(--cq-muted);
}

.results__meta {
  display: flex;
  align-items: center;
  gap: 8px;
  flex: 0 1 auto;
  min-width: 0;
}

.results__sources {
  display: flex;
  gap: 4px;
}

/* 来源 chip:基元归一 .chip(中性),此处只留紧凑 10px 加粗差异;
   「题解」不再绿色强调,与标题/题面同为中性来源标注 */
.source-chip {
  padding: 0 8px;
  font-size: 10px;
  font-weight: 600;
}

.source-chip--content {
  color: var(--cq-muted);
}

.results__tags {
  font-size: 11px;
  color: var(--cq-muted);
  max-width: 260px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
</style>
