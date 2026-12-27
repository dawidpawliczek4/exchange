<template>
  <section class="flex flex-col gap-2">
    <header class="flex items-center justify-between gap-2">
      <h2 class="text-sm font-semibold">Balances</h2>
      <DepositDialog @deposited="loadBalances" />
    </header>
    <div v-for="(balance, asset) in balanceByAsset" :key="asset" class="tabular-nums">
      <div class="flex justify-between gap-2">
        <span>{{ asset }}</span>
        <span>{{ numberFormat.format(balance.available) }}</span>
      </div>
      <p class="text-fg-muted text-right text-xs">
        {{ numberFormat.format(balance.reserved) }} reserved
      </p>
    </div>
    <p v-if="error" class="text-destructive text-xs">{{ error }}</p>
  </section>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useIntervalFn } from '@vueuse/core'
import DepositDialog from '@/marketdata/DepositDialog.vue'
import { balances } from '@/shared/generated'
import { safeRequest } from '@/shared/apiError'
import type { BalancesBalances } from '@/shared/generated/model'

const POLL_INTERVAL_MS = 2000

const numberFormat = new Intl.NumberFormat('en-US', { maximumFractionDigits: 0 })

const balanceByAsset = ref<BalancesBalances>({})
const error = ref('')

async function loadBalances() {
  const res = await safeRequest(balances())
  if (res.ok) {
    balanceByAsset.value = res.data.balances
    error.value = ''
  } else {
    error.value = `balances: ${res.error.message}`
  }
}

useIntervalFn(loadBalances, POLL_INTERVAL_MS)
onMounted(loadBalances)
</script>
