<script setup lang="ts">
/**
 * AI 伴学独立页(2.3.0):从题面页搬迁为右窗第四 tab 的独立板块。
 *
 * - URL query `?problem=<platform>\t<remoteId>`(Kotlin 侧 LazyJcefRouteTab
 *   queryKey=problem 构造;题面页「AI 伴学」按钮经 ai:tutor:open 桥跳转定向)。
 * - 一次生成全部 8 层(POST /api/ai/hints,loading 30~60s),整份 localStorage 缓存
 *   (`cq-ai-tutor-layers:<platform>:<remoteId>`),重开零 token 续看。
 * - 逐层 <details> 默认收起,点开即计入解锁;页头徽标「已解锁 N/8 层」当实力刻度
 *   ——点开层数越少就独立解出,实力越强。解锁数随 layers 缓存持久化。
 * - 未配置 → 引导(桥 ai:openSettings 打开设置页 +「刷新」重探)。
 * - 每层 content 走 renderStatement 白名单清洗渲染(hljs/KaTeX 复用)。
 */
import { computed, onMounted, ref } from 'vue'
import AppShell from '../../components/AppShell.vue'
import {
  TOPIC_AI_CODE_REVIEW,
  TOPIC_AI_CODE_REVIEW_RESULT,
  TOPIC_AI_IMPORT_TEST_CASES,
  TOPIC_AI_IMPORT_TEST_CASES_RESULT,
  TOPIC_AI_OPEN_SETTINGS,
  cqBridge,
} from '../../bridge/cq-bridge'
import { describeError, fetchAiTutorConfig, generateAiLayers, type AiLayer, type AiTutorConfig } from '../../lib/api'
import { renderStatement } from '../../lib/statement'

/** URL query `problem` 串:`<platform>\t<remoteId>`。 */
const problemParam = new URLSearchParams(window.location.search).get('problem') ?? ''
const [platform, remoteId] = problemParam.includes('\t') ? (problemParam.split('\t') as [string, string]) : ['', '']
const hasProblem = platform !== '' && remoteId !== ''

const MAX_STAGE = 8
const EMPTY_LAYERS: AiLayer[] = []

const config = ref<AiTutorConfig | null>(null)
const layers = ref<AiLayer[]>(EMPTY_LAYERS)
const unlockedStages = ref<Set<number>>(new Set())
const pending = ref(false)
const error = ref('')

/** 2.3.0:特殊用例自动导入状态(成功条数 / 失败引导文案;空串 = 无导入)。 */
const importMsg = ref('')
const importMsgIsError = ref(false)

/** 2.4.0:代码诊断(独立轨道,不缓存——代码随时变,每次点击现读现分析)。 */
interface CodeSection {
  stage: number
  title: string
  content: string
}

const reviewSections = ref<CodeSection[]>([])
const reviewPending = ref(false)
const reviewError = ref('')

function layersKey(): string {
  return `cq-ai-tutor-layers:${platform}:${remoteId}`
}

function unlockedKey(): string {
  return `cq-ai-tutor-unlocked:${platform}:${remoteId}`
}

/** 已解锁层数(实力刻度:越少 = 越早独立解出)。 */
const unlockedCount = computed(() => unlockedStages.value.size)

function readJsonCache<T>(key: string): T | null {
  try {
    const raw = localStorage.getItem(key)
    return raw ? (JSON.parse(raw) as T) : null
  } catch {
    return null // 损坏缓存视同未缓存
  }
}

function writeCache(key: string, value: unknown): void {
  try {
    localStorage.setItem(key, JSON.stringify(value))
  } catch {
    // localStorage 不可用:仅本次会话可续看
  }
}

/** 缓存值形态(2.3.0:layers + testCases 整份缓存;恢复只消费 layers,不重导入)。 */
interface LayersCache {
  layers: AiLayer[]
  testCases?: Array<{ input: string; expected: string }>
}

/** 从缓存恢复已生成层与解锁进度(重开 IDE / 切回本 tab 零 token)。 */
function loadFromCache(): void {
  const cached = hasProblem ? readJsonCache<LayersCache>(layersKey()) : null
  layers.value = cached?.layers ?? EMPTY_LAYERS
  const unlocked = hasProblem ? readJsonCache<number[]>(unlockedKey()) : null
  unlockedStages.value = new Set(unlocked ?? [])
}

/** 点开某层 details 即计入解锁并持久化。 */
function toggleLayer(stage: number, open: boolean): void {
  if (!open) return
  if (unlockedStages.value.has(stage)) return
  unlockedStages.value = new Set([...unlockedStages.value, stage])
  writeCache(unlockedKey(), [...unlockedStages.value])
}

