<template>
  <div class="flex flex-col gap-6 p-3">
    <form class="flex flex-col gap-3" @submit.prevent="submitOrder">
      <Tabs v-model="order.side">
        <TabsList class="w-full">
          <TabsTrigger value="BUY">Buy</TabsTrigger>
          <TabsTrigger value="SELL">Sell</TabsTrigger>
        </TabsList>
      </Tabs>
      <Tabs v-model="order.type">
        <TabsList class="w-full">
          <TabsTrigger value="LIMIT">Limit</TabsTrigger>
          <TabsTrigger value="MARKET">Market</TabsTrigger>
        </TabsList>
      </Tabs>
      <div class="flex flex-col gap-1.5">
        <Label for="order-price">Price</Label>
        <Input
          id="order-price"
          v-model.number="order.price"
          type="number"
          :disabled="order.type === 'MARKET'"
        />
      </div>
      <div class="flex flex-col gap-1.5">
        <Label for="order-quantity">Quantity</Label>
        <Input id="order-quantity" v-model.number="order.quantity" type="number" />
      </div>
      <div class="flex flex-col gap-1.5">
        <Label for="order-self-trade">Own order match</Label>
        <select
          id="order-self-trade"
          v-model="order.selfTradePrevention"
          class="border-input dark:bg-input/30 focus-visible:border-ring focus-visible:ring-ring/50 h-9 w-full min-w-0 rounded-md border px-2 text-sm outline-none focus-visible:ring-3"
        >
          <option value="CANCEL_MAKER">Cancel old</option>
          <option value="CANCEL_TAKER">Cancel new</option>
          <option value="CANCEL_BOTH">Cancel both</option>
        </select>
      </div>
      <Button type="submit">{{ order.side === 'BUY' ? 'Buy' : 'Sell' }} BASE</Button>
    </form>

    <div class="flex flex-col gap-2">
      <span class="font-semibold">Balances</span>
      <div
        v-for="(balance, asset) in balanceByAsset"
        :key="asset"
        class="flex justify-between tabular-nums"
      >
        <span>{{ asset }}</span>
        <span>{{ balance.available }} available, {{ balance.reserved }} reserved</span>
      </div>
    </div>

    <form class="flex flex-col gap-3" @submit.prevent="submitDeposit">
      <span class="font-semibold">Deposit</span>
      <Tabs v-model="depositForm.asset">
        <TabsList class="w-full">
          <TabsTrigger value="BASE">BASE</TabsTrigger>
          <TabsTrigger value="QUOTE">QUOTE</TabsTrigger>
        </TabsList>
      </Tabs>
      <div class="flex gap-2">
        <Input
          v-model.number="depositForm.quantity"
          type="number"
          required
          min="1"
          :max="MAX_DEPOSIT"
          placeholder="Amount"
          aria-label="Deposit amount"
          aria-describedby="deposit-limit"
        />
        <Button type="submit" variant="outline">Deposit</Button>
      </div>
      <p id="deposit-limit" class="text-fg-muted text-xs">
        Play money, up to {{ MAX_DEPOSIT.toLocaleString('en-US') }} per deposit
      </p>
    </form>

    <p class="text-fg-muted text-xs">{{ lastResult }}</p>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useIntervalFn } from '@vueuse/core'
import { balances, deposit, postOrder } from '@/shared/generated'
import { safeRequest } from '@/shared/apiError'
import { Button } from '@/shared/ui/button'
import { Input } from '@/shared/ui/input'
import { Label } from '@/shared/ui/label'
import { Tabs, TabsList, TabsTrigger } from '@/shared/ui/tabs'
import type {
  BalancesBalances,
  DepositRequestAsset,
  PlaceOrderRequestSelfTradePrevention,
  PlaceOrderRequestSide,
} from '@/shared/generated/model'

const POLL_INTERVAL_MS = 2000
const MAX_DEPOSIT = 1_000_000_000

const order = reactive({
  side: 'BUY' as PlaceOrderRequestSide,
  type: 'LIMIT' as 'LIMIT' | 'MARKET',
  price: 0,
  quantity: 0,
  selfTradePrevention: 'CANCEL_MAKER' as PlaceOrderRequestSelfTradePrevention,
})

const depositForm = reactive({
  asset: 'BASE' as DepositRequestAsset,
  quantity: 0,
})

const balanceByAsset = ref<BalancesBalances>({})
const lastResult = ref('')

async function loadBalances() {
  const res = await safeRequest(balances())
  if (res.ok) {
    balanceByAsset.value = res.data.balances
  } else {
    lastResult.value = `balances: ${res.error.message}`
  }
}

async function submitOrder() {
  const res = await safeRequest(
    postOrder({
      side: order.side,
      market: order.type === 'MARKET',
      price: order.type === 'MARKET' ? 0 : order.price,
      quantity: order.quantity,
      selfTradePrevention: order.selfTradePrevention,
    }),
  )
  lastResult.value = res.ok
    ? `order sent, clientOrderId ${res.data.clientOrderId}`
    : `order: ${res.error.message} ${JSON.stringify(res.error.fields)}`
}

async function submitDeposit() {
  const res = await safeRequest(
    deposit({ asset: depositForm.asset, quantity: depositForm.quantity }),
  )
  lastResult.value = res.ok
    ? `deposit sent, clientDepositId ${res.data.clientDepositId}`
    : `deposit: ${res.error.message}`
}

useIntervalFn(loadBalances, POLL_INTERVAL_MS)
onMounted(loadBalances)
</script>
