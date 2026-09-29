import type { UTCTimestamp } from 'lightweight-charts'

export const INTERVAL_MS = 5_000

export interface CandleHistoryItem {
  bucketStart: number
  open: number
  high: number
  low: number
  close: number
  volume: number
  quoteVolume: number
  tradeCount: number
}

export type Side = 'BUY' | 'SELL'

export interface TradeFrame {
  type: 'trade'
  seq: number
  timestamp: number
  makerOrderId: number
  takerOrderId: number
  takerSide: Side
  price: number
  quantity: number
}

export interface OrderAddedFrame {
  type: 'orderAdded'
  seq: number
  timestamp: number
  orderId: number
  side: Side
  price: number
  quantity: number
}

export interface OrderDeletedFrame {
  type: 'orderDeleted'
  seq: number
  timestamp: number
  orderId: number
}

export type MarketFrame = TradeFrame | OrderAddedFrame | OrderDeletedFrame

export interface Bar {
  time: UTCTimestamp
  open: number
  high: number
  low: number
  close: number
}

export function isTrade(frame: MarketFrame): frame is TradeFrame {
  return frame.type === 'trade'
}

export function toBar(candle: CandleHistoryItem): Bar {
  return {
    time: Math.floor(candle.bucketStart / 1000) as UTCTimestamp,
    open: candle.open,
    high: candle.high,
    low: candle.low,
    close: candle.close,
  }
}

export function applyTrade(
  current: Bar | undefined,
  frame: TradeFrame,
  intervalMs = INTERVAL_MS,
): Bar {
  const time = ((Math.floor(frame.timestamp / intervalMs) * intervalMs) / 1000) as UTCTimestamp
  const price = frame.price

  if (current !== undefined && time < current.time) return current

  if (current !== undefined && time === current.time) {
    return {
      ...current,
      high: Math.max(current.high, price),
      low: Math.min(current.low, price),
      close: price,
    }
  }

  return { time, open: price, high: price, low: price, close: price }
}
