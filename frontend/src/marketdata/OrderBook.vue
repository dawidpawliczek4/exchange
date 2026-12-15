<template>
  <section class="flex min-h-0 flex-col text-xs tabular-nums">
    <header class="px-3 pt-3 pb-2">
      <h2 class="text-sm font-semibold">Order book</h2>
    </header>
    <div class="text-fg-muted flex justify-between px-3 pb-1">
      <span>Price</span>
      <span>Quantity</span>
    </div>
    <p v-if="isEmpty" class="text-fg-muted px-3 py-2">No orders in the book</p>
    <template v-else>
      <div class="flex min-h-0 flex-1 flex-col justify-end overflow-hidden">
        <div v-for="level in asks" :key="level.price" class="relative flex justify-between px-3">
          <div class="bg-down/15 absolute inset-y-0 right-0" :style="depthStyle(level)"></div>
          <span class="text-down relative">{{ numberFormat.format(level.price) }}</span>
          <span class="relative">{{ numberFormat.format(level.quantity) }}</span>
        </div>
      </div>
      <div class="text-fg-muted flex justify-between border-y px-3 py-1">
        <span>Spread</span>
        <span>{{ spread == null ? DASH : numberFormat.format(spread) }}</span>
      </div>
      <div class="min-h-0 flex-1 overflow-hidden">
        <div v-for="level in bids" :key="level.price" class="relative flex justify-between px-3">
          <div class="bg-up/15 absolute inset-y-0 right-0" :style="depthStyle(level)"></div>
          <span class="text-up relative">{{ numberFormat.format(level.price) }}</span>
          <span class="relative">{{ numberFormat.format(level.quantity) }}</span>
        </div>
      </div>
    </template>
  </section>
</template>

<script setup lang="ts">
import { computed, onUnmounted, shallowRef } from 'vue'
import { useWebSocket } from '@vueuse/core'
import { book } from '@/shared/generated'
import { safeRequest } from '@/shared/apiError'
import type { OrderBookL2snapshot, PriceLevel } from '@/shared/generated/model'

const props = defineProps<{ url: string }>()

const DASH = '—'
const DEPTH = 12
const EMPTY_BOOK: OrderBookL2snapshot = { seq: -1, bids: [], asks: [] }

const numberFormat = new Intl.NumberFormat('en-US', { maximumFractionDigits: 0 })

const snapshot = shallowRef(EMPTY_BOOK)
const snapshotRequests = new AbortController()

const asks = computed(() => snapshot.value.asks.slice(0, DEPTH).reverse())
const bids = computed(() => snapshot.value.bids.slice(0, DEPTH))
const isEmpty = computed(() => asks.value.length === 0 && bids.value.length === 0)

const spread = computed(() => {
  const bestAsk = snapshot.value.asks[0]
  const bestBid = snapshot.value.bids[0]
  return bestAsk && bestBid ? bestAsk.price - bestBid.price : null
})

const maxQuantity = computed(() =>
  Math.max(1, ...asks.value.map((l) => l.quantity), ...bids.value.map((l) => l.quantity)),
)

useWebSocket<string>(props.url, {
  autoReconnect: { delay: 2000 },
  onConnected: loadSnapshot,
  onMessage: (_, event) => apply(JSON.parse(event.data as string) as OrderBookL2snapshot),
})

function depthStyle(level: PriceLevel) {
  return { width: `${(level.quantity / maxQuantity.value) * 100}%` }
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
