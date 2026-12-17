import path from 'node:path';

import tailwindcss from '@tailwindcss/vite';
import react from '@vitejs/plugin-react';
import { defineConfig } from 'vite';

/** Spring Boot (`./gradlew bootRun` / `bootTestRun`). */
const BACKEND = 'http://localhost:8080';

/**
 * Paths served by the backend. Proxying them keeps the SPA and the API on one origin (AD14):
 * cookies stay first-party and CORS stays off, exactly as behind Caddy or CloudFront later.
 */
const BACKEND_PATHS = ['/api', '/oauth2', '/login', '/logout'];

export default defineConfig({
  plugins: [react(), tailwindcss()],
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
