<template>
  <ResizablePanelGroup direction="horizontal" class="h-full bg-[#101014] text-[#d1d4dc]">
    <ResizablePanel :default-size="70" :min-size="40">
      <ResizablePanelGroup direction="vertical">
        <ResizablePanel :default-size="60" class="flex flex-col">
          <header class="flex items-center gap-3 px-4 py-2 text-sm">
            <span class="font-semibold">BASE/QUOTE</span>
            <Badge :variant="STATUS_VARIANT[status]">
              {{ status.toLowerCase() }}
            </Badge>
            <span class="text-xs text-neutral-500">{{ received }} trades</span>
          </header>
          <section class="mt-6 ml-4 min-h-0 flex-1">
            <div ref="containerEl" class="h-full"></div>
          </section>
        </ResizablePanel>
        <ResizableHandle with-handle />
        <ResizablePanel :default-size="40" class="flex flex-col">
          <OrderHistory v-if="auth.isAuthenticated" />
          <section v-else class="bg-surface flex min-h-0 flex-1 flex-col">
            <h2 class="px-4 pt-3 pb-2 text-sm font-semibold">Orders</h2>
            <p class="text-fg-muted m-auto p-4 text-sm">
              <RouterLink to="/login" class="text-primary hover:underline">Sign in</RouterLink>
              to see your orders, or
              <RouterLink to="/register" class="text-primary hover:underline">register</RouterLink>
              to start trading
            </p>
          </section>
        </ResizablePanel>
      </ResizablePanelGroup>
    </ResizablePanel>
    <ResizableHandle with-handle />
    <ResizablePanel :default-size="30" :min-size="20" class="flex text-sm">
      <OrderBook class="w-2/5 border-r" :url="BOOK_WS_URL" />
      <AccountPanel class="min-w-0 flex-1 overflow-auto" />
    </ResizablePanel>
  </ResizablePanelGroup>
</template>

<script setup lang="ts">
import { onMounted, onUnmounted, shallowRef, useTemplateRef } from 'vue'
import { RouterLink } from 'vue-router'
import { useWebSocket } from '@vueuse/core'
import { createChart, CandlestickSeries, type IChartApi, type ISeriesApi } from 'lightweight-charts'
import { useAuthStore } from '@/auth/store'
import { safeRequest } from '@/shared/apiError'
import { applyTrade, isTrade, toBar, type Bar, type MarketFrame } from './candles'
import { Badge } from '@/shared/ui/badge'
import { candles } from '@/shared/generated'
import { ResizableHandle, ResizablePanel, ResizablePanelGroup } from '@/shared/ui/resizable'
import OrderHistory from '@/marketdata/OrderHistory.vue'
import OrderBook from '@/marketdata/OrderBook.vue'
import AccountPanel from '@/marketdata/AccountPanel.vue'

const WS_BASE =
  import.meta.env.VITE_WS_URL ??
  `${location.protocol === 'https:' ? 'wss' : 'ws'}://${location.host}/api`
const WS_URL = `${WS_BASE}/marketdata/events/stream`
const BOOK_WS_URL = `${WS_BASE}/marketdata/book/stream`

const STATUS_VARIANT = {
  CONNECTING: 'muted',
  OPEN: 'up',
  CLOSED: 'down',
} as const

const auth = useAuthStore()

const containerEl = useTemplateRef<HTMLDivElement>('containerEl')
const chart = shallowRef<IChartApi>()
const series = shallowRef<ISeriesApi<'Candlestick'>>()
const received = shallowRef(0)

const historyRequests = new AbortController()
let lastBar: Bar | undefined

const { status } = useWebSocket<string>(WS_URL, {
  autoReconnect: { delay: 2000 },
  onConnected: loadHistory,
  onMessage: (_, event) => onFrame(JSON.parse(event.data as string) as MarketFrame),
})

async function loadHistory() {
  const result = await safeRequest(candles({}, { signal: historyRequests.signal }))
  if (!result.ok) return

  const bars = result.data.map(toBar)
  series.value?.setData(bars)
  lastBar = bars.at(-1)
}

function onFrame(frame: MarketFrame) {
  if (!isTrade(frame)) return

  lastBar = applyTrade(lastBar, frame)
  series.value?.update(lastBar)
  received.value += 1
}

onMounted(() => {
  chart.value = createChart(containerEl.value!, {
    autoSize: true,
    layout: { background: { color: '#101014' }, textColor: '#d1d4dc' },
    grid: { vertLines: { color: '#1c1c22' }, horzLines: { color: '#1c1c22' } },
    timeScale: { timeVisible: true, secondsVisible: true, rightOffset: 5 },
  })

  series.value = chart.value.addSeries(CandlestickSeries, {
    upColor: '#26a69a',
    downColor: '#ef5350',
    wickUpColor: '#26a69a',
    wickDownColor: '#ef5350',
    borderVisible: false,
    priceFormat: { type: 'price', precision: 0, minMove: 1 },
  })
})

onUnmounted(() => {
  historyRequests.abort()
  chart.value?.remove()
})
</script>
