<script setup lang="ts">
/**
 * 题库页:平台列表 + 筛选 + 分页;点击行经桥 nav:openProblem 打开题面工具窗口。
 * WP78(方案 A)首屏重排:工具栏行(平台下拉+关键字+账号弹层)+ 筛选行
 * (FilterBar 组件)两行制;账号区/评分设置/知识点/公司+期间收进 CqPopover
 * 弹层;「隐藏已解决」checkbox 删除,语义由状态第 5 档 NOT_AC 承接
 * (TRIED+UNSOLVED 都保留);排序循环钮改正式下拉(题号/难度带 sortBy 重拉,
 * 评分档本地,题单/公司模式禁用不可用档);三条 filter-note 合并一条动态文案。
 * 历史行为链:WP20 真实数据/WP37 状态徽标与本地过滤/WP42 公司题单+期间/
 * WP57 题单互斥/WP49 账号区显式登录退出+静默恢复+子视图切换/WP63 评分呈现
 * (五档着色/区间/刷新评分)/WP64 复习子视图/WP69 每日一题横幅/WP70 排序五态/
 * WP77 门控翻转(可见=anonymousBrowse,与登录态无关,默认显式力扣中国)。
 * 2026-10 WP78:auth 桥/静默恢复/竞赛分/刷新评分逻辑全部不变,仅收纳进弹层。
 */
import { computed, onMounted, onUnmounted, ref } from 'vue'
import AppShell from '../../components/AppShell.vue'
import OnboardingStrip from '../../components/OnboardingStrip.vue'
import SearchPanel from '../search/SearchPanel.vue'
import ReviewPanel from './ReviewPanel.vue'
import AccountMenu from './AccountMenu.vue'
import DailyQuestionBanner from './DailyQuestionBanner.vue'
import FilterBar, { isServerSort, type SortMode } from './FilterBar.vue'
import ProblemList from './ProblemList.vue'
import RatingSettings from './RatingSettings.vue'
import {
  TOPIC_AUTH_LOGIN,
  TOPIC_AUTH_LOGIN_RESULT,
  TOPIC_AUTH_LOGOUT,
  TOPIC_AUTH_LOGOUT_RESULT,
  TOPIC_NAV_OPEN_PROBLEM,
  cqBridge,
} from '../../bridge/cq-bridge'
import {
  describeError,
  ApiError,
  clearUserContestCache,
  fetchAuthStatus,
  fetchCompanies,
  fetchFavorites,
  fetchPlatforms,
  fetchProblems,
  fetchReviewToday,
  fetchUserContest,
  refreshAuthStatus as requestAuthRefresh,
  refreshRating,
  type AuthStatusItem,
  type CompanySummary,
  type FavoritesResult,
  type PlatformSummary,
  type ProblemListItem,
  type UserContestResult,
} from '../../lib/api'
import {
  filterByRating,
  sortByRating,
  type RatingColorMode,
  type RatingSortOrder,
} from '../../lib/lcRatingColor'
import {
  filterByStatus,
  type ProblemStatusFields,
  type ProblemStatusFilter,
} from '../../lib/problemStatus'
import { filterAnonymousPlatforms, isLeetCodeFamily, pickDefaultPlatform } from './platformGate'

const PAGE_SIZE = 50
/** WP42:面试期间默认 30 天(旧 UI 默认值;选项清单在 FilterBar)。 */
const DEFAULT_PERIOD = 'thirty-days'

const bridge = cqBridge()

const platforms = ref<PlatformSummary[]>([])
const platform = ref('')
const keyword = ref('')
const difficulty = ref('')
/** WP37/WP78:状态下拉(本地过滤;'' = 全部;含 NOT_AC 非 AC 档)。 */
const statusFilter = ref<ProblemStatusFilter>('')
/** WP42:公司下拉('' = 全部题库);仅 CompanyQueryCapable 平台有选项。 */
const companies = ref<CompanySummary[]>([])
const company = ref('')
/** WP42:面试期间(仅公司模式生效)。 */
const period = ref<string>(DEFAULT_PERIOD)
/** WP57:题单下拉('' = 全部题库);null = 平台无该能力(/api/favorites 404/失败),不渲染。 */
const favorites = ref<FavoritesResult | null>(null)
/** WP57:选中题单 slug(与公司下拉互斥)。 */
const favorite = ref('')
const items = ref<(ProblemListItem & ProblemStatusFields)[]>([])
const offset = ref(0)
const hasMore = ref(false)
const loading = ref(false)
const error = ref('')
/** 后端错误码;auth-expired 时错误态附登录入口(1.0.x,如 leetcode.com 列表 401)。 */
const errorCode = ref('')

