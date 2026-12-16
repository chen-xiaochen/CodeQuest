/**
 * 2.5.0:AI 伴学生成/缓存共享模块——题面页入口(就地后台生成)与 AI 页共用
 * 同一份 localStorage 缓存与生成通道,生成逻辑单一出口。
 */
import { TOPIC_AI_IMPORT_TEST_CASES, cqBridge } from '../../bridge/cq-bridge'
import { generateAiLayers, type AiLayer, type AiLayersResult } from '../../lib/api'

export type { AiLayer }

/** 缓存值形态(2.3.0:layers + testCases 整份缓存;恢复只消费 layers,不重导入)。 */
export interface LayersCache {
  layers: AiLayer[]
  testCases?: Array<{ input: string; expected: string }>
}

export function layersCacheKey(platform: string, remoteId: string): string {
  return `cq-ai-tutor-layers:${platform}:${remoteId}`
}

export function unlockedCacheKey(platform: string, remoteId: string): string {
  return `cq-ai-tutor-unlocked:${platform}:${remoteId}`
}

export function readJsonCache<T>(key: string): T | null {
  try {
    const raw = localStorage.getItem(key)
    return raw ? (JSON.parse(raw) as T) : null
  } catch {
    return null // 损坏缓存视同未缓存
  }
}

export function writeCache(key: string, value: unknown): void {
  try {
    localStorage.setItem(key, JSON.stringify(value))
  } catch {
    // localStorage 不可用:仅本次会话可续看
  }
}

/** 清缓存(重新生成用):layers 与解锁进度一并清除。 */
export function clearCache(platform: string, remoteId: string): void {
  try {
    localStorage.removeItem(layersCacheKey(platform, remoteId))
    localStorage.removeItem(unlockedCacheKey(platform, remoteId))
  } catch {
    // 同 readJsonCache
  }
}

/** 读缓存恢复;unlocked 为 null = 解锁进度缓存缺失(与「存在但空数组」区分)。 */
export function loadFromCache(platform: string, remoteId: string): { layers: AiLayer[] | null; unlocked: number[] | null } {
  return {
    layers: readJsonCache<LayersCache>(layersCacheKey(platform, remoteId))?.layers ?? null,
    unlocked: readJsonCache<number[]>(unlockedCacheKey(platform, remoteId)),
  }
}

/** 单次生成全部层级并整份缓存;含特殊用例则自动发导入桥。 */
export async function generateAndCache(platform: string, remoteId: string): Promise<AiLayersResult> {
  const result = await generateAiLayers(platform, remoteId)
  writeCache(layersCacheKey(platform, remoteId), { layers: result.layers, testCases: result.testCases ?? [] })
  const cases = result.testCases ?? []
  if (cases.length > 0) {
    cqBridge().send(TOPIC_AI_IMPORT_TEST_CASES, { platform, remoteId, cases })
  }
  return result
}
