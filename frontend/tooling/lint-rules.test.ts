import { readFileSync } from 'node:fs';
import path from 'node:path';

import { ESLint } from 'eslint';
import tseslint from 'typescript-eslint';
import { describe, expect, it } from 'vitest';

/*
 * Self-test of the ESLint security and boundary rules (BUILD_PLAN §6.3, §3): each fixture breaks one
 * rule on purpose. If a config change silently disables a rule, this test fails.
 */

const root = path.resolve(import.meta.dirname, '..');
const fixtures = path.join(import.meta.dirname, 'lint-fixtures');

// Lint a fixture as if it lived at `virtualPath`, so path-scoped rules and exceptions apply.
async function lintFixture(fixture: string, virtualPath: string) {
  const eslint = new ESLint({
    cwd: root,
    ignore: false,
    overrideConfig: [{ files: ['**/*.{ts,tsx}'], ...tseslint.configs.disableTypeChecked }],
  });
  const code = readFileSync(path.join(fixtures, fixture), 'utf8');
  const [result] = await eslint.lintText(code, { filePath: path.join(root, virtualPath) });
  return (result?.messages ?? []).filter((m) => m.severity === 2).map((m) => m.ruleId);
}

describe('ESLint security rules', () => {
  it.each([
    ['inner-html.ts', 'no-restricted-properties'],
    ['outer-html.ts', 'no-restricted-properties'],
    ['dangerously-set-inner-html.tsx', 'no-restricted-syntax'],
    ['eval.ts', 'no-eval'],
    ['new-function.ts', 'no-new-func'],
    ['function-call.ts', 'no-new-func'],
    ['set-timeout-string.ts', 'no-restricted-syntax'],
    ['math-random.ts', 'no-restricted-properties'],
    ['local-storage.ts', 'no-restricted-globals'],
    ['session-storage.ts', 'no-restricted-properties'],
  ])('rejects %s with %s', async (fixture, rule) => {
    const errors = await lintFixture(fixture, `src/features/${fixture}`);

    expect(errors).toContain(rule);
  });

  it('allows Math.random in test files', async () => {
    const errors = await lintFixture('math-random.ts', 'src/lib/money.test.ts');

    expect(errors).not.toContain('no-restricted-properties');
  });

  it.each(['parse-float.ts', 'number-parse-float.ts', 'number-call.ts'])(
    'rejects %s for money',
    async (fixture) => {
      expect(await lintFixture(fixture, 'src/lib/money.ts')).toContain('no-restricted-syntax');
      expect(await lintFixture(fixture, 'src/lib/other.ts')).toEqual([]);
    },
  );

  it('keeps the other syntax rules for money', async () => {
    expect(await lintFixture('set-timeout-string.ts', 'src/lib/money.ts')).toContain(
      'no-restricted-syntax',
    );
  });

  it('allows importing Zod only where it is configured', async () => {
    const rule = 'no-restricted-imports';
    expect(await lintFixture('imports-zod.ts', 'src/features/x.ts')).toContain(rule);
    expect(await lintFixture('imports-zod.ts', 'src/api/x.ts')).toContain(rule);
    expect(await lintFixture('imports-zod.ts', 'src/lib/zod.ts')).toEqual([]);
  });

  it('allows Web Storage only in ui-prefs.ts', async () => {
    expect(await lintFixture('local-storage.ts', 'src/lib/ui-prefs.ts')).toEqual([]);
    expect(await lintFixture('local-storage.ts', 'src/lib/other.ts')).toContain(
      'no-restricted-globals',
    );
  });
});

describe('ESLint architecture boundaries', () => {
  it.each(['src/features/x.ts', 'src/components/x.tsx', 'src/app/x.ts', 'src/lib/x.ts'])(
    'rejects raw fetch outside src/api (%s)',
    async (virtualPath) => {
      expect(await lintFixture('raw-fetch.ts', virtualPath)).toContain('no-restricted-globals');
    },
  );

  it('allows fetch inside src/api', async () => {
    expect(await lintFixture('raw-fetch.ts', 'src/api/client.ts')).toEqual([]);
  });

  it('rejects the HTTP client library outside src/api', async () => {
    expect(await lintFixture('imports-openapi-fetch.ts', 'src/features/x.ts')).toContain(
      'no-restricted-imports',
    );
    expect(await lintFixture('imports-openapi-fetch.ts', 'src/api/client.ts')).not.toContain(
      'no-restricted-imports',
    );
  });

  it.each(['src/features/x.ts', 'src/api/client.ts', 'src/main.tsx'])(
    'rejects test helpers in production code (%s)',
    async (virtualPath) => {
      expect(await lintFixture('imports-testing.ts', virtualPath)).toContain(
        'no-restricted-imports',
      );
    },
  );
});
