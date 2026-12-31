import path from 'node:path';

import tailwindcss from '@tailwindcss/vite';
import react from '@vitejs/plugin-react';
import { defineConfig } from 'vite';
import { VitePWA } from 'vite-plugin-pwa';

/** Spring Boot (`./gradlew bootRun` / `bootTestRun`). */
const BACKEND = 'http://localhost:8080';

/**
 * Paths served by the backend. Proxying them keeps the SPA and the API on one origin (AD14):
 * cookies stay first-party and CORS stays off, exactly as behind Caddy or CloudFront later.
 */
const BACKEND_PATHS = ['/api', '/oauth2', '/login', '/logout'];

export default defineConfig({
  plugins: [
    react(),
    tailwindcss(),
    VitePWA({
      // A new version waits until the user agrees (src/app/PwaUpdater.tsx, which also registers it).
      registerType: 'prompt',
      injectRegister: false,
      manifest: {
        id: '/',
        name: 'Budget',
        short_name: 'Budget',
        description: 'Track income and expenses, on any device.',
        lang: 'en',
        start_url: '/',
        scope: '/',
        display: 'standalone',
        background_color: '#ffffff',
        theme_color: '#0f766e',
        icons: [
          { src: 'pwa-192x192.png', sizes: '192x192', type: 'image/png' },
          { src: 'pwa-512x512.png', sizes: '512x512', type: 'image/png' },
          { src: 'maskable-512x512.png', sizes: '512x512', type: 'image/png', purpose: 'maskable' },
        ],
      },
      // Already found by globPatterns.
      includeManifestIcons: false,
      workbox: {
        // Only the files of the build. No `runtimeCaching`: nothing the API answers is ever stored.
        globPatterns: ['**/*.{js,css,html,svg,png,woff2}'],
        navigateFallback: 'index.html',
        // Pages of the backend (BACKEND_PATHS): without this, signing in would only show the app.
        navigateFallbackDenylist: [/^\/(?:api|oauth2|login|logout)(?:[/?]|$)/],
        // One file. A second one could be missing while a new version is being deployed.
        inlineWorkboxRuntime: true,
        cleanupOutdatedCaches: true,
        sourcemap: false,
      },
    }),
  ],
  resolve: {
    alias: { '@': path.resolve(import.meta.dirname, 'src') },
  },
  server: {
    port: 5173,
    strictPort: true,
    proxy: Object.fromEntries(BACKEND_PATHS.map((p) => [p, { target: BACKEND }])),
  },
  build: {
    sourcemap: false,
  },
});
