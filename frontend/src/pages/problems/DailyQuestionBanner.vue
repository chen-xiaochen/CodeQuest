<script setup lang="ts">
/**
 * 力扣 CN 每日一题横幅(附属能力,非 CN 或拉取失败/全 null 静默隐藏)。
 * 随 platform 变化自动拉取,点击向父组件抛出 titleSlug 打开题面。
 */
import { computed, ref, watch } from 'vue'
import { fetchDailyQuestion, type DailyQuestion } from '../../lib/api'
import { difficultyClass } from '../../lib/difficulty'

const props = defineProps<{
  platform: string
  /** 当前是否处于平台题库子视图。 */
  active: boolean
}>()

const emit = defineEmits<{
  (e: 'open', titleSlug: string): void
}>()

const dailyQuestion = ref<DailyQuestion | null>(null)

/** 按平台拉每日一题(仅力扣 CN;404/失败/全 null 静默置 null,不报错)。 */
async function refreshDailyQuestion(currentPlatform: string): Promise<void> {
  if (currentPlatform !== 'leetcodecn') {
    dailyQuestion.value = null
    return
  }
  try {
    dailyQuestion.value = await fetchDailyQuestion('leetcodecn')
  } catch {
    dailyQuestion.value = null
  }
}

watch(
  () => props.platform,
  (next) => {
    void refreshDailyQuestion(next)
  },
  { immediate: true },
)

/** 有效数据才渲染(title/titleSlug 为开题面必需,降级态全 null 隐藏)。 */
const showDailyQuestion = computed(
  () =>
    props.active &&
    dailyQuestion.value?.title != null &&
    dailyQuestion.value.titleSlug != null,
)

function openDailyQuestion(): void {
  const slug = dailyQuestion.value?.titleSlug
  if (!slug) return
  emit('open', slug)
}
</script>

<template>
  <!-- 力扣 CN 今日题目横幅(非 CN/拉取失败/全 null 静默不渲染;点击开题面) -->
  <button
    v-if="showDailyQuestion && dailyQuestion"
    type="button"
    class="daily"
    title="打开今日题目题面"
    @click="openDailyQuestion"
  >
    <span class="daily__label">今日题目</span>
    <span class="daily__date">{{ dailyQuestion.date }}</span>
    <span class="daily__main">
      <span class="daily__id">{{ dailyQuestion.frontendQuestionId }}</span>
      <span class="daily__title">{{ dailyQuestion.title }}</span>
      <span
        v-if="dailyQuestion.difficulty"
        class="diff-badge"
        :class="difficultyClass(dailyQuestion.difficulty)"
      >{{ dailyQuestion.difficulty }}</span>
    </span>
    <span v-if="dailyQuestion.tags.length > 0" class="daily__tags">
      <span v-for="tag in dailyQuestion.tags" :key="tag.slug" class="daily__tag">
        {{ tag.name }}
      </span>
    </span>
  </button>
</template>

<style scoped>
/* 力扣 CN 今日题目横幅(常驻卡片,点击开题面;难度徽标复用 .diff-badge) */
.daily {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  width: 100%;
  text-align: left;
  margin: 0 0 10px;
  padding: 8px 12px;
  border: 1px solid var(--cq-accent);
  border-radius: 8px;
  background: var(--cq-accent-soft);
  color: var(--cq-fg);
  cursor: pointer;
}

.daily:hover {
  border-color: var(--cq-accent);
  background: var(--cq-panel-raised);
}

.daily__label {
  padding: 1px 8px;
  border-radius: 999px;
  background: var(--cq-accent);
  color: var(--cq-accent-fg);
  font-size: 11px;
  font-weight: 600;
  white-space: nowrap;
}

.daily__date {
  font-size: 11px;
  color: var(--cq-muted);
  font-family: ui-monospace, 'JetBrains Mono', Consolas, monospace;
  white-space: nowrap;
}

.daily__main {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.daily__id {
  font-size: 11px;
  color: var(--cq-muted);
  font-family: ui-monospace, 'JetBrains Mono', Consolas, monospace;
  white-space: nowrap;
}

.daily__title {
  font-size: 13px;
  font-weight: 600;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.daily__tags {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  flex-wrap: wrap;
}

.daily__tag {
  padding: 1px 8px;
  border: 1px solid var(--cq-border);
  border-radius: 999px;
  background: var(--cq-panel-raised);
  color: var(--cq-muted);
  font-size: 11px;
  white-space: nowrap;
}
</style>
