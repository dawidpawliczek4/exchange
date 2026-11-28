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
      <Button type="submit">{{ order.side === 'BUY' ? 'Buy' : 'Sell' }} BASE</Button>
    </form>

    <div class="flex flex-col gap-2">
      <div class="flex items-center justify-between">
        <span class="font-semibold">Balances</span>
        <Button type="button" variant="ghost" size="xs" @click="loadBalances">Refresh</Button>
      </div>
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
        <Input v-model.number="depositForm.quantity" type="number" placeholder="Amount" />
        <Button type="submit" variant="outline">Deposit</Button>
      </div>
    </form>

    <p class="text-fg-muted text-xs">{{ lastResult }}</p>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { balances, deposit, postOrder } from '@/shared/generated'
import { safeRequest } from '@/shared/apiError'
import { Button } from '@/shared/ui/button'
import { Input } from '@/shared/ui/input'
import { Label } from '@/shared/ui/label'
import { Tabs, TabsList, TabsTrigger } from '@/shared/ui/tabs'
import type {
  BalancesBalances,
  DepositRequestAsset,
  PlaceOrderRequestSide,
} from '@/shared/generated/model'

const order = reactive({
  side: 'BUY' as PlaceOrderRequestSide,
  type: 'LIMIT' as 'LIMIT' | 'MARKET',
  price: 0,
  quantity: 0,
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
    }),
  )
  lastResult.value = res.ok
    ? `order sent, clientOrderId ${res.data.clientOrderId}`
    : `order: ${res.error.message} ${JSON.stringify(res.error.fields)}`
  await loadBalances()
}

async function submitDeposit() {
  const res = await safeRequest(
    deposit({ asset: depositForm.asset, quantity: depositForm.quantity }),
  )
  lastResult.value = res.ok
    ? `deposit sent, clientDepositId ${res.data.clientDepositId}`
    : `deposit: ${res.error.message} ${JSON.stringify(res.error.fields)}`
  await loadBalances()
}

onMounted(loadBalances)
</script>
