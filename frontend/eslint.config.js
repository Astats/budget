// @ts-check
import js from '@eslint/js';
import jsxA11y from 'eslint-plugin-jsx-a11y';
import reactHooks from 'eslint-plugin-react-hooks';
import security from 'eslint-plugin-security';
import globals from 'globals';
import tseslint from 'typescript-eslint';

/** Tests and test tooling: Math.random, Web Storage inspection and test-only imports are allowed. */
const TEST_FILES = [
  '**/*.test.{ts,tsx}',
  'src/testing/**/*.{ts,tsx}',
  'tooling/**/*.{ts,tsx}',
  'vitest.setup.ts',
];

/** The only module allowed to touch localStorage/sessionStorage (theme + language prefs). */
const UI_PREFS_FILE = 'src/lib/ui-prefs.ts';

/** The only place that talks HTTP to the backend (generated client + query hooks, Step 0.4). */
const API_FILES = 'src/api/**/*.{ts,tsx}';

const storageMessage =
  'Do not use Web Storage (BUILD_PLAN §6.3). Only src/lib/ui-prefs.ts may store theme/language.';
const networkMessage =
  'Reach the backend only through src/api (generated client + TanStack Query hooks).';

/** @type {Array<{ object?: string; property: string; message: string }>} */
const restrictedProperties = [
  { property: 'innerHTML', message: 'innerHTML is banned (XSS). Use textContent.' },
  { property: 'outerHTML', message: 'outerHTML is banned (XSS).' },
  { property: 'insertAdjacentHTML', message: 'insertAdjacentHTML is banned (XSS).' },
  { object: 'document', property: 'write', message: 'document.write is banned (XSS).' },
  { object: 'document', property: 'writeln', message: 'document.writeln is banned (XSS).' },
  {
    object: 'Math',
    property: 'random',
    message: 'Math.random is banned outside tests. Use crypto.getRandomValues / randomUUID.',
  },
  ...['window', 'globalThis', 'self'].flatMap((object) => [
    { object, property: 'localStorage', message: storageMessage },
    { object, property: 'sessionStorage', message: storageMessage },
    { object, property: 'fetch', message: networkMessage },
  ]),
];
const isStorageRule = (/** @type {{ property: string }} */ r) =>
  r.property === 'localStorage' || r.property === 'sessionStorage';
const isNetworkRule = (/** @type {{ property: string }} */ r) => r.property === 'fetch';

const restrictedGlobals = [
  { name: 'localStorage', message: storageMessage },
  { name: 'sessionStorage', message: storageMessage },
  { name: 'fetch', message: networkMessage },
  { name: 'XMLHttpRequest', message: networkMessage },
];

/** Test helpers never reach production code. */
const TEST_IMPORTS_PATTERN = {
  group: ['@/testing', '@/testing/*', 'msw', 'msw/*'],
  message: 'Test helpers must never be imported by production code.',
};
/** The HTTP client library is used only inside src/api. */
const CLIENT_IMPORTS_PATTERN = { group: ['openapi-fetch'], message: networkMessage };

/** Zod is configured for our CSP in one module before anything can use it. */
const ZOD_FILE = 'src/lib/zod.ts';
const ZOD_IMPORTS_PATTERN = {
  regex: '^zod(/|$)',
  message: "Import z from '@/lib/zod', which switches off Zod's use of eval (CSP).",
};

const restrictedSyntax = [
  {
    selector: "JSXAttribute[name.name='dangerouslySetInnerHTML']",
    message: 'dangerouslySetInnerHTML is banned (XSS). Render text instead.',
  },
  {
    selector: "CallExpression[callee.name='Function']",
    message: 'The Function constructor is banned (code injection).',
  },
  {
    selector:
      'CallExpression[callee.name=/^(setTimeout|setInterval)$/][arguments.0.type=/^(Literal|TemplateLiteral)$/]',
    message: 'Passing a string to setTimeout/setInterval is banned (implied eval).',
  },
];
/** Amounts never pass through floating point (BUILD_PLAN N6). */
const restrictedMoneySyntax = [
  {
    selector: 'CallExpression[callee.name=/^(Number|parseFloat)$/]',
    message: 'Number() and parseFloat() are banned for money. Use bigint minor units.',
  },
  {
    selector: "CallExpression[callee.object.name='Number'][callee.property.name='parseFloat']",
    message: 'Number.parseFloat() is banned for money. Use bigint minor units.',
  },
];

