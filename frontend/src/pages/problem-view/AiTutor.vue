<script setup lang="ts">
/**
 * AI 伴学(2.2.0):层层递进提示——一次只解锁一层(类型思路 → 知识点伪代码 →
 * 参考实现 → 可优化点 → 优化代码),点击驱动,不直接剧透答案。
 *
 * - 挂载后静默探测 /api/ai/config:未配置展示引导 +「打开设置」(桥 ai:openSettings);
 *   探测失败整块隐藏(附属能力,不阻塞题面)。
 * - 已揭示层 localStorage 缓存(cq-ai-hints:<platform>:<remoteId>),重开题面
 *   不重花 token;后续请求把缓存层作 history 带回供模型衔接。「重新开始」清缓存。
 * - 每层 content 为 markdown,走 renderStatement 白名单清洗渲染(hljs 高亮复用)。
 */
import { computed, ref, watch } from 'vue'
import { TOPIC_AI_OPEN_SETTINGS, cqBridge } from '../../bridge/cq-bridge'
import { describeError, requestAiHint, fetchAiTutorConfig, type AiHintResult, type AiTutorConfig } from '../../lib/api'
import { renderStatement } from '../../lib/statement'

const props = defineProps<{
  platform: string
  remoteId: string
}>()

/** 逐层按钮文案(第 N 次点击);与后端层标题一一对应。 */
const NEXT_BUTTONS = [
  '💡 给我一点提示',
  '再深入一点（知识点+伪代码）',
  '看看参考代码',
  '还有什么可优化的？',
  '给出优化后的代码',
]
const MAX_STAGE = 5

const config = ref<AiTutorConfig | null>(null)
const unlocked = ref<AiHintResult[]>([])
const pending = ref(false)
const error = ref('')

const nextStage = computed(() => unlocked.value.length + 1)
const nextButton = computed(() => (pending.value ? 'AI 正在思考…' : NEXT_BUTTONS[nextStage.value - 1] ?? ''))

function cacheKey(): string {
  return `cq-ai-hints:${props.platform}:${props.remoteId}`
}

/** 切题/挂载:从缓存恢复已揭示层(损坏缓存按空处理,不致命)。 */
function loadFromCache(): void {
  unlocked.value = []
  error.value = ''
  try {
    const raw = localStorage.getItem(cacheKey())
    if (raw) unlocked.value = JSON.parse(raw) as AiHintResult[]
  } catch {
    // 损坏缓存:视同未解锁,重新生成
  }
}

watch(() => [props.platform, props.remoteId], loadFromCache, { immediate: true })

function loadConfig(): void {
  fetchAiTutorConfig()
    .then((result) => {
      config.value = result
    })
    .catch(() => {
      config.value = null // 端点未装配/网络抖动:整块隐藏
    })
}

loadConfig()

/** AI markdown → 白名单 HTML(同题面渲染管线)。 */
function rendered(hint: AiHintResult): string {
  return renderStatement(hint.content, 'MARKDOWN')
}

/** 揭示下一层:history 带上已揭示层;成功落缓存。 */
async function revealNext(): Promise<void> {
  if (pending.value || nextStage.value > MAX_STAGE) return
  pending.value = true
  error.value = ''
  try {
    const hint = await requestAiHint({
      platform: props.platform,
      remoteId: props.remoteId,
      stage: nextStage.value,
      history: unlocked.value.map((layer) => ({ stage: layer.stage, content: layer.content })),
    })
    unlocked.value = [...unlocked.value, hint]
    try {
      localStorage.setItem(cacheKey(), JSON.stringify(unlocked.value))
    } catch {
      // localStorage 不可用:仅本次会话可续看
    }
  } catch (cause) {
    error.value = describeError(cause)
  } finally {
    pending.value = false
  }
}

/** 清缓存重新来一轮(题目不变也不省钱——重新生成,刻意为之)。 */
function restart(): void {
  unlocked.value = []
  error.value = ''
  try {
    localStorage.removeItem(cacheKey())
  } catch {
    // 同上
  }
}

