<script setup lang="ts">
/**
 * AI 伴学独立页(2.3.0):从题面页搬迁为右窗第四 tab 的独立板块。
 *
 * - URL query `?problem=<platform>\t<remoteId>`(Kotlin 侧 LazyJcefRouteTab
 *   queryKey=problem 构造;题面页「AI 伴学」按钮经 ai:tutor:open 桥跳转定向)。
 * - 一次生成全部 8 层(POST /api/ai/hints,loading 30~60s),整份 localStorage 缓存
 *   (`cq-ai-tutor-layers:<platform>:<remoteId>`),重开零 token 续看。生成逻辑在
 *   ./generate.ts 共享(题面页入口就地生成也走同一通道)。
 * - 生成完成第 1 层自动展开并计入解锁(1/8 起步)+ 完成 toast;解锁缓存缺失的
 *   缓存恢复同样自动展开第 1 层;已解锁 N/8 当实力刻度——点开层数越少就独立
 *   解出,实力越强。解锁数随 layers 缓存持久化。
 * - 未配置 → 引导(桥 ai:openSettings 打开设置页 +「刷新」重探)。
 * - 每层 content 走 renderStatement 白名单清洗渲染(hljs/KaTeX 复用)。
 */
import { computed, onMounted, onUnmounted, ref } from 'vue'
import AppShell from '../../components/AppShell.vue'
import CqIcon from '../../components/CqIcon.vue'
import {
  TOPIC_AI_CODE_REVIEW,
  TOPIC_AI_CODE_REVIEW_RESULT,
  TOPIC_AI_IMPORT_TEST_CASES_RESULT,
  TOPIC_AI_OPEN_SETTINGS,
  cqBridge,
} from '../../bridge/cq-bridge'
import { describeError, fetchAiTutorConfig, type AiLayer, type AiTutorConfig } from '../../lib/api'
import { renderStatement } from '../../lib/statement'
import {
  clearCache,
  generateAndCache,
  loadFromCache,
  unlockedCacheKey,
  writeCache,
} from './generate'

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

/** 2.5.0:完成/诊断 toast(4s 自动消失,模式同题面页 timerNotice)。 */
const notice = ref('')
let noticeTimeout: ReturnType<typeof setTimeout> | null = null

function noticeToast(text: string): void {
  notice.value = text
  if (noticeTimeout !== null) clearTimeout(noticeTimeout)
  noticeTimeout = setTimeout(() => {
    notice.value = ''
    noticeTimeout = null
  }, 4000)
}

/** 已解锁层数(实力刻度:越少 = 越早独立解出)。 */
const unlockedCount = computed(() => unlockedStages.value.size)

/** 自动展开第 1 层(后端按 stage 升序返回,首元素即最小层)并计入解锁(1/N 起步)。 */
function unlockFirstLayer(): void {
  const first = layers.value[0]
  if (!first) return
  unlockedStages.value = new Set([first.stage])
  writeCache(unlockedCacheKey(platform, remoteId), [...unlockedStages.value])
}

/**
 * 从缓存恢复已生成层与解锁进度(重开 IDE / 切回本 tab 零 token)。
 * unlocked 缓存缺失(null)且 layers 存在时自动展开+计入第 1 层——题面页生成后
 * 首次进 AI 页即见内容;unlocked 缓存存在(含空数组)则严格按缓存恢复。
 */
function restoreFromCache(): void {
  if (!hasProblem) return
  const cached = loadFromCache(platform, remoteId)
  layers.value = cached.layers ?? EMPTY_LAYERS
  if (cached.unlocked !== null) {
    unlockedStages.value = new Set(cached.unlocked)
    return
  }
  unlockedStages.value = new Set()
  if (layers.value.length > 0) {
    unlockFirstLayer()
  }
}

/** 点开某层 details 即计入解锁并持久化。 */
function toggleLayer(stage: number, open: boolean): void {
  if (!open) return
  if (unlockedStages.value.has(stage)) return
  unlockedStages.value = new Set([...unlockedStages.value, stage])
  writeCache(unlockedCacheKey(platform, remoteId), [...unlockedStages.value])
}