/**
 * 1.6.0:知识点多选筛选(slug 值,仅力扣系平台渲染)——普通/公司/题单三模式
 * 后端均按 slug 过滤(CN filters.tags / COM topicFilter.topicSlugs / 学习计划内存过滤)。
 */
const selectedTags = ref<string[]>([])

/** 力扣双站点(知识点弹层仅对 leetcode/leetcodecn 平台渲染)。 */
const isLeetCode = computed(() => isLeetCodeFamily(platform.value))

/** 点击每日一题横幅开题面(remoteId = titleSlug,与题库行同源同款桥调用)。 */
function openDailyQuestion(titleSlug: string): void {
  bridge.send(TOPIC_NAV_OPEN_PROBLEM, { platformId: 'leetcodecn', remoteId: titleSlug })
}

// ---------------------------------------------------------------------
// WP63:评分呈现(状态由 RatingSettings 同步、区间过滤、排序、用户竞赛分、在线刷新)
// ---------------------------------------------------------------------

/** 评分列显隐与着色模式快照(localStorage 读写收口在 RatingSettings,挂载及切换经 emit 同步)。 */
const showRatingColumn = ref(true)
const ratingColorMode = ref<RatingColorMode>('diff')

/** 评分区间输入('' = 不限;type=number 时 v-model 自动转数,故并收 number)。 */
const ratingMin = ref<string | number>('')
const ratingMax = ref<string | number>('')
/** 排序档位(WP78 下拉五档;题号/难度 = 服务端排序,评分 = 本地)。 */
const sortMode = ref<SortMode>('')
/** 服务端排序仅普通模式有效(题单/公司模式协议不支持)。 */
const serverSortAvailable = computed(() => favorite.value === '' && company.value === '')

const ratingBounds = computed(() => {
  const parse = (raw: string | number): number | null => {
    if (raw === '') return null
    const value = Number(raw)
    return Number.isFinite(value) ? value : null
  }
  return { min: parse(ratingMin.value), max: parse(ratingMax.value) }
})

const ratingRangeActive = computed(
  () => ratingBounds.value.min !== null || ratingBounds.value.max !== null,
)

/**
 * WP78:排序下拉切档——换出/换入服务端档(题号/难度)都需 reload 重拉
 * (参数变,分页归零),评分档间切换纯本地不发请求;旧档位由 FilterBar
 * 回传(显式 setter 消除 v-model 与 @change 的监听顺序依赖)。
 */
function handleSortChange(previous: SortMode, next: SortMode): void {
  if (isServerSort(previous) || isServerSort(next)) reload()
}

/** 评分本地排序档(sortByRating 入参形态;默认/题号/难度 → '')。 */
const ratingSortOrder = computed<RatingSortOrder>(() =>
  sortMode.value === 'rating-asc' || sortMode.value === 'rating-desc' ? sortMode.value : '',
)

/** 用户竞赛分(着色基准;LC 系平台拉取,失败/双 null 静默降级绝对分档)。 */
const userContest = ref<UserContestResult | null>(null)
const ratingRefreshing = ref(false)
const ratingNotice = ref('')
const ratingNoticeKind = ref<'ok' | 'error'>('ok')
let ratingToastTimer: ReturnType<typeof setTimeout> | null = null

/** toast 语义:短暂提示后自动消失(同键新提示覆盖旧计时)。 */
function showRatingNotice(kind: 'ok' | 'error', text: string): void {
  ratingNoticeKind.value = kind
  ratingNotice.value = text
  if (ratingToastTimer !== null) clearTimeout(ratingToastTimer)
  ratingToastTimer = setTimeout(() => {
    ratingNotice.value = ''
    ratingToastTimer = null
  }, 4000)
}