/** 未配置引导:打开 IDE 设置页(用户配完回来点「刷新」重探)。 */
function openSettings(): void {
  cqBridge().send(TOPIC_AI_OPEN_SETTINGS, {})
}
</script>

<template>
  <!-- 探测失败(config=null)整块隐藏,不阻塞题面 -->
  <section v-if="config" class="ai-tutor" aria-label="AI 伴学">
    <h2 class="ai-tutor__title">AI 伴学</h2>
    <template v-if="!config.configured">
      <p class="ai-tutor__state">
        在设置中配置 AI 接口后，这里会一步步给提示（思路 → 伪代码 → 代码 → 优化），而不是直接甩答案。
      </p>
      <div class="ai-tutor__actions">
        <button type="button" class="ai-tutor__btn" @click="openSettings">打开设置</button>
        <button type="button" class="ai-tutor__btn ai-tutor__btn--ghost" @click="loadConfig">已配置好？刷新</button>
      </div>
    </template>
    <template v-else>
      <details v-for="hint in unlocked" :key="hint.stage" class="ai-tutor__layer" open>
        <summary class="ai-tutor__layer-title">第 {{ hint.stage }} 层 · {{ hint.title }}</summary>
        <!-- eslint-disable-next-line vue/no-v-html — AI 输出经 renderStatement 白名单清洗 -->
        <div class="ai-tutor__layer-body" v-html="rendered(hint)"></div>
      </details>
      <p v-if="error" class="ai-tutor__state ai-tutor__state--error" role="alert">{{ error }}</p>
      <div class="ai-tutor__actions">
        <button
          v-if="nextStage <= MAX_STAGE"
          type="button"
          class="ai-tutor__btn"
          :disabled="pending"
          @click="revealNext"
        >
          {{ nextButton }}
        </button>
        <button v-else type="button" class="ai-tutor__btn ai-tutor__btn--ghost" @click="restart">🔄 重新开始</button>
      </div>
    </template>
  </section>
</template>

<style scoped>
/* 与 .hints 折叠区同语言:虚线框 + --cq-* 变量,亮/暗主题共用 */
.ai-tutor {
  margin-top: 12px;
  padding: 8px 12px;
  border: 1px dashed var(--cq-border);
  border-radius: 8px;
}

.ai-tutor__title {
  margin: 0 0 6px;
  font-size: 13px;
  color: var(--cq-accent);
}

.ai-tutor__state {
  margin: 0 0 6px;
  font-size: 12px;
  color: var(--cq-muted);
}

.ai-tutor__state--error {
  color: var(--cq-danger, #d05050);
}

.ai-tutor__layer {
  padding: 2px 0;
  font-size: 13px;
}

.ai-tutor__layer-title {
  color: var(--cq-accent);
  cursor: default;
  user-select: none;
}

.ai-tutor__layer-body {
  margin: 4px 0 8px;
  color: var(--cq-fg);
  overflow-wrap: anywhere;
}

/* 渲染产物(.statement 同族样式由全局 statement.css 提供;此处仅兜底段落间距) */
.ai-tutor__layer-body :deep(p:first-child) {
  margin-top: 0;
}

.ai-tutor__actions {
  display: flex;
  gap: 8px;
  margin-top: 6px;
}

.ai-tutor__btn {
  padding: 4px 12px;
  border: 1px solid var(--cq-accent);
  border-radius: 6px;
  background: var(--cq-accent);
  color: var(--cq-accent-fg);
  font-size: 12px;
  cursor: pointer;
}

.ai-tutor__btn:disabled {
  opacity: 0.6;
  cursor: wait;
}

.ai-tutor__btn--ghost {
  background: var(--cq-panel-raised);
  border-color: var(--cq-border);
  color: var(--cq-fg);
}

.ai-tutor__btn--ghost:hover {
  border-color: var(--cq-accent);
}
</style>