/** 单次生成全部层级;成功整份缓存并自动展开第 1 层 + 完成 toast。 */
async function generate(): Promise<void> {
  if (pending.value || !hasProblem) return
  pending.value = true
  error.value = ''
  importMsg.value = ''
  try {
    const result = await generateAndCache(platform, remoteId)
    layers.value = result.layers
    unlockFirstLayer()
    const cases = result.testCases ?? []
    if (cases.length > 0) {
      importMsg.value = `正在导入 ${cases.length} 个特殊测试用例…`
      importMsgIsError.value = false
    }
    noticeToast(`已生成 ${result.layers.length} 层提示`)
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

/** 诊断结果回推:ok 渲染四块(首块自动展开)+ 完成 toast,失败展示错误(未开刷引导)。 */
function handleCodeReviewResult(payload: unknown): void {
  const result = payload as { ok?: boolean; sections?: CodeSection[]; error?: string }
  reviewPending.value = false
  if (!result) return
  if (result.ok && result.sections) {
    reviewSections.value = result.sections
    noticeToast('AI 诊断完成')
  } else {
    reviewSections.value = []
    reviewError.value = result.error || 'AI 诊断失败'
  }
}

/** 重新生成:一键——清缓存后直接重新生成(旧层保持显示直至新结果,无中间空态;
 * pending 期间按钮禁用防重入;解锁进度随新结果重置为 1/N)。 */
function regenerate(): void {
  if (pending.value || !hasProblem) return
  clearCache(platform, remoteId)
  void generate()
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
  restoreFromCache()
  loadConfig()
  // 特殊用例导入结果回推(桥单例分发,随页面卸载由桥生命周期清理)
  cqBridge().on(TOPIC_AI_IMPORT_TEST_CASES_RESULT, handleImportResult)
  // 2.4.0:代码诊断结果回推
  cqBridge().on(TOPIC_AI_CODE_REVIEW_RESULT, handleCodeReviewResult)
})

onUnmounted(() => {
  if (noticeTimeout !== null) {
    clearTimeout(noticeTimeout)
    noticeTimeout = null
  }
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
        <!-- 2.5.0:生成/诊断 pending 时页头徽标位换「AI 生成中…」动效徽标 -->
        <span v-if="pending" class="tutor-header__badge tutor-header__badge--busy">
          <span class="cq-spinner" aria-hidden="true"></span>AI 生成中…
        </span>
        <span v-else-if="reviewPending" class="tutor-header__badge tutor-header__badge--busy">
          <span class="cq-spinner" aria-hidden="true"></span>AI 诊断中…
        </span>
        <span
          v-else-if="layers.length > 0"
          class="tutor-header__badge"
          title="点开层数越少 = 独立解出能力越强"
        >
          已解锁 {{ unlockedCount }}/{{ layers.length }} 层
        </span>
        <button
          v-if="layers.length > 0"
          type="button"
          class="tutor-btn tutor-btn--ghost"
          :disabled="pending"
          @click="regenerate"
        ><CqIcon name="refresh" /> 重新生成</button>
      </header>

      <!-- 2.5.0:生成/诊断完成 toast(4s 自动消失) -->
      <p v-if="notice" class="toast toast--ok" role="status">{{ notice }}</p>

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
        <h2 class="tutor-review__title">代码诊断</h2>
        <p class="tutor-state">基于你当前写的代码针对性分析：解读思路 → 找问题 → 给修改建议 → 指优化方向。代码随时变，每次点击都重新分析。</p>
        <div class="tutor-actions">
          <button type="button" class="tutor-btn" :disabled="reviewPending" @click="requestCodeReview">
            {{ reviewPending ? 'AI 正在分析你的代码…' : '诊断我的代码' }}
          </button>
        </div>
        <p v-if="reviewError" class="tutor-state tutor-state--error" role="alert">{{ reviewError }}</p>
        <!-- 2.5.0:诊断结果首块自动展开,其余收起 -->
        <details
          v-for="(section, index) in reviewSections"
          :key="section.stage"
          class="tutor-layer"
          :open="index === 0"
        >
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

/* 2.5.0:解锁徽标 accent-soft 底 + accent 字(替代 accent 实底);busy 态挂 spinner */
.tutor-header__badge {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 2px 10px;
  border: 1px solid var(--cq-accent);
  border-radius: 999px;
  background: var(--cq-accent-soft);
  color: var(--cq-accent);
  font-size: 12px;
}

/* 2.5.0:内容卡 solid 边框;未配置引导卡保留虚线 */
.tutor-layer {
  padding: 8px 12px;
  border: 1px solid var(--cq-border);
  border-radius: 8px;
  margin-bottom: 8px;
}

.tutor-card {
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
  color: var(--cq-fg);
  cursor: pointer;
  user-select: none;
  font-size: 13px;
}

.tutor-layer__title:hover {
  background: var(--cq-accent-soft);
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

/* 2.4.0:代码诊断独立轨道(与 8 层刻度互不影响,点开不计数);2.5.0 内容卡 solid 边框 */
.tutor-review {
  margin-top: 14px;
  padding: 8px 12px;
  border: 1px solid var(--cq-border);
  border-radius: 8px;
}

.tutor-review__title {
  margin: 0 0 6px;
  font-size: 13px;
  color: var(--cq-fg);
}
</style>