/** 单次生成全部层级;成功整份缓存,含特殊用例则自动发导入桥。 */
async function generate(): Promise<void> {
  if (pending.value || !hasProblem) return
  pending.value = true
  error.value = ''
  importMsg.value = ''
  try {
    const result = await generateAiLayers(platform, remoteId)
    layers.value = result.layers
    writeCache(layersKey(), { layers: result.layers, testCases: result.testCases ?? [] })
    const cases = result.testCases ?? []
    if (cases.length > 0) {
      importMsg.value = `正在导入 ${cases.length} 个特殊测试用例…`
      importMsgIsError.value = false
      cqBridge().send(TOPIC_AI_IMPORT_TEST_CASES, { platform, remoteId, cases })
    }
  } catch (cause) {
    error.value = describeError(cause)
  } finally {
    pending.value = false
  }
}

/** 导入结果回推:成功记条数,失败按未开刷等错误引导。 */
function handleImportResult(payload: unknown): void {
  const result = payload as { ok?: boolean; count?: number; error?: string }
  if (!result) return
  importMsgIsError.value = !result.ok
  importMsg.value = result.ok
    ? `已导入 ${result.count} 个特殊测试用例（测试用例页可见，来源 AI）`
    : result.error || '特殊用例导入失败'
}

/** 2.4.0:发起代码诊断(Kotlin 现读入口文件含未保存 buffer)。 */
function requestCodeReview(): void {
  if (reviewPending.value || !hasProblem) return
  reviewPending.value = true
  reviewError.value = ''
  cqBridge().send(TOPIC_AI_CODE_REVIEW, { platform, remoteId })
}

/** 诊断结果回推:ok 渲染四块,失败展示错误(未开刷引导)。 */
function handleCodeReviewResult(payload: unknown): void {
  const result = payload as { ok?: boolean; sections?: CodeSection[]; error?: string }
  reviewPending.value = false
  if (!result) return
  if (result.ok && result.sections) {
    reviewSections.value = result.sections
  } else {
    reviewSections.value = []
    reviewError.value = result.error || 'AI 诊断失败'
  }
}

/** 重新生成:清层与解锁进度(同一题重新花 token 生成,刻意为之)。 */
function regenerate(): void {
  layers.value = EMPTY_LAYERS
  unlockedStages.value = new Set()
  error.value = ''
  importMsg.value = ''
  try {
    localStorage.removeItem(layersKey())
    localStorage.removeItem(unlockedKey())
  } catch {
    // 同上
  }
}

function openSettings(): void {
  cqBridge().send(TOPIC_AI_OPEN_SETTINGS, {})
}

function loadConfig(): void {
  fetchAiTutorConfig()
    .then((result) => {
      config.value = result
    })
    .catch(() => {
      config.value = null
    })
}

/** 层 markdown → 白名单 HTML(同题面渲染管线)。 */
function rendered(layer: AiLayer): string {
  return renderStatement(layer.content, 'MARKDOWN')
}

onMounted(() => {
  loadFromCache()
  loadConfig()
  // 特殊用例导入结果回推(桥单例分发,随页面卸载由桥生命周期清理)
  cqBridge().on(TOPIC_AI_IMPORT_TEST_CASES_RESULT, handleImportResult)
  // 2.4.0:代码诊断结果回推
  cqBridge().on(TOPIC_AI_CODE_REVIEW_RESULT, handleCodeReviewResult)
})
</script>

