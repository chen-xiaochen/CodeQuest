<script setup lang="ts">
/**
 * 题解区块与正文阅读器:承载阅读器历史栈、后退/前进/刷新/站外打开工具栏、
 * 题解正文拉取缓存与迟到响应守卫。题解列表数据、排序值与登录入口由父组件经
 * props/emit 管理。
 */
import { computed, ref } from 'vue'
import { TOPIC_NAV_OPEN_URL, cqBridge } from '../../bridge/cq-bridge'
import {
  describeError,
  fetchSolutionArticleContent,
  type SolutionArticle,
  type SolutionArticleContent,
} from '../../lib/api'
import { renderStatement } from '../../lib/statement'

const props = defineProps<{
  platform: string
  remoteId: string
  solutions: SolutionArticle[]
  solutionsLoading: boolean
  solutionsError: string
  solutionsErrorCode: string
  loginPending: boolean
  supportsSolutionOrder: boolean
  solutionOrder: string
}>()

const emit = defineEmits<{
  (e: 'changeOrder', order: string): void
  (e: 'refreshList'): void
  (e: 'requestLogin'): void
}>()

/** 题解排序选项(仅 LeetCode 系平台渲染;value 与后端 SPI 一致,默认 hot)。 */
const SOLUTION_ORDER_OPTIONS = [
  { value: 'mostUpvote', label: '最多点赞' },
  { value: 'hot', label: '最热' },
  { value: 'newest', label: '最新' },
  { value: 'oldest', label: '最早' },
]

/** 阅读器历史栈:cursor 为 -1 表示列表根视图(浏览器语义,可前进回正文)。 */
const readerHistory = ref<SolutionArticle[]>([])
const readerCursor = ref(-1)
const content = ref<SolutionArticleContent | null>(null)
const contentLoading = ref(false)
const contentError = ref('')
/** 已读正文缓存(id → 响应):后退/前进即时切换;刷新按 id 失效。 */
const contentCache = new Map<string, SolutionArticleContent>()

const inReader = computed(() => readerCursor.value >= 0)
const currentArticle = computed(() => readerHistory.value[readerCursor.value] ?? null)
const canBack = computed(() => readerCursor.value >= 0)
const canForward = computed(() => readerCursor.value < readerHistory.value.length - 1)
const readerTitle = computed(() => content.value?.title || currentArticle.value?.title || '')

/** 正文经同一渲染管线(白名单清洗 + hljs + KaTeX + 表格包装)。 */
const renderedContentHtml = computed(() => {
  if (!content.value) return ''
  return renderStatement(content.value.content, content.value.contentFormat)
})

function onOrderChange(event: Event): void {
  emit('changeOrder', (event.target as HTMLSelectElement).value)
}

/** 列表点击 → 打开阅读器(截断前进分支后压栈,同浏览器新建历史条目)。 */
function openArticle(article: SolutionArticle): void {
  readerHistory.value = readerHistory.value.slice(0, readerCursor.value + 1)
  readerHistory.value.push(article)
  readerCursor.value = readerHistory.value.length - 1
  void showArticle(article)
}

async function showArticle(article: SolutionArticle): Promise<void> {
  const cached = contentCache.get(article.id)
  if (cached) {
    content.value = cached
    contentError.value = ''
    return
  }
  contentLoading.value = true
  contentError.value = ''
  try {
    const fetched = await fetchSolutionArticleContent(props.platform, props.remoteId, article.id)
    contentCache.set(article.id, fetched)
    // 竞态守卫:后退/刷新期间的迟到响应只落缓存,不覆盖当前展示
    if (currentArticle.value?.id === article.id) {
      content.value = fetched
    }
  } catch (cause) {
    if (currentArticle.value?.id === article.id) {
      contentError.value = describeError(cause)
    }
  } finally {
    contentLoading.value = false
  }
}

function goBack(): void {
  if (!canBack.value) return
  readerCursor.value -= 1
  const target = currentArticle.value
  if (target) {
    void showArticle(target)
  }
}