async function loadUserContest(): Promise<void> {
  if (!isLeetCode.value) {
    userContest.value = null
    return
  }
  try {
    userContest.value = await fetchUserContest(platform.value)
  } catch {
    userContest.value = null
  }
}

/** 在线刷新评分:成功 toast + 清缓存重拉竞赛分 + 重拉列表;失败 toast 错误;进行中防重入。 */
async function handleRefreshRating(): Promise<void> {
  if (ratingRefreshing.value) return
  ratingRefreshing.value = true
  try {
    const result = await refreshRating()
    showRatingNotice('ok', `评分已刷新,共 ${result.count} 条`)
    clearUserContestCache()
    await loadUserContest()
    reload()
  } catch (cause) {
    showRatingNotice('error', `刷新评分失败:${describeError(cause)}`)
  } finally {
    ratingRefreshing.value = false
  }
}

/** WP37/WP63/WP78:本地过滤+排序后的可见行(状态(含 NOT_AC)→ 评分区间 → 评分排序;仅已加载项)。 */
const visibleItems = computed(() =>
  sortByRating(
    filterByRating(
      filterByStatus(items.value, statusFilter.value),
      ratingBounds.value.min,
      ratingBounds.value.max,
    ),
    ratingSortOrder.value,
  ),
)

/** WP78:任一本地筛选激活(状态含 NOT_AC/评分区间)——filter-note 与分页计数共用。 */
const localFilterActive = computed(
  () => statusFilter.value !== '' || ratingRangeActive.value,
)

/**
 * WP78:三条 filter-note 合并一条动态文案——本地过滤范围(仅已加载条目)、
 * 公司/题单模式下关键字被平台忽略;按激活项拼装,无激活不渲染。
 */
const filterNotes = computed(() => {
  const parts: string[] = []
  if (localFilterActive.value) {
    parts.push('状态/评分筛选仅作用于已加载条目——加载更多可扩大范围')
  }
  if (favorite.value !== '' && keyword.value.trim() !== '') {
    parts.push('题单模式下关键字被忽略(平台限制)')
  }
  if (company.value !== '' && keyword.value.trim() !== '') {
    parts.push('公司题单模式下关键字被忽略(平台限制)')
  }
  return parts
})

/** 浏览链路登录请求进行中(结果回推前置灰按钮,防重复弹窗)。 */
const loginPending = ref(false)

// ---------------------------------------------------------------------
// WP49/WP78:账号弹层(全部平台常驻 + 显式登录/退出按钮)与平台门控
// ---------------------------------------------------------------------

const authItems = ref<AuthStatusItem[]>([])

/** 账号区进行中的平台 id(登录或登出;期间全部按钮置灰防重复触发)。 */
const authPending = ref('')

/** 账号区行:platforms(全量,常驻)⋈ authItems(登录态;缺失按未登录)。 */
const accountRows = computed(() =>
  platforms.value.map((entry) => {
    const auth = authItems.value.find((item) => item.platform === entry.id)
    return {
      id: entry.id,
      displayName: entry.displayName,
      loggedIn: auth?.loggedIn ?? false,
      userId: auth?.userId ?? null,
    }
  }),
)

/** 平台下拉选项登录徽标(✓ 已登录;WP78 工具栏行)。 */
function platformLoggedIn(id: string): boolean {
  return authItems.value.some((item) => item.platform === id && item.loggedIn)
}

/**
 * 平台下拉可见项(WP77 门控翻转,纯函数可单测):题目列表+题面两层均
 * 匿名可取(anonymousBrowse===true)的平台,与登录态无关。
 */
const visiblePlatforms = computed(() => filterAnonymousPlatforms(platforms.value))

/** 显式登录/退出按钮(WP49 替代点击整行切换):发既有 TOPIC_AUTH_LOGIN/LOGOUT。 */
function handleAuthAction(row: { id: string; loggedIn: boolean }): void {
  if (authPending.value) return
  authPending.value = row.id
  bridge.send(row.loggedIn ? TOPIC_AUTH_LOGOUT : TOPIC_AUTH_LOGIN, { platform: row.id })
}