<template>
  <AppShell title="AI 伴学">
    <div v-if="!hasProblem" class="tutor-state">尚未选择题目——在题面页点「AI 伴学」进入。</div>
    <template v-else-if="config === null">
      <div class="tutor-state">AI 伴学不可用。</div>
    </template>
    <template v-else-if="!config.configured">
      <div class="tutor-card">
        <p class="tutor-state">
          在设置中配置 AI 接口后，这里会一次性生成 8 层提示（思路 → 知识点 → 伪代码 → 代码 → 优化 → 举一反三），逐层点开，用到的层数越少说明实力越强。
        </p>
        <div class="tutor-actions">
          <button type="button" class="tutor-btn" @click="openSettings">打开设置</button>
          <button type="button" class="tutor-btn tutor-btn--ghost" @click="loadConfig">已配置好？刷新</button>
        </div>
      </div>
    </template>
    <template v-else>
      <header class="tutor-header">
        <h1 class="tutor-header__title">AI 伴学</h1>
        <span v-if="layers.length > 0" class="tutor-header__badge" title="点开层数越少 = 独立解出能力越强">
          已解锁 {{ unlockedCount }}/{{ layers.length }} 层
        </span>
        <button
          v-if="layers.length > 0"
          type="button"
          class="tutor-btn tutor-btn--ghost"
          @click="regenerate"
        >🔄 重新生成</button>
      </header>

      <div v-if="layers.length === 0" class="tutor-card">
        <p class="tutor-state">
          一次性生成全部 {{ MAX_STAGE }} 层提示，约需 30~60 秒。生成后逐层点开——独立解出时点开的层数就是你的实力刻度。
        </p>
        <div class="tutor-actions">
          <button type="button" class="tutor-btn" :disabled="pending" @click="generate">
            {{ pending ? 'AI 正在生成（约 30~60 秒）…' : `生成全部提示（${MAX_STAGE} 层）` }}
          </button>
        </div>
      </div>
      <p v-if="error" class="tutor-state tutor-state--error" role="alert">{{ error }}</p>
      <!-- 2.3.0:特殊测试用例自动导入状态(成功条数 / 失败引导) -->
      <p
        v-if="importMsg"
        class="tutor-state"
        :class="{ 'tutor-state--error': importMsgIsError }"
        role="status"
      >{{ importMsg }}</p>

      <details
        v-for="layer in layers"
        :key="layer.stage"
        class="tutor-layer"
        :open="unlockedStages.has(layer.stage)"
        @toggle="toggleLayer(layer.stage, ($event.target as HTMLDetailsElement).open)"
      >
        <summary class="tutor-layer__title">第 {{ layer.stage }} 层 · {{ layer.title }}</summary>
        <!-- eslint-disable-next-line vue/no-v-html — AI 输出经 renderStatement 白名单清洗 -->
        <div class="tutor-layer__body" v-html="rendered(layer)"></div>
      </details>

      <!-- 2.4.0:代码诊断(独立轨道;基于用户已写代码,不缓存) -->
      <section class="tutor-review" aria-label="代码诊断">
        <h2 class="tutor-review__title">🔍 代码诊断</h2>
        <p class="tutor-state">基于你当前写的代码针对性分析：解读思路 → 找问题 → 给修改建议 → 指优化方向。代码随时变，每次点击都重新分析。</p>
        <div class="tutor-actions">
          <button type="button" class="tutor-btn" :disabled="reviewPending" @click="requestCodeReview">
            {{ reviewPending ? 'AI 正在分析你的代码…' : '诊断我的代码' }}
          </button>
        </div>
        <p v-if="reviewError" class="tutor-state tutor-state--error" role="alert">{{ reviewError }}</p>
        <details v-for="section in reviewSections" :key="section.stage" class="tutor-layer">
          <summary class="tutor-layer__title">{{ section.title }}</summary>
          <!-- eslint-disable-next-line vue/no-v-html — AI 输出经 renderStatement 白名单清洗 -->
          <div class="tutor-layer__body" v-html="rendered(section)"></div>
        </details>
      </section>
    </template>
  </AppShell>
</template>

<style scoped>
.tutor-header {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 10px;
}

.tutor-header__title {
  margin: 0;
  font-size: 15px;
  color: var(--cq-fg);
}

.tutor-header__badge {
  padding: 2px 10px;
  border: 1px solid var(--cq-accent);
  border-radius: 999px;
  background: var(--cq-accent);
  color: var(--cq-accent-fg);
  font-size: 12px;
}

.tutor-card,
.tutor-layer {
  padding: 8px 12px;
  border: 1px dashed var(--cq-border);
  border-radius: 8px;
  margin-bottom: 8px;
}

.tutor-state {
  margin: 0 0 6px;
  font-size: 12px;
  color: var(--cq-muted);
}

.tutor-state--error {
  color: var(--cq-danger, #d05050);
}

.tutor-actions {
  display: flex;
  gap: 8px;
  margin-top: 6px;
}

.tutor-btn {
  padding: 4px 12px;
  border: 1px solid var(--cq-accent);
  border-radius: 6px;
  background: var(--cq-accent);
  color: var(--cq-accent-fg);
  font-size: 12px;
  cursor: pointer;
}

.tutor-btn:disabled {
  opacity: 0.6;
  cursor: wait;
}

.tutor-btn--ghost {
  background: var(--cq-panel-raised);
  border-color: var(--cq-border);
  color: var(--cq-fg);
}

.tutor-btn--ghost:hover {
  border-color: var(--cq-accent);
}

.tutor-layer__title {
  color: var(--cq-accent);
  cursor: pointer;
  user-select: none;
  font-size: 13px;
}

.tutor-layer__body {
  margin: 6px 0 4px;
  font-size: 13px;
  color: var(--cq-fg);
  overflow-wrap: anywhere;
}

.tutor-layer__body :deep(p:first-child) {
  margin-top: 0;
}

/* 2.4.0:代码诊断独立轨道(与 8 层刻度互不影响,点开不计数) */
.tutor-review {
  margin-top: 14px;
  padding: 8px 12px;
  border: 1px dashed var(--cq-border);
  border-radius: 8px;
}

.tutor-review__title {
  margin: 0 0 6px;
  font-size: 13px;
  color: var(--cq-accent);
}
</style>
