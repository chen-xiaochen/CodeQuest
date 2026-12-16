<script setup lang="ts">
/**
 * 题面页(WP20 真实数据):URL query `?platform=&remoteId=`(Kotlin 侧
 * ProblemViewNavigator 构造)→ /api/problem 拉取 → 渲染管线(清洗+hljs/KaTeX)。
 * WP26:题解引用列表区块(SolutionViewCapable 平台附加拉取)。
 * WP31:题解列表→应用内正文阅读器(同区块内切换,不另开页面)——
 * 复用题面 MD/HTML 渲染管线,浏览器风格导航工具栏(后退/前进/刷新),
 * 历史栈页内维护(cursor -1 = 列表根视图,同浏览器语义);站外打开仍留作
 * 兜底出口(经 `nav:openUrl` 桥消息)。
 * WP39:题面自定义 CSS——加载后 fetch `/api/custom.css`(text/css,按请求现读
 * 设置),非空则注入 `<style data-cq-custom-css>`;settings apply 后下次页面
 * 加载生效;卸载时移除注入节点。
 * WP41:题解排序下拉(仅 LeetCode 系平台;值/文案=旧 ArticleOrderByAction
 * 事实,变更即重拉)与 webview 缩放工具栏(−/100%/+,经 `webview:zoom`
 * 桥消息;题面与阅读器同属一个浏览器实例,天然共用;不持久化)。
 * WP50:文案全面中文化(排序选项 value 不变,仅 label 中文)。
 * WP64(1.7.0 F3):header「加入复习」按钮——本地主档 id 为确定性
 * `<platform>:<remoteId>` 映射,直接调 add(幂等);已排期(today 三组里查
 * 同 id 行)则两态切换为「已排期至 yyyy-MM-dd」。
 * WP65(1.7.0 F4):header 题目计时角标——收到题面数据即重置起表(切题自动
 * 重置);订阅 `submission:updated`(payload WP65 起含 platformId/problemRemoteId),
 * 命中当前题且 AC → 停表定格 + toast「本题耗时 xx」。会话级,开关
 * localStorage `cq-problem-timer-enabled`(默认开);网页直接提交不停表,属预期。
 * WP73(1.9.0 F1/F2):header 收藏星标两态(questionData 协议无收藏态字段,
 * 中性空心 + localStorage 本地记忆,点击乐观切换)+ 题目提示折叠区(懒加载,
 * 点击才发请求,逐条 details 默认收起)。
 */
import { computed, onMounted, onUnmounted, ref } from 'vue'
import AppShell from '../../components/AppShell.vue'
import CqIcon from '../../components/CqIcon.vue'
import SolutionsReader from './SolutionsReader.vue'
import { TOPIC_AUTH_LOGIN, TOPIC_AUTH_LOGIN_RESULT, TOPIC_AI_TUTOR_OPEN, TOPIC_CHALLENGE_CREATE, TOPIC_CHALLENGE_CREATE_RESULT, TOPIC_SUBMISSION_UPDATED, TOPIC_WEBVIEW_ZOOM, cqBridge } from '../../bridge/cq-bridge'
import {
  describeError,
  ApiError,
  addReviewProblem,
  fetchCustomCss,
  fetchProblemDetail,
  fetchProblemHints,
  fetchProblemSolutions,
  fetchReviewToday,
  toggleFavorite,
  type ProblemDetail,
  type SolutionArticle,
} from '../../lib/api'
import { difficultyClass } from '../../lib/difficulty'
import { formatEpochDay } from '../../lib/epochDay'
import { createProblemTimer, formatDuration, isAcceptedForProblem, isTimerEnabled, setTimerEnabled } from '../../lib/problemTimer'
import { renderStatement } from '../../lib/statement'
import { isLeetCodeFamily } from '../problems/platformGate'
import {
  generateAndCache,
  layersCacheKey,
  readJsonCache,
  type LayersCache,
} from '../ai-tutor/generate'

const detail = ref<ProblemDetail | null>(null)
const loading = ref(false)
const error = ref('')
/** 后端错误码(auth-expired 等);为 auth-expired 时错误态附登录入口(1.0.x)。 */
const errorCode = ref('')

const solutions = ref<SolutionArticle[]>([])
const solutionsLoading = ref(false)
/** 题解是附属区块:拉取失败只降级提示(如未登录),不影响题面主体。 */
const solutionsError = ref('')
/** 题解区块错误码;auth-expired 时附登录入口(1.0.x,如洛谷题解未登录)。 */
const solutionsErrorCode = ref('')