/**
 * 平台清单刷新后重校验选择(WP77:可见集与登录态无关,仅随能力清单变化):
 * 当前平台仍可见则不动;否则切到默认项(力扣中国优先/第一项)并刷新公司与列表。
 */
function revalidatePlatformSelection(): void {
  const visible = visiblePlatforms.value
  if (visible.length === 0) {
    if (platform.value === '') return
    platform.value = ''
    company.value = ''
    period.value = DEFAULT_PERIOD
    companies.value = []
    favorites.value = null
    favorite.value = ''
    reload()
    return
  }
  if (visible.some((entry) => entry.id === platform.value)) return
  platform.value = pickDefaultPlatform(visible)
  void handlePlatformChange()
}

/** 重拉平台清单 + 登录快照(登录/登出结果事件后)。 */
async function reloadAuthAndPlatforms(): Promise<void> {
  const [platformsResult, authResult] = await Promise.allSettled([
    fetchPlatforms(),
    fetchAuthStatus(),
  ])
  if (platformsResult.status === 'fulfilled') platforms.value = platformsResult.value
  if (authResult.status === 'fulfilled') authItems.value = authResult.value
  revalidatePlatformSelection()
}

/** WP48:静默恢复重启前登录态(POST /api/auth/refresh,不弹窗),成功后刷新账号区。 */
async function silentRestore(): Promise<void> {
  try {
    authItems.value = await requestAuthRefresh()
    revalidatePlatformSelection()
  } catch {
    // 静默恢复失败(网络/端点未装配)保持 GET status 快照,不打扰用户
  }
}

/** 登出结果:回执平台清进行中标记并重拉两接口(竞赛分缓存随登录态失效)。 */
function handleLogoutResult(payload: unknown): void {
  const result = payload as { platform?: string }
  if (!result || result.platform !== authPending.value) return
  authPending.value = ''
  void reloadAuthAndPlatforms()
  clearUserContestCache()
  void loadUserContest()
}

/** 浏览链路登录入口(1.0.x):Kotlin 弹平台登录对话框,结果经 auth:login-result 回推。 */
function requestLogin(): void {
  if (loginPending.value || !platform.value) return
  loginPending.value = true
  bridge.send(TOPIC_AUTH_LOGIN, { platform: platform.value })
}

/** 登录结果:重拉两接口 + 当前平台重载列表(登录态已注入 cookie,竞赛分重拉)。 */
function handleLoginResult(payload: unknown): void {
  const result = payload as { ok?: boolean; platform?: string }
  if (!result) return
  if (result.platform === authPending.value) {
    authPending.value = ''
  }
  void reloadAuthAndPlatforms()
  clearUserContestCache()
  void loadUserContest()
  if (result.platform !== platform.value) return
  loginPending.value = false
  if (result.ok) {
    reload()
  }
}

// ---------------------------------------------------------------------
// WP49:子视图切换(平台题库｜本地搜索;WP64 增「复习」;状态本地保持)
// ---------------------------------------------------------------------

type Subview = 'platform' | 'search' | 'review'
const subview = ref<Subview>('platform')
/** 本地搜索/复习子视图惰性挂载(首次切换才建),之后 v-show 保持组件状态。 */
const searchMounted = ref(false)
const reviewMounted = ref(false)

/** WP64:今日到期数(tab 徽标;0 不显示;面板 complete/add 后经 count-change 回同步)。 */
const reviewTodayCount = ref(0)

function switchSubview(next: Subview): void {
  subview.value = next
  if (next === 'search') searchMounted.value = true
  if (next === 'review') reviewMounted.value = true
}

/** 挂载时静默拉一次今日到期数供徽标(失败按 0,不门控页面)。 */
async function loadReviewBadgeCount(): Promise<void> {
  try {
    reviewTodayCount.value = (await fetchReviewToday()).today.length
  } catch {
    reviewTodayCount.value = 0
  }
}

