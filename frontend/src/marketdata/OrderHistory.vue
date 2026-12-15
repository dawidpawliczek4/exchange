<template>
  <div class="bg-surface flex min-h-0 flex-1 flex-col">
    <header class="flex items-baseline gap-2 px-4 pt-3 pb-2">
      <h2 class="text-sm font-semibold">Orders</h2>
      <span class="text-fg-muted text-xs tabular-nums">{{ ordersList.length }}</span>
      <span v-if="cancelError" class="text-down text-xs">{{ cancelError }}</span>
    </header>
    <div class="min-h-0 flex-1 *:h-full">
      <Table class="tabular-nums">
        <TableHeader class="bg-surface sticky top-0 z-10">
          <TableRow class="hover:bg-transparent">
            <TableHead :class="HEAD">Time</TableHead>
            <TableHead :class="HEAD">Side</TableHead>
            <TableHead :class="HEAD">Type</TableHead>
            <TableHead :class="[HEAD, 'text-right']">Price</TableHead>
            <TableHead :class="[HEAD, 'text-right']">Quantity</TableHead>
            <TableHead :class="[HEAD, 'text-right']">Filled</TableHead>
            <TableHead :class="[HEAD, 'text-right']">Avg price</TableHead>
            <TableHead :class="HEAD">Status</TableHead>
            <TableHead :class="[HEAD, 'pr-4']" />
          </TableRow>
        </TableHeader>
        <TableBody>
          <TableEmpty v-if="ordersList.length === 0" :colspan="9" class="text-fg-muted">
            No orders yet
          </TableEmpty>
          <TableRow
            v-for="d in ordersList"
            :key="d.seq"
            :class="['border-white/5', { 'text-fg-muted': !isLive(d) }]"
          >
            <TableCell class="text-fg-muted pl-4" :title="formatDateTime(d.timestamp)">
              {{ formatTime(d.timestamp) }}
            </TableCell>
            <TableCell :class="['font-medium', SIDE_CLASS[d.side ?? 'NONE']]">
              {{ d.side ?? DASH }}
            </TableCell>
            <TableCell>{{ formatType(d) }}</TableCell>
            <TableCell class="text-right">{{ d.market ? DASH : formatNumber(d.price) }}</TableCell>
            <TableCell class="text-right">{{ formatNumber(d.quantity) }}</TableCell>
            <TableCell class="text-right">
              <div>{{ formatNumber(d.filledQuantity) }}</div>
              <Progress
                v-if="d.quantity"
                :model-value="fillPercent(d)"
                class="mt-1 ml-auto h-0.5 w-16 bg-white/10"
                :indicator-class="FILL_BAR_CLASS[d.side ?? 'NONE']"
              />
            </TableCell>
            <TableCell class="text-right">{{ formatNumber(averagePrice(d)) }}</TableCell>
            <TableCell>
              <Badge :variant="STATUS_VARIANT[d.status]" class="gap-1.5">
                <span class="size-1.5 rounded-full bg-current"></span>
                {{ STATUS_LABEL[d.status] }}
                <template v-if="d.reason">· {{ REASON_LABEL[d.reason] }}</template>
              </Badge>
            </TableCell>
            <TableCell class="pr-4 text-right">
              <Button
                v-if="isLive(d)"
                type="button"
                variant="ghost"
                size="xs"
                :disabled="cancelling.has(d.clientOrderId)"
                @click="cancel(d)"
              >
                Cancel
              </Button>
            </TableCell>
          </TableRow>
        </TableBody>
      </Table>
    </div>
  </div>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useIntervalFn } from '@vueuse/core'
import {
  Table,
  TableBody,
  TableCell,
  TableEmpty,
  TableHead,
  TableHeader,
  TableRow,
} from '@/shared/ui/table'
import { Badge } from '@/shared/ui/badge'
import { Button } from '@/shared/ui/button'
import { Progress } from '@/shared/ui/progress'
import { cancelOrder, orders } from '@/shared/generated'
import { safeRequest } from '@/shared/apiError.ts'
import type { AccountOrder } from '@/shared/generated/model'

const DASH = '—'
const POLL_INTERVAL_MS = 2000
const CANCEL_PENDING_MS = 5000
const HEAD = 'h-8 text-xs font-normal text-fg-muted first:pl-4'

const SIDE_CLASS = {
  BUY: 'text-up',
  SELL: 'text-down',
  NONE: '',
} as const

const FILL_BAR_CLASS = {
  BUY: 'bg-up',
  SELL: 'bg-down',
  NONE: 'bg-fg-muted',
} as const

const STATUS_LABEL = {
  OPEN: 'Open',
  PARTIALLY_FILLED: 'Partially filled',
  FILLED: 'Filled',
  CANCELLED: 'Cancelled',
  EXPIRED: 'Expired',
  REJECTED: 'Rejected',
} as const

const STATUS_VARIANT = {
  OPEN: 'info',
  PARTIALLY_FILLED: 'warning',
  FILLED: 'up',
  CANCELLED: 'muted',
  EXPIRED: 'muted',
  REJECTED: 'down',
} as const

const REASON_LABEL = {
  NSF: 'insufficient funds',
  DUPLICATE_CLIENT_ORDER_ID: 'duplicate order id',
  INVALID_ORDER: 'invalid order',
} as const

const numberFormat = new Intl.NumberFormat('en-US', { maximumFractionDigits: 0 })
const timeFormat = new Intl.DateTimeFormat('en-GB', { timeStyle: 'medium' })
const dateTimeFormat = new Intl.DateTimeFormat('en-GB', {
  dateStyle: 'medium',
  timeStyle: 'medium',
})

const ordersList = ref<AccountOrder[]>([])
const cancelling = ref(new Set<number>())
const cancelError = ref('')

function isLive(order: AccountOrder) {
  return order.status === 'OPEN' || order.status === 'PARTIALLY_FILLED'
}

function formatNumber(value: number | null | undefined) {
  return value == null ? DASH : numberFormat.format(value)
}

function formatTime(timestamp: number) {
  return timeFormat.format(timestamp)
}

function formatDateTime(timestamp: number) {
  return dateTimeFormat.format(timestamp)
}

function formatType(order: AccountOrder) {
  if (order.market == null) return DASH
  return order.market ? 'Market' : 'Limit'
}

function fillPercent(order: AccountOrder) {
  if (!order.quantity) return 0
  return Math.min(100, (order.filledQuantity / order.quantity) * 100)
}

function averagePrice(order: AccountOrder) {
  const quantity = order.fills.reduce((sum, fill) => sum + fill.quantity, 0)
  if (quantity === 0) return null
  const notional = order.fills.reduce((sum, fill) => sum + fill.price * fill.quantity, 0)
  return notional / quantity
}

async function loadOrders() {
  const res = await safeRequest(orders())
  if (!res.ok) return

  ordersList.value = res.data
  for (const order of res.data) {
    if (!isLive(order)) cancelling.value.delete(order.clientOrderId)
  }
}

async function cancel(order: AccountOrder) {
  const id = order.clientOrderId
  cancelError.value = ''
  cancelling.value.add(id)

  const res = await safeRequest(cancelOrder(id))
  if (!res.ok) {
    cancelling.value.delete(id)
    cancelError.value = `cancel: ${res.error.message}`
    return
  }

  setTimeout(() => cancelling.value.delete(id), CANCEL_PENDING_MS)
  await loadOrders()
}

useIntervalFn(loadOrders, POLL_INTERVAL_MS)
onMounted(loadOrders)
</script>