/** 登录请求进行中(结果回推前置灰按钮,防重复弹窗)。 */
const loginPending = ref(false)

/** 浏览链路登录入口(1.0.x):Kotlin 弹平台登录对话框,结果经 auth:login-result 回推。 */
function requestLogin(): void {
  if (loginPending.value || !platform) return
  loginPending.value = true
  cqBridge().send(TOPIC_AUTH_LOGIN, { platform })
}

/** 登录结果:仅本页平台;成功后重拉题面与题解(登录态已注入 cookie)。 */
function handleLoginResult(payload: unknown): void {
  const result = payload as { ok?: boolean; platform?: string }
  if (!result || result.platform !== platform) return
  loginPending.value = false
  if (result.ok) {
    void load()
    void loadSolutions()
  }
}

/** 一键开刷(1.0.x):题面数据全量自动带入,Kotlin 侧选语言→创建/复用工作区并打开编辑器。 */
const startPending = ref(false)
const startMsg = ref('')
/** 开刷成功 toast(4s 自动消失,同 timerNotice 模式——原成功分支完全无感)。 */
const startNotice = ref('')
let startNoticeTimeout: ReturnType<typeof setTimeout> | null = null

function showStartNotice(message: string): void {
  startNotice.value = message
  if (startNoticeTimeout !== null) clearTimeout(startNoticeTimeout)
  startNoticeTimeout = setTimeout(() => {
    startNotice.value = ''
    startNoticeTimeout = null
  }, 4000)
}

function startCoding(): void {
  const current = detail.value
  if (startPending.value || !current) return
  startPending.value = true
  startMsg.value = ''
  cqBridge().send(TOPIC_CHALLENGE_CREATE, {
    platform: current.platform,
    remoteId: current.remoteId,
    title: current.title,
    difficulty: current.difficulty,
    url: current.url,
  })
}

/** 开刷结果:失败 → header 下错误行;成功 → toast「已打开工作区,去编辑器开写」。 */
function handleCreateResult(payload: unknown): void {
  const result = payload as { ok?: boolean; error?: string }
  startPending.value = false
  if (result?.ok) {
    startMsg.value = ''
    showStartNotice('已打开工作区，去编辑器开写')
  } else {
    startMsg.value = result?.error || '创建失败'
  }
}

/** WP64:加入复习(1.7.0 F3)。 */
/** 已排期时为首个别到期日(epoch 秒);null = 未排期。 */
const reviewScheduledFor = ref<number | null>(null)
const reviewAdding = ref(false)
const reviewError = ref('')

/** 查当前题排期:today 三组里找同 id 行(附属能力,失败按未排期处理)。 */
async function loadReviewState(): Promise<void> {
  if (!platform || !remoteId) return
  try {
    const result = await fetchReviewToday()
    const row = [...result.overdue, ...result.today, ...result.upcoming].find(
      (item) => item.problemId === reviewProblemId,
    )
    reviewScheduledFor.value = row?.nextDate ?? null
  } catch {
    reviewScheduledFor.value = null
  }
}

/** 加入复习(幂等):成功切「已排期至 首个计划日」;失败按钮旁提示后端消息。 */
async function handleAddReview(): Promise<void> {
  if (reviewAdding.value || reviewScheduledFor.value !== null) return
  reviewAdding.value = true
  reviewError.value = ''
  try {
    const result = await addReviewProblem(reviewProblemId)
    reviewScheduledFor.value = result.planDates[0] ?? null
  } catch (cause) {
    reviewError.value = describeError(cause)
  } finally {
    reviewAdding.value = false
  }
}

/** WP65:题目计时器(会话级,开关 localStorage `cq-problem-timer-enabled` 默认开)。 */
const timerEnabled = ref(isTimerEnabled())
const problemTimer = createProblemTimer()
const timerText = ref('00:00')
/** AC 停表后的「本题耗时 xx」toast(短暂提示后自动消失)。 */
const timerNotice = ref('')
let timerNoticeTimeout: ReturnType<typeof setTimeout> | null = null
let timerTick: ReturnType<typeof setInterval> | null = null

function refreshTimerText(): void {
  timerText.value = formatDuration(problemTimer.elapsedMs())
}

/** 点角标切换计时开关并落 localStorage(刷新后保持);开 → 已有题面则立即起表。 */
function toggleTimer(): void {
  timerEnabled.value = !timerEnabled.value
  setTimerEnabled(timerEnabled.value)
  if (!timerEnabled.value) {
    if (timerTick !== null) {
      clearInterval(timerTick)
      timerTick = null
    }
  } else if (detail.value) {
    startTimer()
  }
}