/**
 * WP78:工具栏平台切换——显式 setter(不与 v-model 混用 @change,消除
 * 监听器挂接顺序对读到新旧值的影响;同 FilterBar 教训)。
 */
function onPlatformSelect(event: Event): void {
  platform.value = (event.target as HTMLSelectElement).value
  void handlePlatformChange()
}

async function loadPage(append: boolean): Promise<void> {
  if (!platform.value) return
  // 请求代次守卫:响应回来时已发出更新的请求(切平台/改筛选)则丢弃
  const seq = ++listSeq
  loading.value = true
  error.value = ''
  errorCode.value = ''
  try {
    const result = await fetchProblems({
      platform: platform.value,
      keyword: keyword.value,
      difficulty: difficulty.value || undefined,
      tags: isLeetCode.value && selectedTags.value.length > 0 ? selectedTags.value : undefined,
      favorite: favorite.value || undefined,
      company: favorite.value === '' ? company.value || undefined : undefined,
      period: favorite.value === '' && company.value !== '' ? period.value : undefined,
      // WP70:服务端排序仅普通模式发送(题单/公司模式协议忽略,不发免歧义)
      sortBy:
        favorite.value === '' && company.value === '' && isServerSort(sortMode.value)
          ? sortMode.value
          : undefined,
      limit: PAGE_SIZE,
      offset: offset.value,
    })
    if (seq !== listSeq) return
    items.value = append ? [...items.value, ...result.items] : result.items
    hasMore.value = result.hasMore
    offset.value += result.items.length
  } catch (cause) {
    if (seq !== listSeq) return
    error.value = describeError(cause)
    errorCode.value = cause instanceof ApiError ? cause.code : ''
  } finally {
    if (seq === listSeq) loading.value = false
  }
}

/** 列表请求代次(每次 loadPage 自增;迟到响应据此丢弃)。 */
let listSeq = 0

/**
 * WP42:按平台拉公司标签(能力探测式渲染)——/api/companies 404(平台无该能力)
 * 或失败时清空并隐藏下拉,不报错(公司下拉是附属能力,非关键路径)。
 */
async function refreshCompanies(): Promise<void> {
  if (!platform.value) {
    companies.value = []
    return
  }
  try {
    companies.value = await fetchCompanies(platform.value)
  } catch {
    companies.value = []
  }
}

/**
 * WP57:按平台拉题单清单(能力探测式渲染)——/api/favorites 404(力扣系以外)
 * 或失败时置 null 隐藏下拉,静默降级不打扰(同公司下拉,附属能力非关键路径);
 * 我的题单组后端已降级为空数组(未登录/拉取失败),前端空组不渲染 optgroup。
 */
async function refreshFavorites(): Promise<void> {
  if (!platform.value) {
    favorites.value = null
    return
  }
  try {
    favorites.value = await fetchFavorites(platform.value)
  } catch {
    favorites.value = null
  }
}

/** 平台切换:公司/题单选择与期间归位(两组集合随平台变),再刷新清单与列表
 * (WP63:竞赛分缓存按平台 key 失效,切换即重拉;状态/评分本地筛选随平台保留;
 * WP70:排序档重置默认——服务端排序仅普通模式有效)。 */
async function handlePlatformChange(): Promise<void> {
  company.value = ''
  period.value = DEFAULT_PERIOD
  favorite.value = ''
  selectedTags.value = []
  sortMode.value = ''
  await Promise.all([refreshCompanies(), refreshFavorites()])
  void loadUserContest()
  reload()
}

/** WP57:选题单 → 清公司与期间(互斥),favorite 优先于 company;WP70:排序档重置默认。 */
function handleFavoriteChange(): void {
  company.value = ''
  period.value = DEFAULT_PERIOD
  sortMode.value = ''
  reload()
}

/** WP57:选公司 → 清题单(互斥双向);WP70:排序档重置默认。 */
function handleCompanyChange(): void {
  favorite.value = ''
  sortMode.value = ''
  reload()
}

function reload(): void {
  items.value = []
  offset.value = 0
  hasMore.value = false
  void loadPage(false)
}

