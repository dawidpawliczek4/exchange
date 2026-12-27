<template>
  <section class="@container flex min-h-0 flex-col text-xs tabular-nums">
    <header class="px-3 pt-3 pb-2">
      <h2 class="text-sm font-semibold">Order book</h2>
    </header>
    <div :class="[ROW, 'text-fg-muted mb-1']">
      <span>Price</span>
      <span class="text-right">Quantity</span>
      <span :class="TOTAL">Total</span>
    </div>
    <p v-if="isEmpty" class="text-fg-muted px-3 py-2">No orders in the book</p>
    <template v-else>
      <div ref="asksEl" class="flex min-h-0 flex-1 flex-col justify-end overflow-hidden">
        <div v-for="level in asks" :key="level.price" :class="ROW" data-testid="book-level">
          <div class="bg-down/15 absolute inset-y-0 right-0" :style="depthStyle(level)"></div>
          <span class="text-down relative">{{ numberFormat.format(level.price) }}</span>
          <span class="relative text-right">{{ numberFormat.format(level.quantity) }}</span>
          <span :class="TOTAL">{{ numberFormat.format(level.total) }}</span>
        </div>
      </div>
      <div class="text-fg-muted flex justify-between border-y px-3 py-1">
        <span>Spread</span>
        <span>{{ spread == null ? DASH : numberFormat.format(spread) }}</span>
      </div>
      <div class="min-h-0 flex-1 overflow-hidden">
        <div v-for="level in bids" :key="level.price" :class="ROW" data-testid="book-level">
          <div class="bg-up/15 absolute inset-y-0 right-0" :style="depthStyle(level)"></div>
          <span class="text-up relative">{{ numberFormat.format(level.price) }}</span>
          <span class="relative text-right">{{ numberFormat.format(level.quantity) }}</span>
          <span :class="TOTAL">{{ numberFormat.format(level.total) }}</span>
        </div>
      </div>
    </template>
  </section>
</template>

<script setup lang="ts">
import { computed, onUnmounted, shallowRef, useTemplateRef } from 'vue'
import { useElementSize, useWebSocket } from '@vueuse/core'
import { book } from '@/shared/generated'
import { safeRequest } from '@/shared/apiError'
import { withTotals, type BookLevel } from '@/marketdata/bookLevels'
import type { OrderBookL2snapshot } from '@/shared/generated/model'

const props = defineProps<{ url: string }>()

const DASH = '—'
const ROW_HEIGHT_PX = 16
const ROW =
  'relative grid h-4 shrink-0 grid-cols-[auto_1fr] gap-2 px-3 leading-4 @min-[13rem]:grid-cols-3'
const TOTAL = 'text-fg-muted relative hidden text-right @min-[13rem]:block'
const EMPTY_BOOK: OrderBookL2snapshot = { seq: -1, bids: [], asks: [] }

const numberFormat = new Intl.NumberFormat('en-US', { maximumFractionDigits: 0 })

const snapshot = shallowRef(EMPTY_BOOK)
const snapshotRequests = new AbortController()

const { height: sideHeight } = useElementSize(useTemplateRef<HTMLDivElement>('asksEl'))
const depth = computed(() => Math.floor(sideHeight.value / ROW_HEIGHT_PX))

const asks = computed(() => withTotals(snapshot.value.asks, depth.value).reverse())
const bids = computed(() => withTotals(snapshot.value.bids, depth.value))
const isEmpty = computed(() => snapshot.value.asks.length === 0 && snapshot.value.bids.length === 0)

const spread = computed(() => {
  const bestAsk = snapshot.value.asks[0]
  const bestBid = snapshot.value.bids[0]
  return bestAsk && bestBid ? bestAsk.price - bestBid.price : null
})

const maxTotal = computed(() =>
  Math.max(1, asks.value.at(0)?.total ?? 0, bids.value.at(-1)?.total ?? 0),
)

useWebSocket<string>(props.url, {
  autoReconnect: { delay: 2000 },
  onConnected: loadSnapshot,
  onMessage: (_, event) => apply(JSON.parse(event.data as string) as OrderBookL2snapshot),
})

function depthStyle(level: BookLevel) {
  return { width: `${(level.total / maxTotal.value) * 100}%` }
}

function apply(next: OrderBookL2snapshot) {
  if (next.seq < snapshot.value.seq) return
  snapshot.value = next
}

async function loadSnapshot() {
  snapshot.value = EMPTY_BOOK
  const res = await safeRequest(book({ signal: snapshotRequests.signal }))
  if (res.ok) apply(res.data)
}

onUnmounted(() => snapshotRequests.abort())
</script>
