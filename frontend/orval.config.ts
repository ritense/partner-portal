// @ts-ignore
import {defineConfig} from 'orval'

export default defineConfig({
  partnerportal: {
    input: {
      target: '../backend/build/internal/generated/wirespec/OpenAPI.json',
    },
    output: {
      target: './src/api/generated/index.ts',
      schemas: './src/api/generated/models',
      client: 'react-query',
      mode: 'single',
      prettier: true,
      override: {
        mutator: {
          path: './src/api/mutator.ts',
          name: 'customFetch',
        },
        query: {
          useQuery: true,
          useMutation: true,
        },
      },
    },
  },
})
