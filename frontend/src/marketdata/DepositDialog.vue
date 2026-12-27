<template>
  <Dialog v-model:open="open">
    <DialogTrigger as-child>
      <Button variant="outline" size="sm">Deposit</Button>
    </DialogTrigger>
    <DialogContent class="sm:max-w-sm">
      <DialogHeader>
        <DialogTitle>Deposit</DialogTitle>
        <DialogDescription>
          Play money, up to {{ MAX_DEPOSIT.toLocaleString('en-US') }} per deposit
        </DialogDescription>
      </DialogHeader>
      <form class="flex flex-col gap-3" @submit.prevent="submitDeposit">
        <Tabs v-model="form.asset">
          <TabsList class="w-full">
            <TabsTrigger value="BASE">BASE</TabsTrigger>
            <TabsTrigger value="QUOTE">QUOTE</TabsTrigger>
          </TabsList>
        </Tabs>
        <FloatingInput
          id="deposit-amount"
          v-model.number="form.quantity"
          label="Amount"
          type="number"
          required
          min="1"
          :max="MAX_DEPOSIT"
        />
        <p v-if="error" class="text-destructive text-xs" role="alert">{{ error }}</p>
        <Button type="submit" :disabled="pending">Deposit</Button>
      </form>
    </DialogContent>
  </Dialog>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue'
import { deposit } from '@/shared/generated'
import { safeRequest } from '@/shared/apiError'
import { Button } from '@/shared/ui/button'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogHeader,
  DialogTitle,
  DialogTrigger,
} from '@/shared/ui/dialog'
import { FloatingInput } from '@/shared/ui/input'
import { Tabs, TabsList, TabsTrigger } from '@/shared/ui/tabs'
import type { DepositRequestAsset } from '@/shared/generated/model'

const MAX_DEPOSIT = 1_000_000_000

const emit = defineEmits<{ deposited: [] }>()

const open = ref(false)
const pending = ref(false)
const error = ref('')
const form = ref({
  asset: 'BASE' as DepositRequestAsset,
  quantity: '' as number | '',
})

watch(open, (isOpen) => {
  if (!isOpen) return
  form.value.quantity = ''
  error.value = ''
})

async function submitDeposit() {
  pending.value = true
  error.value = ''
  const res = await safeRequest(
    deposit({ asset: form.value.asset, quantity: Number(form.value.quantity) }),
  )
  pending.value = false

  if (!res.ok) {
    error.value = res.error.message
    return
  }
  open.value = false
  emit('deposited')
}
</script>