/** @type {import('eslint').Linter.RulesRecord} */
const securityRules = {
  // OWASP A05 Injection: no HTML/code injection sinks.
  'no-eval': 'error',
  'no-new-func': 'error',
  'no-implied-eval': 'off',
  '@typescript-eslint/no-implied-eval': 'error',
  'no-script-url': 'error',
  'no-restricted-syntax': ['error', ...restrictedSyntax],
  'no-restricted-properties': ['error', ...restrictedProperties],
  'no-restricted-globals': ['error', ...restrictedGlobals],
  'no-restricted-imports': [
    'error',
    { patterns: [TEST_IMPORTS_PATTERN, CLIENT_IMPORTS_PATTERN, ZOD_IMPORTS_PATTERN] },
  ],
};

export default tseslint.config(
  {
    ignores: [
      'dist/**',
      'coverage/**',
      'src/api/schema.d.ts',
      // Deliberate violations used by tooling/lint-rules.test.ts; linted only from that test.
      'tooling/lint-fixtures/**',
    ],
  },
  js.configs.recommended,
  ...tseslint.configs.strictTypeChecked,
  security.configs.recommended,
  {
    languageOptions: {
      ecmaVersion: 2023,
      sourceType: 'module',
      globals: { ...globals.browser },
      parserOptions: {
        projectService: { allowDefaultProject: ['eslint.config.js'] },
        tsconfigRootDir: import.meta.dirname,
      },
    },
    linterOptions: { reportUnusedDisableDirectives: 'error' },
    rules: {
      ...securityRules,
      // Reports nearly every `obj[key]`; noUncheckedIndexedAccess + allow-listed keys cover the real risk.
      'security/detect-object-injection': 'off',
      '@typescript-eslint/restrict-template-expressions': ['error', { allowNumber: true }],
      '@typescript-eslint/no-unused-vars': [
        'error',
        { argsIgnorePattern: '^_', varsIgnorePattern: '^_' },
      ],
      '@typescript-eslint/consistent-type-imports': 'error',
      '@typescript-eslint/no-confusing-void-expression': ['error', { ignoreArrowShorthand: true }],
    },
  },
  {
    files: ['**/*.js'],
    ...tseslint.configs.disableTypeChecked,
    languageOptions: { globals: { ...globals.node } },
  },
  // React
  {
    files: ['src/**/*.{ts,tsx}'],
    plugins: { 'react-hooks': reactHooks, 'jsx-a11y': jsxA11y },
    languageOptions: { parserOptions: { ecmaFeatures: { jsx: true } } },
    rules: {
      ...reactHooks.configs.recommended.rules,
      ...jsxA11y.flatConfigs.recommended.rules,
    },
  },
  // ---- Exceptions ----
  {
    files: [API_FILES],
    ignores: TEST_FILES,
    rules: {
      'no-restricted-globals': [
        'error',
        ...restrictedGlobals.filter((g) => g.name !== 'fetch' && g.name !== 'XMLHttpRequest'),
      ],
      'no-restricted-properties': [
        'error',
        ...restrictedProperties.filter((r) => !isNetworkRule(r)),
      ],
      'no-restricted-imports': ['error', { patterns: [TEST_IMPORTS_PATTERN, ZOD_IMPORTS_PATTERN] }],
    },
  },
  {
    files: [ZOD_FILE],
    rules: {
      'no-restricted-imports': [
        'error',
        { patterns: [TEST_IMPORTS_PATTERN, CLIENT_IMPORTS_PATTERN] },
      ],
    },
  },
  {
    files: ['src/lib/money*.ts'],
    rules: { 'no-restricted-syntax': ['error', ...restrictedSyntax, ...restrictedMoneySyntax] },
  },
  {
    files: [UI_PREFS_FILE],
    rules: {
      'no-restricted-globals': [
        'error',
        ...restrictedGlobals.filter(
          (g) => g.name !== 'localStorage' && g.name !== 'sessionStorage',
        ),
      ],
      'no-restricted-properties': [
        'error',
        ...restrictedProperties.filter((r) => !isStorageRule(r)),
      ],
    },
  },
  {
    files: TEST_FILES,
    languageOptions: { globals: { ...globals.node } },
    rules: {
      'no-restricted-properties': [
        'error',
        ...restrictedProperties.filter(
          (r) => r.object !== 'Math' && !isStorageRule(r) && !isNetworkRule(r),
        ),
      ],
      // Tests inspect Web Storage (SEC-W03) and call fetch against MSW.
      'no-restricted-globals': 'off',
      'no-restricted-imports': 'off',
      'security/detect-non-literal-fs-filename': 'off',
      'security/detect-non-literal-regexp': 'off',
      '@typescript-eslint/no-non-null-assertion': 'off',
      // expect(mock.method) passes methods unbound by design.
      '@typescript-eslint/unbound-method': 'off',
    },
  },
  {
    files: ['*.config.ts', '.size-limit.ts'],
    languageOptions: { globals: { ...globals.node } },
    rules: { 'security/detect-non-literal-fs-filename': 'off' },
  },
);
