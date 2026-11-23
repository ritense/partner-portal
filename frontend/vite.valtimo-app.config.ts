import {defineConfig} from 'vite'
import react from '@vitejs/plugin-react'
import path from 'path'

/**
 * The Documenten tab that Valtimo shows as an external-plugin case tab (see the backend's
 * `valtimoapp` package). A second build beside the portal's: its own entry, relative asset URLs
 * because the backend relays it under `/plugins/tsg-documenten/{version}/bundles/`, and its own
 * directory in `dist`, which nginx serves as `/valtimo-app/`.
 */
export default defineConfig({
  plugins: [react()],
  root: path.resolve(import.meta.dirname, 'src/valtimo-app'),
  base: './',
  build: {
    outDir: path.resolve(import.meta.dirname, 'dist/valtimo-app'),
    emptyOutDir: true,
  },
  css: {
    preprocessorOptions: {
      scss: {
        silenceDeprecations: ['import', 'global-builtin'],
      },
    },
  },
  resolve: {
    alias: {
      '@': path.resolve(import.meta.dirname, './src'),
    },
  },
})
