import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'
import path from 'path'

export default defineConfig({
  plugins: [react()],
  // Stamp a placeholder nonce on emitted <script>/<style>/preload tags and the
  // <meta property="csp-nonce"> tag. nginx swaps PLACEHOLDER_NONCE for a real per-request value
  // (see frontend/conf/nginx.conf) so the CSP can use nonce-based script-src.
  html: {
    cspNonce: 'PLACEHOLDER_NONCE',
  },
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
      // The Yjs relay. `ws: true` is the whole difference: without it Vite proxies the
      // handshake as an ordinary GET, the upgrade never completes, and the editor sits
      // "connecting" forever with nothing in either log to say why. Same origin as everything
      // else, so the session cookie rides along and the backend's Origin check passes.
      '/ws': { target: 'ws://localhost:8090', ws: true },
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