/** 收到题面数据即重置起表(切题/刷新/登录重拉均按最新一次起表)。 */
function startTimer(): void {
  if (!timerEnabled.value) return
  problemTimer.start()
  refreshTimerText()
  if (timerTick === null) {
    timerTick = setInterval(refreshTimerText, 500)
  }
}

/** AC 命中当前题 → 停表定格 + toast;不匹配/非 AC 不动。 */
function handleSubmissionUpdated(payload: unknown): void {
  if (!problemTimer.isRunning()) return
  if (!isAcceptedForProblem(payload, platform, remoteId)) return
  if (!problemTimer.stop()) return
  if (timerTick !== null) {
    clearInterval(timerTick)
    timerTick = null
  }
  refreshTimerText()
  timerNotice.value = `本题耗时 ${timerText.value}`
  if (timerNoticeTimeout !== null) clearTimeout(timerNoticeTimeout)
  timerNoticeTimeout = setTimeout(() => {
    timerNotice.value = ''
    timerNoticeTimeout = null
  }, 4000)
}

function stopTimer(): void {
  if (timerTick !== null) {
    clearInterval(timerTick)
    timerTick = null
  }
  if (timerNoticeTimeout !== null) {
    clearTimeout(timerNoticeTimeout)
    timerNoticeTimeout = null
  }
}

const params = new URLSearchParams(window.location.search)
const platform = params.get('platform') ?? ''
const remoteId = params.get('remoteId') ?? ''

/** WP64:本地 problem 主档 id(后端确定性映射 `<platform>:<remoteId>`,add/complete 均用它)。 */
const reviewProblemId = `${platform}:${remoteId}`

/**
 * WP41:题解排序——仅 LeetCode 系平台有排序能力(原版排序器即 LC 题解视图
 * 专属;洛谷等如实忽略参数)。默认 hot 与后端缺省一致。
 */
const supportsSolutionOrder = isLeetCodeFamily(platform)
const solutionOrder = ref('hot')

/** WP73:收藏星标(1.9.0 F1)——questionData 协议无收藏态字段(WP72 双站实测),
 * 初始态走中性空心 + localStorage 本地记忆(`cq-fav-<platform>-<remoteId>`),
 * 点击乐观切换,POST toggle 成功保持+写记忆,失败回滚+按钮旁提示。 */
const favStorageKey = `cq-fav-${platform}-${remoteId}`
const favorited = ref(localStorage.getItem(favStorageKey) === '1')
const favPending = ref(false)
const favError = ref('')
/** 星标仅在题面携带 questionId(LC 数字主档 id)时可用;缺失(无概念平台/旧缓存)中性隐藏。 */
const favoriteAvailable = computed(() => Boolean(detail.value?.questionId))

async function toggleFavoriteStar(): Promise<void> {
  const current = detail.value
  if (favPending.value || !current?.questionId) return
  const target = !favorited.value
  favPending.value = true
  favorited.value = target
  favError.value = ''
  try {
    await toggleFavorite(current.platform, current.questionId, target)
    if (target) {
      localStorage.setItem(favStorageKey, '1')
    } else {
      localStorage.removeItem(favStorageKey)
    }
  } catch (cause) {
    favorited.value = !target
    favError.value =
      cause instanceof ApiError && cause.code === 'auth-expired'
        ? '请先登录'
        : describeError(cause)
  } finally {
    favPending.value = false
  }
}

/** WP73:题目提示(1.9.0 F2,仅 LC 系平台有该能力)——懒加载,未点击零请求;
 * null = 未拉取过(首次点击拉取并展开,再点收起,再点展开不重拉)。 */
const supportsHints = isLeetCodeFamily(platform)
const hintsOpen = ref(false)
const hints = ref<string[] | null>(null)
const hintsLoading = ref(false)

async function toggleHints(): Promise<void> {
  if (!hintsOpen.value && hints.value === null) {
    if (hintsLoading.value) return
    hintsLoading.value = true
    try {
      hints.value = await fetchProblemHints(platform, remoteId)
    } catch {
      hints.value = [] // 无能力平台(404)等附属失败按「无提示」兜底,不阻塞题面
    } finally {
      hintsLoading.value = false
    }
    hintsOpen.value = true
    return
  }
  hintsOpen.value = !hintsOpen.value
}

