<script setup lang="ts">
import { Input } from '.'
import { Label } from '@/shared/ui/label'

defineOptions({ inheritAttrs: false })

defineProps<{
  id: string
  label: string
}>()

const model = defineModel<string | number>()
</script>

<template>
  <div class="relative w-full min-w-0">
    <Input v-bind="$attrs" :id="id" v-model="model" placeholder=" " class="peer h-12 pt-5 pb-1" />
    <Label
      :for="id"
      class="text-muted-foreground pointer-events-none absolute top-1.5 left-3 text-xs font-normal transition-all peer-placeholder-shown:top-4 peer-placeholder-shown:text-sm peer-placeholder-shown:leading-none peer-focus:top-1.5 peer-focus:text-xs"
      >{{ label }}</Label
    >
  </div>
</template>
