<script setup lang="ts">
/**
 * 落地页(/index.html,ResourceHttpServer 的默认入口;WP50 中文化):
 * 列出八页面入口,并提供两个沙箱验收探针——
 * - /api/health 探活(ResourceHttpServer REST 端点)
 * - 桥 echo 自测(IDE 内真实往返;纯浏览器走 mock 回环;5s 无回复兜底提示)
 * API 术语(GET /api/health、bridge:echo 等)保留原文。
 * WP8(2.5.0):补全 8 页入口(测试用例/AI 伴学);套 AppShell 基线;
 * echo 探测 5s 超时兜底「未收到回复」;入口卡片带 CqIcon 导航箭头。
 * AI 伴学直达形态需带 problem query(题面页发起后跳转),此处不带参列出仅作入口说明。
 */
import { onUnmounted, ref } from 'vue'
import AppShell from '../components/AppShell.vue'
import CqIcon from '../components/CqIcon.vue'
import { TOPIC_ECHO, TOPIC_ECHO_REPLY, cqBridge } from '../bridge/cq-bridge'

const PAGES = [
  { href: '/problems/', label: '题库', desc: '按平台浏览与筛选题目(平台/关键字/难度)' },
  { href: '/contest/', label: '竞赛', desc: 'CodeForces 竞赛列表与开始提醒' },
  { href: '/stats/', label: '统计', desc: '提交热力图与趋势' },
  { href: '/search/', label: '本地搜索', desc: '跨题目全文检索(FTS)' },
  { href: '/problem-view/', label: '题面', desc: '题目描述渲染(编辑器侧)' },
  { href: '/submissions/', label: '提交记录', desc: '提交结果与历史(编辑器侧)' },
  { href: '/testcases/', label: '测试用例', desc: '管理与运行测试用例(编辑器侧)' },
  { href: '/ai-tutor/', label: 'AI 伴学', desc: '分层提示伴学(编辑器侧;从题面页发起后在此查看)' },
]

const bridge = cqBridge()
const echoState = ref<'idle' | 'waiting' | 'ok' | 'timeout'>('idle')
const echoDetail = ref('')
const health = ref('未探测')

let echoTimer: ReturnType<typeof setTimeout> | null = null

const offReply = bridge.on(TOPIC_ECHO_REPLY, (payload) => {
  if (echoTimer !== null) {
    clearTimeout(echoTimer)
    echoTimer = null
  }
  echoState.value = 'ok'
  echoDetail.value = JSON.stringify(payload)
})

onUnmounted(() => {
  offReply()
  if (echoTimer !== null) {
    clearTimeout(echoTimer)
    echoTimer = null
  }
})

function runEchoTest(): void {
  echoState.value = 'waiting'
  echoDetail.value = ''
  bridge.send(TOPIC_ECHO, { hello: 'cq' })
  // 5s 未收到回复:兜底提示(不再永久停在「等待」)
  if (echoTimer !== null) clearTimeout(echoTimer)
  echoTimer = setTimeout(() => {
    if (echoState.value === 'waiting') echoState.value = 'timeout'
    echoTimer = null
  }, 5000)
}

async function probeHealth(): Promise<void> {
  try {
    const response = await fetch('/api/health')
    health.value = `${response.status} ${await response.text()}`
  } catch (error) {
    health.value = `失败: ${String(error)}`
  }
}
</script>

<template>
  <AppShell title="OJ Hub" subtitle="八页面入口 · 主题自适应 · highlight.js + KaTeX(本地)">
    <ul class="landing__pages">
      <li v-for="page in PAGES" :key="page.href">
        <a :href="page.href" class="landing__link">
          <CqIcon name="arrowRight" :size="10" />
          {{ page.label }}
        </a>
        <span class="landing__desc">{{ page.desc }}</span>
      </li>
    </ul>

    <section class="landing__probes">
      <div>
        <button type="button" @click="probeHealth">GET /api/health 探活</button>
        <span class="landing__result">{{ health }}</span>
      </div>
      <div>
        <button type="button" @click="runEchoTest">桥自测(bridge:echo)</button>
        <span class="landing__result" :data-ok="echoState === 'ok'">
          <template v-if="echoState === 'idle'">未运行</template>
          <template v-else-if="echoState === 'waiting'">等待 bridge:echo:reply 回复…</template>
          <template v-else-if="echoState === 'timeout'">未收到回复(5 秒超时)</template>
          <template v-else>回复 {{ echoDetail }}</template>
        </span>
        <span class="landing__mode">
          {{ bridge.isRealBridge() ? '真实桥' : '模拟回环' }}
        </span>
      </div>
    </section>
  </AppShell>
</template>

<style scoped>
.landing__pages {
  list-style: none;
  padding: 0;
  margin: 0 0 24px;
  display: grid;
  gap: 8px;
}

.landing__pages li {
  display: flex;
  gap: 12px;
  align-items: baseline;
  padding: 10px 12px;
  border: 1px solid var(--cq-border);
  border-radius: 8px;
  background: var(--cq-panel);
}

.landing__link {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  flex: none;
  font-weight: 600;
}

.landing__desc {
  color: var(--cq-muted);
  font-size: 12px;
}

.landing__probes {
  display: grid;
  gap: 10px;
}

.landing__probes button {
  border: 1px solid var(--cq-border);
  background: var(--cq-panel-raised);
  color: var(--cq-fg);
  border-radius: 6px;
  padding: 4px 12px;
  cursor: pointer;
  margin-right: 10px;
}

.landing__result {
  font-size: 12px;
  color: var(--cq-muted);
}

.landing__result[data-ok='true'] {
  color: var(--cq-success);
}

.landing__mode {
  margin-left: 10px;
  font-size: 12px;
  color: var(--cq-muted);
  border: 1px solid var(--cq-border);
  border-radius: 999px;
  padding: 1px 8px;
}
</style>
