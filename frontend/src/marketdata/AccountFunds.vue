<template>
  <div class="flex flex-col gap-6">
    <div class="flex flex-col gap-2">
      <span class="font-semibold">Balances</span>
      <div v-for="(balance, asset) in balanceByAsset" :key="asset" class="tabular-nums">
        <div class="flex justify-between gap-2">
          <span>{{ asset }}</span>
          <span>{{ numberFormat.format(balance.available) }}</span>
        </div>
        <p class="text-fg-muted text-right text-xs">
          {{ numberFormat.format(balance.reserved) }} reserved
        </p>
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
        <FloatingInput
          id="deposit-amount"
          v-model.number="depositForm.quantity"
          type="number"
          required
          min="1"
          :max="MAX_DEPOSIT"
          label="Amount"
          aria-describedby="deposit-limit"
        />
        <Button type="submit" variant="outline" class="h-12">Deposit</Button>
      </div>
      <p id="deposit-limit" class="text-fg-muted text-xs">
        Play money, up to {{ MAX_DEPOSIT.toLocaleString('en-US') }} per deposit
      </p>
    </form>

    <p v-if="lastResult" class="text-fg-muted text-xs">{{ lastResult }}</p>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useIntervalFn } from '@vueuse/core'
import { balances, deposit } from '@/shared/generated'
import { safeRequest } from '@/shared/apiError'
import { Button } from '@/shared/ui/button'
import { FloatingInput } from '@/shared/ui/input'
import { Tabs, TabsList, TabsTrigger } from '@/shared/ui/tabs'
import type { BalancesBalances, DepositRequestAsset } from '@/shared/generated/model'

const POLL_INTERVAL_MS = 2000
const MAX_DEPOSIT = 1_000_000_000

const numberFormat = new Intl.NumberFormat('en-US', { maximumFractionDigits: 0 })

const depositForm = reactive({
  asset: 'BASE' as DepositRequestAsset,
  quantity: '' as number | '',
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

async function submitDeposit() {
  const res = await safeRequest(
    deposit({ asset: depositForm.asset, quantity: Number(depositForm.quantity) }),
  )
  lastResult.value = res.ok
    ? `deposit sent, clientDepositId ${res.data.clientDepositId}`
    : `deposit: ${res.error.message}`
}

useIntervalFn(loadBalances, POLL_INTERVAL_MS)
onMounted(loadBalances)
</script>
