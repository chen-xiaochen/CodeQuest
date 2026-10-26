/**
 * WP37:刷题状态图标与本地筛选——status/paidOnly → 图标种类映射(🔒 优先)、
 * 缺省回退 UNSOLVED、已加载项本地过滤。
 */
import { describe, expect, it } from 'vitest'
import {
  filterByStatus,
  statusIconOf,
  statusOf,
  type ProblemStatusFields,
} from '../../src/lib/problemStatus'

describe('problemStatus', () => {
  describe('statusIconOf', () => {
    it('maps AC / TRIED / UNSOLVED to distinct icon kinds with titles', () => {
      expect(statusIconOf({ status: 'AC' })).toEqual({ kind: 'ac', title: '已解决' })
      expect(statusIconOf({ status: 'TRIED' })).toEqual({ kind: 'tried', title: '已尝试' })
      expect(statusIconOf({ status: 'UNSOLVED' })).toEqual({ kind: 'unsolved', title: '未解决' })
    })

    it('falls back to UNSOLVED when status is missing (old payloads)', () => {
      expect(statusIconOf({}).kind).toBe('unsolved')
      expect(statusIconOf({ status: undefined, paidOnly: false }).kind).toBe('unsolved')
    })

    it('prefers the lock icon for paidOnly regardless of solve status', () => {
      expect(statusIconOf({ status: 'AC', paidOnly: true })).toEqual({
        kind: 'locked',
        title: '会员题(已锁定)',
      })
      expect(statusIconOf({ paidOnly: true }).kind).toBe('locked')
    })
  })

  describe('statusOf', () => {
    it('normalizes missing status to UNSOLVED', () => {
      expect(statusOf({ status: 'TRIED' })).toBe('TRIED')
      expect(statusOf({} satisfies ProblemStatusFields)).toBe('UNSOLVED')
    })
  })

  describe('filterByStatus', () => {
    const rows: Array<ProblemStatusFields & { id: string }> = [
      { id: 'a', status: 'AC' },
      { id: 'b', status: 'TRIED' },
      { id: 'c', status: 'UNSOLVED' },
      { id: 'd' },
    ]

    it('returns all rows for the empty filter', () => {
      expect(filterByStatus(rows, '')).toEqual(rows)
    })

    it('keeps only matching rows and treats missing status as UNSOLVED', () => {
      expect(filterByStatus(rows, 'AC').map((row) => row.id)).toEqual(['a'])
      expect(filterByStatus(rows, 'TRIED').map((row) => row.id)).toEqual(['b'])
      expect(filterByStatus(rows, 'UNSOLVED').map((row) => row.id)).toEqual(['c', 'd'])
    })

    // WP78:非 AC 档(承接已删除的「隐藏已解决」checkbox 语义)
    it('NOT_AC keeps TRIED/UNSOLVED/missing-status rows and drops only AC', () => {
      expect(filterByStatus(rows, 'NOT_AC').map((row) => row.id)).toEqual(['b', 'c', 'd'])
    })

    it('returns an empty array when nothing matches', () => {
      expect(filterByStatus([], 'AC')).toEqual([])
    })
  })
})
