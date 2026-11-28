import { defineConfig } from 'orval'

export default defineConfig({
  api: {
    input: {
      target: 'http://localhost:8080/v3/api-docs',
    },
    output: {
      target: 'src/shared/generated',
      schemas: 'src/shared/generated/model',
      client: 'axios-functions',
      mode: 'tags-split',
      clean: true,
      override: {
        mutator: { path: './src/shared/orvalMutator.ts', name: 'httpMutator' },
      },
    },
  },
})
