<script lang="ts">
/** 账号行(App.vue accountRows 计算结果;platforms ⋈ authItems)。 */
export interface AccountRow {
  id: string
  displayName: string
  loggedIn: boolean
  userId: string | null
}
</script>

<script setup lang="ts">
/**
 * WP78(方案 A):账号弹层——工具栏行「账号 N/6」按钮收纳原首屏平铺账号区。
 * 内容与逻辑不变(WP49/WP63):全部平台常驻行(已登录=平台名+用户名+「退出」,
 * 未登录=「登录」)+ 当前平台竞赛分徽标 + 底部「刷新评分」;桥消息与静默恢复
 * 由父组件(App.vue)承担,本组件仅渲染与转发。类名沿用 .accounts__*。
 */
import { computed } from 'vue'
import CqPopover from '../../components/CqPopover.vue'

const props = defineProps<{
  rows: AccountRow[]
  /** 进行中的平台 id 集合(登录或登出;仅对应平台按钮置灰,其余平台可操作)。 */
  authPending: Set<string>
  /** 当前选中平台(竞赛分徽标只挂在该行)。 */
  currentPlatform: string
  /** 当前平台用户竞赛分(双 null/未拉到传 null,不渲染徽标)。 */
  userRating: number | null
  /** 刷新评分进行中(防重入置灰)。 */
  ratingRefreshing: boolean
}>()

const emit = defineEmits<{
  (e: 'authAction', row: AccountRow): void
  (e: 'refreshRating'): void
}>()

/** 触发器回显:已登录数/平台总数(前置 user 图标经 CqPopover icon prop)。 */
const label = computed(
  () => `账号 ${props.rows.filter((row) => row.loggedIn).length}/${props.rows.length}`,
)

function roundedRating(): string {
  return Math.round(props.userRating ?? 0).toString()
}
</script>

<template>
  <CqPopover icon="user" :label="label" class="account-menu">
    <div class="accounts" aria-label="账号状态">
      <div
        v-for="row in rows"
        :key="row.id"
        class="accounts__item"
        :class="{ 'accounts__item--on': row.loggedIn }"
      >
        <span class="accounts__platform">{{ row.displayName }}</span>
        <span v-if="row.loggedIn && row.userId" class="accounts__user">{{ row.userId }}</span>
        <!-- 当前平台竞赛分徽标(分差着色基准;双 null 不显示) -->
        <span
          v-if="row.id === currentPlatform && userRating != null"
          class="accounts__rating"
          title="用户竞赛分(评分着色分差基准)"
        >
          竞赛分 {{ roundedRating() }}
        </span>
        <button
          type="button"
          class="accounts__action"
          :disabled="authPending.has(row.id)"
          @click="emit('authAction', row)"
        >
          {{ authPending.has(row.id) ? '处理中…' : row.loggedIn ? '退出' : '登录' }}
        </button>
      </div>
      <!-- 在线刷新评分(zerotrac 快照 + 用户竞赛分 + 重拉列表;进行中防重入) -->
      <button
        type="button"
        class="accounts__refresh"
        :disabled="ratingRefreshing"
        @click="emit('refreshRating')"
      >
        {{ ratingRefreshing ? '刷新评分中…' : '刷新评分' }}
      </button>
    </div>
  </CqPopover>
</template>

<style scoped>
/* 弹层内账号行(原首屏平铺形态改为纵向菜单;语义类名沿用) */
.accounts {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 260px;
}

.accounts__item {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 3px 8px;
  border: 1px solid var(--cq-border);
  border-radius: 999px;
  background: var(--cq-panel);
  color: var(--cq-muted);
  font-size: 12px;
}

.accounts__item--on {
  border-color: var(--cq-accent);
  background: var(--cq-panel-raised);
  color: var(--cq-accent);
}

.accounts__item--on .accounts__platform {
  font-weight: 600;
}

.accounts__platform {
  white-space: nowrap;
}

.accounts__action {
  margin-left: auto;
  padding: 1px 10px;
  border: 1px solid var(--cq-border);
  border-radius: 999px;
  background: var(--cq-panel-raised);
  color: var(--cq-fg);
  font-size: 12px;
  cursor: pointer;
}

.accounts__action:hover {
  border-color: var(--cq-accent);
}

.accounts__action:disabled {
  opacity: 0.55;
  cursor: default;
}

.accounts__user {
  font-weight: 600;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.accounts__rating {
  padding: 1px 8px;
  border-radius: 999px;
  background: var(--cq-accent-soft);
  color: var(--cq-accent);
  font-weight: 600;
  white-space: nowrap;
}

.accounts__refresh {
  margin-top: 6px;
  padding: 3px 10px;
  border: 1px solid var(--cq-border);
  border-radius: 999px;
  background: var(--cq-panel-raised);
  color: var(--cq-fg);
  font-size: 12px;
  cursor: pointer;
}

.accounts__refresh:hover:not(:disabled) {
  border-color: var(--cq-accent);
}

.accounts__refresh:disabled {
  opacity: 0.55;
  cursor: default;
}
</style>