/** hints 原文可含 HTML 实体(`&lt;code&gt;` 等,站方转义形态),文本渲染前解码
 * 为字面文本(纯文本插值无 v-html,零注入面;双转义序列不二次解码,如实)。 */
const HTML_ENTITIES: Record<string, string> = {
  '&lt;': '<',
  '&gt;': '>',
  '&quot;': '"',
  '&#39;': "'",
  '&nbsp;': ' ',
  '&amp;': '&',
}

function decodeEntities(text: string): string {
  return text.replace(/&(?:lt|gt|quot|#39|nbsp|amp);/g, (match) => HTML_ENTITIES[match] ?? match)
}

/** 排序变更即重拉列表(阅读器态无列表,重拉只更新底层数据,返回列表即见)。 */
function onOrderChange(order: string): void {
  solutionOrder.value = order
  void loadSolutions()
}

/** WP41:webview 缩放(delta 步进 / level 直设;Kotlin 侧钳制与生效)。 */
function zoomBy(delta: number): void {
  cqBridge().send(TOPIC_WEBVIEW_ZOOM, { delta })
}

function zoomReset(): void {
  cqBridge().send(TOPIC_WEBVIEW_ZOOM, { level: 0 })
}

/**
 * 2.5.0:AI 伴学就地生成入口——三态状态机(idle → generating → ready),点击不跳转。
 * idle 点按 → 按钮进 loading「AI 分析中…」后台生成 8 层并缓存(./ai-tutor/generate
 * 共享通道);完成 toast「AI 伴学已就绪」;ready 态再点才发 ai:tutor:open 跳转查看。
 * 失败复位 idle 可重试;挂载与收到题面数据时读缓存,该题已有 layers 缓存直接 ready。
 */
type AiEntryState = 'idle' | 'generating' | 'ready'
const aiEntryState = ref<AiEntryState>('idle')
const aiEntryLabel = computed(() =>
  aiEntryState.value === 'generating' ? 'AI 分析中…' : aiEntryState.value === 'ready' ? '查看 AI 伴学' : 'AI 伴学',
)
/** 完成/失败 toast(4s 自动消失,模式同 timerNotice)。 */
const aiNotice = ref('')
const aiNoticeIsError = ref(false)
let aiNoticeTimeout: ReturnType<typeof setTimeout> | null = null

function aiToast(text: string, isError = false): void {
  aiNotice.value = text
  aiNoticeIsError.value = isError
  if (aiNoticeTimeout !== null) clearTimeout(aiNoticeTimeout)
  aiNoticeTimeout = setTimeout(() => {
    aiNotice.value = ''
    aiNoticeTimeout = null
  }, 4000)
}

/** 挂载与收到题面数据时读 localStorage:该题已有 layers 缓存 → 直接就绪态。 */
function syncAiEntryState(): void {
  if (aiEntryState.value === 'generating') return
  if (readJsonCache<LayersCache>(layersCacheKey(platform, remoteId))?.layers?.length) {
    aiEntryState.value = 'ready'
  }
}

async function handleAiTutorClick(): Promise<void> {
  if (aiEntryState.value === 'ready') {
    cqBridge().send(TOPIC_AI_TUTOR_OPEN, { platform, remoteId })
    return
  }
  if (aiEntryState.value === 'generating') return
  aiEntryState.value = 'generating'
  try {
    await generateAndCache(platform, remoteId)
    aiEntryState.value = 'ready'
    aiToast('AI 伴学已就绪')
  } catch (cause) {
    aiEntryState.value = 'idle'
    aiToast(describeError(cause), true)
  }
}

const renderedHtml = computed(() => {
  if (!detail.value) return ''
  return renderStatement(detail.value.content, detail.value.contentFormat)
})

async function load(): Promise<void> {
  if (!platform || !remoteId) return
  loading.value = true
  error.value = ''
  errorCode.value = ''
  try {
    detail.value = await fetchProblemDetail(platform, remoteId)
    // WP65:收到题面数据即重置起表(失败态不起表,重试成功再起)
    startTimer()
    // 2.5.0:题面就绪即对表 AI 缓存态(已有生成缓存直接可查看)
    syncAiEntryState()
  } catch (cause) {
    error.value = describeError(cause)
    errorCode.value = cause instanceof ApiError ? cause.code : ''
  } finally {
    loading.value = false
  }
}

async function loadSolutions(): Promise<void> {
  if (!platform || !remoteId) return
  solutionsLoading.value = true
  solutionsError.value = ''
  solutionsErrorCode.value = ''
  try {
    // 排序键仅对支持排序的平台随请求发出(后端对其余平台忽略参数)
    const order = supportsSolutionOrder ? solutionOrder.value : undefined
    // items 缺失(端点契约被破坏/被通用 stub 拦截)时降级为空列表,不影响题面
    solutions.value = (await fetchProblemSolutions(platform, remoteId, order)).items ?? []
  } catch (cause) {
    solutions.value = []
    solutionsError.value = describeError(cause)
    solutionsErrorCode.value = cause instanceof ApiError ? cause.code : ''
  } finally {
    solutionsLoading.value = false
  }
}

/** WP39:注入的自定义 CSS 节点(卸载时移除,避免跨页面残留)。 */
let customStyleEl: HTMLStyleElement | null = null

/** WP39:题面自定义 CSS——非空才注入;失败静默(附属能力,不影响题面)。 */
async function injectCustomCss(): Promise<void> {
  try {
    const css = await fetchCustomCss()
    if (!css.trim()) return
    const el = document.createElement('style')
    el.setAttribute('data-cq-custom-css', '')
    el.textContent = css
    document.head.appendChild(el)
    customStyleEl = el
  } catch {
    // 端点未配置/网络抖动:跳过注入,题面照常渲染
  }
}

onMounted(() => {
  // 2.5.0:挂载即读 AI 缓存态(该题已生成过则按钮直接「查看 AI 伴学」)
  syncAiEntryState()
  void load()
  void loadSolutions()
  void injectCustomCss()
  void loadReviewState()
  detachLoginResult = cqBridge().on(TOPIC_AUTH_LOGIN_RESULT, handleLoginResult)
  detachCreateResult = cqBridge().on(TOPIC_CHALLENGE_CREATE_RESULT, handleCreateResult)
  // WP65:提交事件常订阅(开关关时未起表,处理函数直接返回;点角标可随时再开)
  detachSubmissionUpdated = cqBridge().on(TOPIC_SUBMISSION_UPDATED, handleSubmissionUpdated)
})

let detachLoginResult: (() => void) | null = null
let detachCreateResult: (() => void) | null = null
let detachSubmissionUpdated: (() => void) | null = null

onUnmounted(() => {
  detachLoginResult?.()
  detachLoginResult = null
  detachCreateResult?.()
  detachCreateResult = null
  detachSubmissionUpdated?.()
  detachSubmissionUpdated = null
  stopTimer()
  if (startNoticeTimeout !== null) {
    clearTimeout(startNoticeTimeout)
    startNoticeTimeout = null
  }
  if (aiNoticeTimeout !== null) {
    clearTimeout(aiNoticeTimeout)
    aiNoticeTimeout = null
  }
  customStyleEl?.remove()
  customStyleEl = null
})
</script>

<template>
  <AppShell title="题面">
    <!-- WP41:整页缩放工具栏(题面与阅读器共用;不持久化,加载即 100%) -->
    <div v-if="platform && remoteId" class="zoombar" role="toolbar" aria-label="页面缩放">
      <button
        type="button"
        class="zoombar__btn"
        title="缩小"
        aria-label="缩小"
        @click="zoomBy(-1)"
      >
        <CqIcon name="minus" />
      </button>
      <button
        type="button"
        class="zoombar__btn zoombar__btn--reset"
        title="恢复 100% 缩放"
        aria-label="恢复 100% 缩放"
        @click="zoomReset"
      >
        100%
      </button>
      <button
        type="button"
        class="zoombar__btn"
        title="放大"
        aria-label="放大"
        @click="zoomBy(1)"
      >
        <CqIcon name="plus" />
      </button>
    </div>

    <p v-if="!platform || !remoteId" class="state">
      尚未选择题目,请从题库列表打开。
    </p>

    <p v-else-if="error" class="state state--error" role="alert">
      {{ error }}
      <button
        v-if="errorCode === 'auth-expired'"
        type="button"
        class="state__login"
        :disabled="loginPending"
        @click="requestLogin"
      >
        {{ loginPending ? '登录中…' : '登录' }}
      </button>
      <button type="button" class="state__retry" @click="load">重试</button>
    </p>

    <p v-else-if="loading" class="state">正在加载题面…</p>

    <template v-else-if="detail">
      <header class="statement-header">
        <!-- meta 行:题号/标题 + 难度徽标/来源徽标 + 计时角标(纯信息区) -->
        <div class="statement-header__meta">
          <h2 class="statement-header__title">
            <span class="statement-header__remote">{{ detail.remoteId }}</span>
            {{ detail.title }}
          </h2>
          <span class="diff-badge" :class="difficultyClass(detail.difficulty)">{{ detail.difficulty }}</span>
          <span
            v-if="detail.source === 'cache'"
            class="statement-header__source"
            :data-source="detail.source"
            >本地缓存</span
          >
          <!-- WP65:题目计时角标(会话级;AC 停表定格,切题重置;点按切换开关) -->
          <button
            type="button"
            class="statement-header__timer"
            :class="{
              'statement-header__timer--stopped': timerEnabled && !problemTimer.isRunning() && timerText !== '00:00',
              'statement-header__timer--off': !timerEnabled,
            }"
            :aria-pressed="timerEnabled"
            :title="timerEnabled ? '本题用时(通过后定格),点击关闭计时' : '计时已关,点击开启'"
            @click="toggleTimer"
          >{{ timerEnabled ? timerText : '计时:关' }}</button>
        </div>
        <!-- actions 行:一键开刷(本页主操作)+ 次级动作;flex wrap 窄右窗不挤爆 -->
        <div class="statement-header__actions">
          <button
            type="button"
            class="btn btn--primary statement-header__start"
            :disabled="startPending"
            @click="startCoding"
          >
            {{ startPending ? '准备中…' : '一键开刷' }}
          </button>
          <!-- WP64+WP79:加入复习两态图标钮(未排期可点;已排期角标+aria/title 承载首到期日并禁用,add 幂等) -->
          <button
            type="button"
            class="statement-header__review statement-header__icon-btn"
            :class="{ 'statement-header__review--on': reviewScheduledFor !== null }"
            :disabled="reviewAdding || reviewScheduledFor !== null"
            :title="reviewScheduledFor !== null ? `已排期至 ${formatEpochDay(reviewScheduledFor)}` : '加入间隔复习计划(1,4,7,14,28,60 天)'"
            :aria-label="reviewScheduledFor !== null ? `已排期至 ${formatEpochDay(reviewScheduledFor)}` : reviewAdding ? '加入复习中…' : '加入间隔复习计划'"
            @click="handleAddReview"
          >
            <svg
              class="statement-header__icon"
              viewBox="0 0 14 14"
              width="12"
              height="12"
              aria-hidden="true"
              focusable="false"
            >
              <path
                d="M2 4.5h8.4M8.4 2.5l2 2-2 2M12 9.5H3.6M5.6 7.5l-2 2 2 2"
                fill="none"
                stroke="currentColor"
                stroke-width="1.5"
                stroke-linecap="round"
                stroke-linejoin="round"
              />
            </svg>
          </button>
          <!-- WP73:收藏星标两态(协议无收藏态字段,中性空心+本地记忆;乐观切换,失败回滚) -->
          <button
            v-if="favoriteAvailable"
            type="button"
            class="statement-header__fav"
            :class="{ 'statement-header__fav--on': favorited }"
            :disabled="favPending"
            :title="favorited ? '移出默认收藏夹' : '加入默认收藏夹'"
            :aria-label="favorited ? '移出默认收藏夹' : '加入默认收藏夹'"
            :aria-pressed="favorited"
            @click="toggleFavoriteStar"
          ><CqIcon :name="favorited ? 'star' : 'starOutline'" :size="13" /></button>
          <!-- WP73+WP79:题目提示图标钮(懒加载,点击才发请求;再点收起整个区块) -->
          <button
            v-if="supportsHints"
            type="button"
            class="statement-header__hints statement-header__icon-btn"
            :class="{ 'statement-header__hints--open': hintsOpen }"
            title="查看题目提示(逐条展开)"
            aria-label="查看题目提示"
            :aria-expanded="hintsOpen"
            @click="toggleHints"
          >
            <svg
              class="statement-header__icon"
              viewBox="0 0 14 14"
              width="12"
              height="12"
              aria-hidden="true"
              focusable="false"
            >
              <path
                d="M7 1.6a3.9 3.9 0 0 1 3.9 3.9c0 1.5-.8 2.3-1.5 3-.4.5-.6.9-.7 1.4H5.3c-.1-.5-.3-.9-.7-1.4-.7-.7-1.5-1.5-1.5-3A3.9 3.9 0 0 1 7 1.6Z"
                fill="none"
                stroke="currentColor"
                stroke-width="1.4"
                stroke-linejoin="round"
              />
              <path
                d="M5.6 11.8h2.8"
                fill="none"
                stroke="currentColor"
                stroke-width="1.4"
                stroke-linecap="round"
              />
            </svg>
          </button>
          <!-- 2.5.0:AI 伴学就地生成入口(三态:idle 点按后台生成→generating loading→
               ready 完成后再点才经 ai:tutor:open 跳转右窗 AI tab;失败复位可重试) -->
          <button
            v-if="detail"
            type="button"
            class="btn btn--primary statement-header__ai"
            :disabled="aiEntryState === 'generating'"
            :title="aiEntryState === 'ready' ? '查看已生成的 8 层提示(逐层解锁)' : '后台生成 8 层提示(约 30~60 秒),完成后可查看'"
            :aria-label="aiEntryLabel"
            @click="handleAiTutorClick"
          >
            <span v-if="aiEntryState === 'generating'" class="cq-spinner" aria-hidden="true"></span>
            <CqIcon v-else :name="aiEntryState === 'ready' ? 'check' : 'spark'" />
            {{ aiEntryLabel }}
          </button>
          <a
            v-if="detail.url"
            :href="detail.url"
            target="_blank"
            rel="noopener noreferrer"
          >
            站外打开
          </a>
        </div>
      </header>

      <!-- 错误提示独立行(收藏/复习/开刷三处;原 11px 挤排 header,现独立 alert 行) -->
      <p v-if="favError" class="state state--error" role="alert">{{ favError }}</p>
      <p v-if="reviewError" class="state state--error" role="alert">{{ reviewError }}</p>
      <p v-if="startMsg" class="state state--error" role="alert">{{ startMsg }}</p>

      <!-- 一键开刷成功 toast(工作区已打开,4s 自动消失) -->
      <p v-if="startNotice" class="toast toast--ok" role="status">{{ startNotice }}</p>

      <!-- WP65:AC 停表 toast(本题耗时,4s 自动消失) -->
      <p v-if="timerNotice" class="toast toast--ok" role="status">{{ timerNotice }}</p>

      <!-- 2.5.0:AI 伴学生成完成/失败 toast(4s 自动消失) -->
      <p
        v-if="aiNotice"
        class="toast"
        :class="aiNoticeIsError ? 'toast--error' : 'toast--ok'"
        role="status"
      >{{ aiNotice }}</p>

      <!-- eslint-disable-next-line vue/no-v-html — 内容经 renderStatement 白名单清洗 -->
      <article class="statement" v-html="renderedHtml"></article>

      <!-- WP73:题目提示(懒加载折叠区,题面与题解之间;逐条 details 默认收起) -->
      <section v-if="hintsOpen" class="hints" aria-label="题目提示">
        <p v-if="hintsLoading" class="hints__state">正在加载提示…</p>
        <p v-else-if="!hints || hints.length === 0" class="hints__state">无提示</p>
        <details v-else v-for="(hint, index) in hints" :key="index" class="hints__item">
          <summary class="hints__summary">提示 {{ index + 1 }}</summary>
          <p class="hints__text">{{ decodeEntities(hint) }}</p>
        </details>
      </section>

      <!-- WP26/WP31:题解区块与正文阅读器 -->
      <SolutionsReader
        :platform="platform"
        :remote-id="remoteId"
        :solutions="solutions"
        :solutions-loading="solutionsLoading"
        :solutions-error="solutionsError"
        :solutions-error-code="solutionsErrorCode"
        :login-pending="loginPending"
        :supports-solution-order="supportsSolutionOrder"
        :solution-order="solutionOrder"
        @change-order="onOrderChange"
        @refresh-list="loadSolutions"
        @request-login="requestLogin"
      />
    </template>
  </AppShell>
</template>

<style scoped>
/* WP41:整页缩放工具栏(−/100%/+;题面与阅读器共用一个浏览器级缩放)
 * 绝对定位贴内容区右上角,与题号行同行,不单独占一行 */
.zoombar {
  position: absolute;
  top: 12px;
  right: 12px;
  display: flex;
  gap: 4px;
}

.zoombar__btn {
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

.zoombar__btn--reset {
  min-width: 44px;
}

.statement-header {
  margin-bottom: 12px;
  /* 缩放栏绝对定位占头部右上约 24px 高,预留出这段高度,长标题/题号/提示文字都不会钻进缩放栏底下 */
  padding-top: 26px;
}

.statement-header__title {
  margin: 0;
  font-size: 17px;
  line-height: 1.4;
}

.statement-header__remote {
  display: block;
  font-size: 11px;
  color: var(--cq-muted);
  font-family: var(--cq-mono);
}

/* meta 行:题号/标题 + 徽标 + 计时角标;wrap 让长标题/窄右窗安全换行 */
.statement-header__meta {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
}

/* actions 行:一键开刷(主操作)+ 次级动作钮 + 站外链接 */
.statement-header__actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 8px;
}

.statement-header__start,
.statement-header__actions a {
  white-space: nowrap;
}

.statement-header__actions a {
  font-size: 12px;
}

.statement-header__source {
  padding: 1px 8px;
  font-size: 11px;
  border: 1px solid var(--cq-border);
  border-radius: 999px;
}

.statement-header__source[data-source='cache'] {
  color: var(--cq-success);
  border-color: var(--cq-success);
}

/* WP65:题目计时角标(等宽数字,停表后绿色定格;min-width 定宽消除「00:00」↔「计时:关」宽度跳变) */
.statement-header__timer {
  min-width: 72px;
  padding: 1px 8px;
  border: 1px solid var(--cq-border);
  border-radius: 6px;
  background: none;
  cursor: pointer;
  font-family: var(--cq-mono);
  font-variant-numeric: tabular-nums;
  font-size: 11px;
  color: var(--cq-muted);
}

.statement-header__timer--off {
  border-style: dashed;
  opacity: 0.6;
}

.statement-header__timer--stopped {
  color: var(--cq-success);
  border-color: var(--cq-success);
}

/* 1.0.x:一键开刷(题面数据自动带入,选语言即建工作区)——本页主操作,
 * 走全局 .btn/.btn--primary accent 主色(2.5.0 前为 success 绿描边);类名保留为测试/布局钩子 */

/* 2.5.0:AI 伴学文字胶囊(主色钮紧凑版;三态 idle/generating/ready,generating 挂 .cq-spinner) */
.statement-header__ai {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 1px 10px;
  border-radius: 999px;
  font-size: 12px;
  white-space: nowrap;
}

/* WP79:次级操作图标按钮基座(review/hints/收藏同组——统一 26px 方框,SVG currentColor,亮/暗共用 --cq-* 变量) */
.statement-header__icon-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 26px;
  height: 26px;
  padding: 0;
  border: 1px solid var(--cq-border);
  border-radius: 6px;
  background: var(--cq-panel-raised);
  color: var(--cq-muted);
  cursor: pointer;
  position: relative;
}

