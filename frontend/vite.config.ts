import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'
import path from 'path'

export default defineConfig({
  plugins: [react()],
  server: {
    port: 3000,
    proxy: {
      // Same three prefixes nginx proxies in the demo build, so the Keycloak client's
      // single redirect URI (http://localhost:3000/login/oauth2/code/keycloak) works in
      // both dev and demo. `changeOrigin` is deliberately off: Spring builds the OIDC
      // redirect from the configured `redirect-uri`, and the backend must keep seeing
      // `localhost:3000` as the host for the session cookie to be set on the right origin.
      '/api': { target: 'http://localhost:8090' },
      '/login': { target: 'http://localhost:8090' },
      '/oauth2': { target: 'http://localhost:8090' },
      '/logout': { target: 'http://localhost:8090' },
    },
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
