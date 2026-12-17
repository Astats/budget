import { defineConfig, mergeConfig } from 'vitest/config';

import viteConfig from './vite.config.ts';

export default mergeConfig(
  viteConfig,
  defineConfig({
    test: {
      projects: [
        {
          extends: true,
          test: {
            name: 'frontend-unit',
            environment: 'jsdom',
            include: ['src/**/*.test.{ts,tsx}'],
            setupFiles: ['./vitest.setup.ts'],
          },
        },
        {
          // Build tooling self-tests (ESLint rules) run in plain Node, without the app setup.
          extends: true,
          test: {
            name: 'tooling',
            environment: 'node',
            include: ['tooling/**/*.test.ts'],
          },
        },
      ],
      coverage: {
        provider: 'v8',
        include: ['src/**/*.{ts,tsx}'],
        exclude: ['src/**/*.test.{ts,tsx}', 'src/testing/**', 'src/main.tsx'],
        // BUILD_PLAN §5: src/lib >= 90 %.
        thresholds: {
          'src/lib/**': { lines: 90, branches: 90, functions: 90, statements: 90 },
        },
      },
    },
  }),
);