function resetFilters(): void {
  keyword.value = ''
  difficulty.value = ''
  statusFilter.value = ''
  company.value = ''
  favorite.value = ''
  selectedTags.value = []
  ratingMin.value = ''
  ratingMax.value = ''
  sortMode.value = ''
  reload()
}

function openProblem(item: ProblemListItem): void {
  bridge.send(TOPIC_NAV_OPEN_PROBLEM, {
    platformId: platform.value,
    remoteId: item.remoteId,
  })
}

let detachLoginResult: (() => void) | null = null
let detachLogoutResult: (() => void) | null = null

onMounted(async () => {
  detachLoginResult = bridge.on(TOPIC_AUTH_LOGIN_RESULT, handleLoginResult)
  detachLogoutResult = bridge.on(TOPIC_AUTH_LOGOUT_RESULT, handleLogoutResult)

  // WP49/WP77 加载时序:先 GET status + 平台清单(瞬时渲染账号区与下拉)——
  // status 失败仅账号区按未登录展示(门控与登录态无关);平台清单失败进错误态
  const [platformsResult, authResult] = await Promise.allSettled([
    fetchPlatforms(),
    fetchAuthStatus(),
  ])
  if (platformsResult.status === 'fulfilled') platforms.value = platformsResult.value
  else error.value = describeError(platformsResult.reason)
  if (authResult.status === 'fulfilled') authItems.value = authResult.value
  if (visiblePlatforms.value.length > 0) {
    platform.value = pickDefaultPlatform(visiblePlatforms.value)
    await Promise.all([refreshCompanies(), refreshFavorites()])
    void loadUserContest()
    reload()
  }

  // 异步静默恢复(POST /api/auth/refresh):不阻塞首屏,结果刷新账号区与门控
  void silentRestore()

  // WP64:复习徽标计数(静默,失败按 0)
  void loadReviewBadgeCount()
})

onUnmounted(() => {
  detachLoginResult?.()
  detachLogoutResult?.()
  detachLoginResult = null
  detachLogoutResult = null
  if (ratingToastTimer !== null) {
    clearTimeout(ratingToastTimer)
    ratingToastTimer = null
  }
})
</script>

