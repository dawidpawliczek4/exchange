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
      <Button type="submit">{{ submitLabel }}</Button>
    </form>

    <template v-if="auth.isAuthenticated">
      <p v-if="lastResult" class="text-fg-muted text-xs">{{ lastResult }}</p>
      <AccountFunds />
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { useAuthStore } from '@/auth/store'
import AccountFunds from '@/marketdata/AccountFunds.vue'
import { postOrder } from '@/shared/generated'
import { safeRequest } from '@/shared/apiError'
import { Button } from '@/shared/ui/button'
import { Input } from '@/shared/ui/input'
import { Label } from '@/shared/ui/label'
import { Tabs, TabsList, TabsTrigger } from '@/shared/ui/tabs'
import type {
  PlaceOrderRequestSelfTradePrevention,
  PlaceOrderRequestSide,
} from '@/shared/generated/model'

const auth = useAuthStore()
const router = useRouter()

const order = reactive({
  side: 'BUY' as PlaceOrderRequestSide,
  type: 'LIMIT' as 'LIMIT' | 'MARKET',
  price: 0,
  quantity: 0,
  selfTradePrevention: 'CANCEL_MAKER' as PlaceOrderRequestSelfTradePrevention,
})

const lastResult = ref('')

const submitLabel = computed(() => {
  if (!auth.isAuthenticated) return 'Sign in to trade'
  return order.side === 'BUY' ? 'Buy BASE' : 'Sell BASE'
})

async function submitOrder() {
  if (!auth.isAuthenticated) {
    await router.push('/login')
    return
  }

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
</script>