function goForward(): void {
  if (!canForward.value) return
  readerCursor.value += 1
  const target = currentArticle.value
  if (target) {
    void showArticle(target)
  }
}

/** 刷新:正文态重拉当前篇(清缓存);列表根视图通知父组件重拉题解列表。 */
async function refresh(): Promise<void> {
  const article = currentArticle.value
  if (!article) {
    emit('refreshList')
    return
  }
  contentCache.delete(article.id)
  content.value = null
  await showArticle(article)
}

/** 外链出口:真实桥经 Kotlin 打开系统浏览器;dev/测试无桥回退 window.open。 */
function openSolution(url: string): void {
  cqBridge().send(TOPIC_NAV_OPEN_URL, { url })
  if (!cqBridge().isRealBridge()) {
    window.open(url, '_blank', 'noopener')
  }
}
</script>

<template>
  <!-- 题解区块——列表 ↔ 应用内正文阅读器切换 + 浏览器风格导航工具栏 -->
  <section class="solutions" aria-label="题解">
    <div class="solutions__bar">
      <h3 class="solutions__title">题解</h3>
      <div class="solutions__tools">
        <!-- 题解排序(仅 LeetCode 系平台;变更即重拉) -->
        <label v-if="supportsSolutionOrder" class="solutions__order">
          <span class="solutions__order-label">排序</span>
          <select
            class="solutions__order-select"
            aria-label="题解排序"
            @change="onOrderChange"
          >
            <option
              v-for="option in SOLUTION_ORDER_OPTIONS"
              :key="option.value"
              :value="option.value"
              :selected="option.value === solutionOrder"
            >
              {{ option.label }}
            </option>
          </select>
        </label>
        <div class="solutions__nav" role="toolbar" aria-label="题解阅读器导航">
          <button
            type="button"
            class="solutions__nav-btn"
            :disabled="!canBack"
            title="返回列表 / 上一篇"
            aria-label="后退"
            @click="goBack"
          >
            ←
          </button>
          <button
            type="button"
            class="solutions__nav-btn"
            :disabled="!canForward"
            title="前进到下一篇"
            aria-label="前进"
            @click="goForward"
          >
            →
          </button>
          <button
            type="button"
            class="solutions__nav-btn"
            :disabled="contentLoading || solutionsLoading"
            title="刷新当前视图"
            aria-label="刷新"
            @click="refresh"
          >
            ⟳
          </button>
        </div>
      </div>
    </div>

    <!-- 列表根视图 -->
    <template v-if="!inReader">
      <p v-if="solutionsLoading" class="solutions__state">正在加载题解…</p>
      <p v-else-if="solutionsError" class="solutions__state solutions__state--error" role="alert">
        {{ solutionsError }}
        <button
          v-if="solutionsErrorCode === 'auth-expired'"
          type="button"
          class="state__login"
          :disabled="loginPending"
          @click="emit('requestLogin')"
        >
          {{ loginPending ? '登录中…' : '登录' }}
        </button>
      </p>
      <p v-else-if="solutions.length === 0" class="solutions__state">暂无题解。</p>
      <ul v-else class="solutions__list">
        <li v-for="article in solutions" :key="article.id" class="solutions__item">
          <button
            type="button"
            class="solutions__open"
            :title="article.title"
            @click="openArticle(article)"
          >
            <span class="solutions__item-title">{{ article.title }}</span>
            <span class="solutions__read">阅读 ›</span>
          </button>
        </li>
      </ul>
    </template>

    <!-- 正文阅读器 -->
    <article v-else class="reader">
      <header class="reader__header">
        <h4 class="reader__title">{{ readerTitle }}</h4>
        <button
          v-if="currentArticle"
          type="button"
          class="reader__external"
          :title="currentArticle.url"
          @click="openSolution(currentArticle.url)"
        >
          站外打开 ↗
        </button>
      </header>
      <p v-if="contentLoading" class="reader__state">正在加载正文…</p>
      <p v-else-if="contentError" class="reader__state reader__state--error" role="alert">
        {{ contentError }}
        <button
          v-if="currentArticle"
          type="button"
          class="state__retry"
          @click="showArticle(currentArticle)"
        >
          重试
        </button>
      </p>
      <!-- eslint-disable-next-line vue/no-v-html — 正文经 renderStatement 白名单清洗 -->
      <div v-else-if="content" class="reader__body statement" v-html="renderedContentHtml"></div>
    </article>
  </section>
