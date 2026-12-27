import type { PriceLevel } from '@/shared/generated/model'

export interface BookLevel extends PriceLevel {
  total: number
}

export function withTotals(levels: PriceLevel[], depth: number): BookLevel[] {
  let total = 0
  return levels.slice(0, depth).map((level) => {
    total += level.quantity
    return { ...level, total }
  })
}