<template>
  <AppShell title="题库" subtitle="按平台浏览与筛选题目;浏览免登录,本地数据可在「本地搜索」跨平台检索。">
    <!-- WP78:新用户引导条(cq-problems-onboarded 记忆,关闭不再显) -->
    <OnboardingStrip />

    <!-- WP63:刷新评分 toast(成功/失败短暂提示;由账号弹层内「刷新评分」触发) -->
    <p
      v-if="ratingNotice"
      class="rating-toast"
      :class="`rating-toast--${ratingNoticeKind}`"
      role="status"
    >
      {{ ratingNotice }}
    </p>

    <!-- WP49:子视图切换(平台题库｜本地搜索,互斥显示、状态本地保持) -->
    <div class="subviews" role="tablist" aria-label="子视图切换">
      <button
        type="button"
        class="subviews__tab"
        :class="{ 'subviews__tab--on': subview === 'platform' }"
        role="tab"
        :aria-selected="subview === 'platform'"
        @click="switchSubview('platform')"
      >
        平台题库
      </button>
      <button
        type="button"
        class="subviews__tab"
        :class="{ 'subviews__tab--on': subview === 'search' }"
        role="tab"
        :aria-selected="subview === 'search'"
        @click="switchSubview('search')"
      >
        本地搜索
      </button>
      <!-- WP64:复习子视图入口(徽标 = 今日到期数,0 不显示) -->
      <button
        type="button"
        class="subviews__tab"
        :class="{ 'subviews__tab--on': subview === 'review' }"
        role="tab"
        :aria-selected="subview === 'review'"
        @click="switchSubview('review')"
      >
        复习
        <span v-if="reviewTodayCount > 0" class="subviews__badge">{{ reviewTodayCount }}</span>
      </button>
    </div>

    <!-- 平台题库子视图 -->
    <div v-show="subview === 'platform'" class="platform-view">
      <!-- WP78 工具栏行:平台下拉(选项带登录徽标)+ 关键字搜索(grow)+ 账号弹层 -->
      <form class="toolbar" @submit.prevent="reload">
        <label class="toolbar__field">
          <span>平台</span>
          <select :value="platform" @change="onPlatformSelect">
            <option v-for="entry in visiblePlatforms" :key="entry.id" :value="entry.id">
              {{ entry.displayName }}{{ platformLoggedIn(entry.id) ? ' ✓' : '' }}
            </option>
          </select>
        </label>
        <label class="toolbar__field toolbar__field--grow">
          <span>关键字</span>
          <input
            v-model="keyword"
            type="search"
            placeholder="按题号或标题搜索…"
          />
        </label>
        <div class="toolbar__actions">
          <button type="submit" :disabled="loading || !platform">搜索</button>
          <button type="button" :disabled="loading" @click="resetFilters">重置</button>
        </div>
        <!-- WP78:账号区收纳为弹层(6 平台行+竞赛分徽标+刷新评分;桥逻辑不变) -->
        <AccountMenu
          v-if="accountRows.length > 0"
          class="toolbar__account"
          :rows="accountRows"
          :auth-pending="authPending"
          :current-platform="platform"
          :user-rating="userContest?.rating ?? null"
          :rating-refreshing="ratingRefreshing"
          @auth-action="handleAuthAction"
          @refresh-rating="handleRefreshRating"
        />
      </form>

      <!-- WP78 筛选行:状态/难度/题单下拉 + 知识点/高级筛选/评分设置弹层 + 排序下拉 -->
      <FilterBar
        v-model:status-filter="statusFilter"
        v-model:difficulty="difficulty"
        v-model:favorite="favorite"
        v-model:company="company"
        v-model:period="period"
        v-model:selected-tags="selectedTags"
        v-model:sort-mode="sortMode"
        :favorites="favorites"
        :companies="companies"
        :is-leet-code="isLeetCode"
        :server-sort-available="serverSortAvailable"
        @change-difficulty="reload"
        @change-favorite="handleFavoriteChange"
        @change-company="handleCompanyChange"
        @change-period="reload"
        @change-tags="reload"
        @change-sort="handleSortChange"
      >
        <RatingSettings
          :rating-min="ratingMin"
          :rating-max="ratingMax"
          @change-show-column="showRatingColumn = $event"
          @change-color-mode="ratingColorMode = $event"
          @change-rating-min="ratingMin = $event"
          @change-rating-max="ratingMax = $event"
        />
      </FilterBar>

      <!-- WP69:力扣 CN 今日题目横幅(非 CN/拉取失败/全 null 静默不渲染;点击开题面) -->
      <DailyQuestionBanner
        :platform="platform"
        :active="subview === 'platform'"
        @open="openDailyQuestion"
      />

      <!-- WP78:三条 filter-note 合并一条动态文案(本地过滤范围/公司题单模式关键字忽略/题单模式关键字忽略) -->
      <p v-if="filterNotes.length > 0" class="filter-note">
        {{ filterNotes.join(';') }}
      </p>

      <p v-if="error" class="state state--error" role="alert">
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
      </p>
      <p v-else-if="loading && items.length === 0" class="state">正在加载题目…</p>
      <p v-else-if="!loading && visibleItems.length === 0 && localFilterActive" class="state">
        没有已加载条目匹配状态筛选,请加载更多或清除筛选。
      </p>
      <!-- 1.6.0:题单模式空态可辨识(会员计划未订阅/计划已下线),区别于普通筛选无匹配 -->
      <p
        v-else-if="!loading && items.length === 0 && favorite !== '' && difficulty === '' && selectedTags.length === 0"
        class="state"
      >
        该题单在当前站点暂无可见题目——会员计划订阅后可用,或计划已下线。
      </p>
      <p v-else-if="!loading && items.length === 0" class="state">没有匹配的题目,请调整筛选后重试。</p>

      <ProblemList
        :items="visibleItems"
        :show-rating-column="showRatingColumn"
        :rating-color-mode="ratingColorMode"
        :user-rating="userContest?.rating ?? null"
        @open="openProblem"
      />

      <div v-if="items.length > 0" class="pager">
        <span class="pager__count">
          已加载
          {{ !localFilterActive ? items.length : `${visibleItems.length}/${items.length}` }}
          条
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

    <!-- 本地搜索子视图(WP49 复用 SearchPanel;/search/ 独立路由同款) -->
    <SearchPanel v-if="searchMounted" v-show="subview === 'search'" />

    <!-- 复习子视图(WP64;count-change 同步 tab 徽标) -->
    <ReviewPanel
      v-if="reviewMounted"
      v-show="subview === 'review'"
      @count-change="reviewTodayCount = $event"
    />
  </AppShell>