</template>

<style scoped>
.state__retry {
  margin-left: 10px;
  padding: 2px 10px;
  border: 1px solid var(--cq-border);
  border-radius: 6px;
  background: var(--cq-panel-raised);
  color: var(--cq-fg);
  cursor: pointer;
}

.state__login {
  margin-left: 10px;
  padding: 2px 10px;
  border: 1px solid var(--cq-danger);
  border-radius: 6px;
  background: var(--cq-panel-raised);
  color: var(--cq-danger);
  cursor: pointer;
}

.state__login:disabled {
  opacity: 0.55;
  cursor: default;
}

.solutions {
  margin-top: 16px;
  padding-top: 12px;
  border-top: 1px dashed var(--cq-border);
}

.solutions__bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin-bottom: 8px;
}

.solutions__title {
  margin: 0;
  font-size: 13px;
  color: var(--cq-muted);
  text-transform: uppercase;
  letter-spacing: 0.08em;
}

/* 排序下拉与阅读器导航并列(下拉仅 LeetCode 系平台渲染) */
.solutions__tools {
  display: flex;
  align-items: center;
  gap: 10px;
}

.solutions__order {
  display: flex;
  align-items: center;
  gap: 4px;
  font-size: 11px;
  color: var(--cq-muted);
}

.solutions__order-select {
  padding: 1px 4px;
  border: 1px solid var(--cq-border);
  border-radius: 6px;
  background: var(--cq-panel-raised);
  color: var(--cq-fg);
  font-size: 12px;
  cursor: pointer;
}

.solutions__nav {
  display: flex;
  gap: 4px;
}

.solutions__nav-btn {
  min-width: 26px;
  padding: 1px 6px;
  border: 1px solid var(--cq-border);
  border-radius: 6px;
  background: var(--cq-panel-raised);
  color: var(--cq-fg);
  font-size: 12px;
  line-height: 1.5;
  cursor: pointer;
}

.solutions__nav-btn:disabled {
  opacity: 0.45;
  cursor: default;
}

.solutions__state {
  margin: 4px 0;
  font-size: 12px;
  color: var(--cq-muted);
}

.solutions__state--error {
  color: var(--cq-danger);
}

.solutions__list {
  margin: 0;
  padding: 0;
  list-style: none;
}

.solutions__item {
  padding: 2px 0;
  font-size: 13px;
}

.solutions__open {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  padding: 4px 8px;
  border: 1px solid transparent;
  border-radius: 6px;
  background: transparent;
  color: var(--cq-fg);
  text-align: left;
  cursor: pointer;
}

.solutions__open:hover {
  border-color: var(--cq-border);
  background: var(--cq-panel);
}

.solutions__item-title {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.solutions__read {
  flex-shrink: 0;
  font-size: 11px;
  color: var(--cq-muted);
}

.reader {
  border: 1px solid var(--cq-border);
  border-radius: 8px;
  background: var(--cq-panel);
  padding: 10px 12px;
}

.reader__header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin-bottom: 8px;
}

.reader__title {
  margin: 0;
  font-size: 14px;
  line-height: 1.4;
  overflow-wrap: anywhere;
}

.reader__external {
  flex-shrink: 0;
  padding: 1px 10px;
  border: 1px solid var(--cq-border);
  border-radius: 6px;
  background: var(--cq-panel-raised);
  color: var(--cq-fg);
  font-size: 11px;
  white-space: nowrap;
  cursor: pointer;
}

.reader__state {
  margin: 4px 0;
  font-size: 12px;
  color: var(--cq-muted);
}

.reader__state--error {
  color: var(--cq-danger);
}

.reader__body {
  max-height: 60vh;
  overflow-y: auto;
  padding-right: 4px;
}
</style>
