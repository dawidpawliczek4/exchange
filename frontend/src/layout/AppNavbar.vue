<template>
  <header class="flex h-12 items-center gap-2 border-b px-4">
    <RouterLink to="/" aria-label="Odra Exchange" class="mr-auto flex items-center gap-2">
      <OdraLogo class="text-brand size-6" />
      <span class="font-mono text-sm font-medium">
        <span class="text-brand">odra</span><span class="text-fg-muted">/exchange</span>
      </span>
    </RouterLink>
    <UserMenu v-if="auth.isAuthenticated" />
    <template v-else>
      <Button variant="ghost" as-child>
        <RouterLink to="/login">Sign in</RouterLink>
      </Button>
      <Button as-child>
        <RouterLink to="/register">Register</RouterLink>
      </Button>
    </template>
  </header>
</template>

<script setup lang="ts">
import { RouterLink } from 'vue-router'
import { Button } from '@/shared/ui/button'
import { useAuthStore } from '@/auth/store'
import OdraLogo from '@/layout/OdraLogo.vue'
import UserMenu from '@/layout/UserMenu.vue'

const auth = useAuthStore()
</script>
