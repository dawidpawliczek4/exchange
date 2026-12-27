import { describe, expect, it } from 'vitest'

import { withTotals } from './bookLevels.ts'

const LEVELS = [
  { price: 100, quantity: 5 },
  { price: 101, quantity: 20 },
  { price: 103, quantity: 1 },
]

describe('withTotals', () => {
  it('sums the quantity from the best price down to each level', () => {
    expect(withTotals(LEVELS, 3)).toEqual([
      { price: 100, quantity: 5, total: 5 },
      { price: 101, quantity: 20, total: 25 },
      { price: 103, quantity: 1, total: 26 },
    ])
  })

  it('keeps only the levels that fit', () => {
    expect(withTotals(LEVELS, 2).map((level) => level.price)).toEqual([100, 101])
    expect(withTotals(LEVELS, 0)).toEqual([])
  })

  it('returns every level when there is room to spare', () => {
    expect(withTotals(LEVELS, 10)).toHaveLength(3)
    expect(withTotals([], 10)).toEqual([])
  })
})
