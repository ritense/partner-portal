import { defineConfig } from 'vitest/config'
import path from 'path'

export default defineConfig({
  resolve: {
    alias: {
      '@': path.resolve(import.meta.dirname, './src'),
      // mammoth ships two builds, and they take different inputs: only the browser one reads an
      // `arrayBuffer`, the Node one wants a path or a Buffer. Vite hands the app the browser one
      // (mammoth's `browser` field redirects its unzip module), so the tests must see it too.
      mammoth: 'mammoth/mammoth.browser.js',
    },
  },
  test: {
    // Both conversions are pure functions over Blobs and strings — no DOM, no React, no server.
    environment: 'node',
    include: ['src/**/*.test.ts'],
  },
})
