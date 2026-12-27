<template>
  <svg
    viewBox="0 0 40 40"
    fill="none"
    stroke="currentColor"
    stroke-linecap="round"
    aria-hidden="true"
  >
    <defs>
      <mask id="odra-logo-cut">
        <rect width="40" height="40" fill="#fff" stroke="none" />
        <path :d="WAVE" stroke="#000" stroke-width="9" />
      </mask>
    </defs>
    <circle cx="20" cy="20" r="16" stroke-width="4" mask="url(#odra-logo-cut)" />
    <path :d="WAVE" stroke-width="3.5" />
  </svg>
</template>

<script setup lang="ts">
const WAVE = 'M1 22 C8 13, 14 29, 20 21 S 32 12, 39 20'
</script>
