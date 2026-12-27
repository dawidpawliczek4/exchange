<template>
  <div class="flex flex-col">
    <form class="flex flex-col gap-3 p-3" @submit.prevent="submitOrder">
      <h2 class="text-sm font-semibold">Order form</h2>
      <Tabs v-model="order.side">
        <TabsList class="w-full">
          <TabsTrigger
            value="BUY"
            class="dark:data-[state=active]:border-up/40 dark:data-[state=active]:bg-up/25 dark:data-[state=active]:text-up"
            >Buy</TabsTrigger
          >
          <TabsTrigger
            value="SELL"
            class="dark:data-[state=active]:border-down/40 dark:data-[state=active]:bg-down/25 dark:data-[state=active]:text-down"
            >Sell</TabsTrigger
          >
        </TabsList>
      </Tabs>
      <Tabs v-model="order.type">
        <TabsList class="w-full">
          <TabsTrigger value="LIMIT">Limit</TabsTrigger>
          <TabsTrigger value="MARKET">Market</TabsTrigger>
        </TabsList>
      </Tabs>
      <FloatingInput
        id="order-price"
        v-model.number="order.price"
        label="Price"
        type="number"
        :required="auth.isAuthenticated"
        :disabled="order.type === 'MARKET'"
      />
      <FloatingInput
        id="order-quantity"
        v-model.number="order.quantity"
        label="Quantity"
        type="number"
        :required="auth.isAuthenticated"
      />
      <div class="relative">
        <Label
          for="order-self-trade"
          class="text-muted-foreground pointer-events-none absolute top-1.5 left-3 text-xs font-normal"
          >Own order match</Label
        >
        <select
          id="order-self-trade"
          v-model="order.selfTradePrevention"
          class="border-input dark:bg-input/30 focus-visible:border-ring focus-visible:ring-ring/50 h-12 w-full min-w-0 cursor-pointer rounded-md border px-2 pt-5 pb-1 text-sm outline-none focus-visible:ring-3"
        >
          <option value="CANCEL_MAKER">Cancel old</option>
          <option value="CANCEL_TAKER">Cancel new</option>
          <option value="CANCEL_BOTH">Cancel both</option>
        </select>
      </div>
      <Button type="submit" :class="submitColor">{{ submitLabel }}</Button>
      <p v-if="auth.isAuthenticated && lastResult" class="text-fg-muted text-xs">
        {{ lastResult }}
      </p>
    </form>
    <AccountFunds v-if="auth.isAuthenticated" class="border-t p-3" />
  </div>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { useAuthStore } from '@/auth/store'
import AccountFunds from '@/marketdata/AccountFunds.vue'
import { postOrder } from '@/shared/generated'
import { safeRequest } from '@/shared/apiError'
import { Button } from '@/shared/ui/button'
import { FloatingInput } from '@/shared/ui/input'
import { Label } from '@/shared/ui/label'
import { Tabs, TabsList, TabsTrigger } from '@/shared/ui/tabs'
import type {
  PlaceOrderRequestSelfTradePrevention,
  PlaceOrderRequestSide,
} from '@/shared/generated/model'

const auth = useAuthStore()
const router = useRouter()

const order = ref({
  side: 'BUY' as PlaceOrderRequestSide,
  type: 'LIMIT' as 'LIMIT' | 'MARKET',
  price: '' as number | '',
  quantity: '' as number | '',
  selfTradePrevention: 'CANCEL_MAKER' as PlaceOrderRequestSelfTradePrevention,
})

const lastResult = ref('')

const submitLabel = computed(() => {
  if (!auth.isAuthenticated) return 'Sign in to trade'
  return order.value.side === 'BUY' ? 'Buy BASE' : 'Sell BASE'
})

const submitColor = computed(() => {
  if (!auth.isAuthenticated) return ''
  return order.value.side === 'BUY'
    ? 'bg-up text-surface hover:bg-up/90'
    : 'bg-down text-surface hover:bg-down/90'
})

async function submitOrder() {
  if (!auth.isAuthenticated) {
    await router.push('/login')
    return
  }

  const res = await safeRequest(
    postOrder({
      side: order.value.side,
      market: order.value.type === 'MARKET',
      price: order.value.type === 'MARKET' ? 0 : Number(order.value.price),
      quantity: Number(order.value.quantity),
      selfTradePrevention: order.value.selfTradePrevention,
    }),
  )
  lastResult.value = res.ok
    ? `order sent, clientOrderId ${res.data.clientOrderId}`
    : `order: ${res.error.message} ${JSON.stringify(res.error.fields)}`
}
</script>