</template>

<style scoped>
/* WP78 工具栏行(第一行):平台下拉 + 关键字(grow) + 搜索/重置 + 账号弹层(靠右) */
.toolbar {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  align-items: flex-end;
  padding: 10px;
  margin-bottom: 8px;
  border: 1px solid var(--cq-border);
  border-radius: 8px;
  background: var(--cq-panel);
}

.toolbar__field {
  display: flex;
  flex-direction: column;
  gap: 4px;
  font-size: 12px;
  color: var(--cq-muted);
}

.toolbar__field--grow {
  flex: 1;
  min-width: 180px;
}

.toolbar select,
.toolbar input {
  padding: 4px 8px;
  border: 1px solid var(--cq-border);
  border-radius: 6px;
  background: var(--cq-panel-raised);
  color: var(--cq-fg);
  font-size: 13px;
}

.toolbar__actions {
  display: flex;
  gap: 6px;
}

.toolbar__actions button {
  padding: 5px 14px;
  border: 1px solid var(--cq-border);
  border-radius: 6px;
  background: var(--cq-panel-raised);
  color: var(--cq-fg);
  cursor: pointer;
}

.toolbar__actions button[type='submit'] {
  background: var(--cq-accent);
  border-color: var(--cq-accent);
  color: var(--cq-accent-fg);
}

.toolbar__actions button:disabled {
  opacity: 0.6;
  cursor: default;
}

/* 账号弹层按钮(组件根)靠工具栏行右侧 */
.toolbar__account {
  margin-left: auto;
}

/* WP63:刷新评分 toast(成功/失败短暂提示,4s 自动消失) */
.rating-toast {
  margin: 0 0 10px;
  padding: 6px 12px;
  border: 1px solid var(--cq-border);
  border-radius: 8px;
  background: var(--cq-panel);
  font-size: 12px;
  color: var(--cq-fg);
}

.rating-toast--ok {
  border-color: var(--cq-success);
  color: var(--cq-success);
}

.rating-toast--error {
  border-color: var(--cq-danger);
  color: var(--cq-danger);
}

/* WP49:子视图切换 tabs */
.subviews {
  display: flex;
  gap: 4px;
  margin-bottom: 10px;
  border-bottom: 1px solid var(--cq-border);
}

.subviews__tab {
  padding: 4px 14px;
  border: 1px solid transparent;
  border-bottom: none;
  border-radius: 6px 6px 0 0;
  background: transparent;
  color: var(--cq-muted);
  font-size: 13px;
  cursor: pointer;
}

.subviews__tab--on {
  border-color: var(--cq-border);
  background: var(--cq-panel-raised);
  color: var(--cq-accent);
  font-weight: 600;
}

.subviews__tab:not(.subviews__tab--on):hover {
  color: var(--cq-fg);
}

/* WP64:复习 tab 今日到期徽标 */
.subviews__badge {
  margin-left: 6px;
  padding: 0 8px;
  border-radius: 999px;
  background: var(--cq-accent-soft);
  color: var(--cq-accent);
  font-weight: 600;
  font-size: 11px;
}

/* 1.0.x:浏览链路登录入口(auth-expired 错误态) */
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

/* WP37/WP78:本地过滤范围说明(筛选激活时;三条合并为一条动态文案) */
.filter-note {
  margin: 8px 0 0;
  font-size: 12px;
  color: var(--cq-muted);
}
</style>