.statement-header__icon-btn:disabled {
  opacity: 0.55;
  cursor: default;
}

/* WP79:加入复习已排期角标(accent 圆点示「已在计划中」;review 类名保留为行为钩子) */
.statement-header__review--on::after {
  content: '';
  position: absolute;
  top: -3px;
  right: -3px;
  width: 7px;
  height: 7px;
  border: 1px solid var(--cq-panel-raised);
  border-radius: 50%;
  background: var(--cq-accent);
}

/* WP73:收藏星标两态(空心中性/实心 accent;协议无收藏态字段,本地记忆) */
.statement-header__fav {
  min-width: 26px;
  padding: 1px 6px;
  border: 1px solid var(--cq-border);
  border-radius: 6px;
  background: var(--cq-panel-raised);
  color: var(--cq-muted);
  font-size: 13px;
  line-height: 1.5;
  cursor: pointer;
}

.statement-header__fav--on {
  color: var(--cq-accent);
  border-color: var(--cq-accent);
}

.statement-header__fav:disabled {
  opacity: 0.55;
  cursor: default;
}

/* WP73+WP79:题目提示图标按钮(与星标同区;展开态 accent 描边示开,盒型走 __icon-btn 基座) */

.statement-header__hints--open {
  color: var(--cq-accent);
  border-color: var(--cq-accent);
}

/* WP73:题目提示折叠区(题面与题解之间;逐条 details 默认收起) */
.hints {
  margin-top: 12px;
  padding: 8px 12px;
  border: 1px dashed var(--cq-border);
  border-radius: 8px;
}

.hints__state {
  margin: 0;
  font-size: 12px;
  color: var(--cq-muted);
}

.hints__item {
  padding: 2px 0;
  font-size: 13px;
}

.hints__summary {
  color: var(--cq-fg);
  cursor: pointer;
  user-select: none;
}

.hints__summary:hover {
  background: var(--cq-accent-soft);
}

.hints__text {
  margin: 4px 0 6px;
  color: var(--cq-fg);
  overflow-wrap: anywhere;
}
</style>
