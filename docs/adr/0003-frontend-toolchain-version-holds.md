# 0003 — Hold TypeScript at 6.0 and ESLint at 9 for the frontend toolchain

- **Status:** accepted
- **Date:** 2026-12-17
- **Step:** 0.3 Frontend skeleton

## Context

BUILD_PLAN §0 rule 8 asks for the latest stable version of each tool. On 2026-12-17 the latest are
TypeScript 7.0.2 (the native Go compiler) and ESLint 10.17. But the type-aware lint rules the plan
requires (`typescript-eslint` strict-type-checked) declare `typescript >=4.8.4 <6.1.0`, because they
use TypeScript's JavaScript compiler API, which TypeScript 7 does not offer in the same form. And
`eslint-plugin-jsx-a11y` 6.10.2 (the latest) declares ESLint `^3 … ^9` as peers.

## Options considered

| Option | Pros | Cons |
|---|---|---|
| A. TS 7 + ESLint 10, ignore peer ranges | Latest everything | Unsupported combination; type-aware rules may break silently, which defeats the lint self-tests |
| B. TS 7 for `tsc`, TS 6 for ESLint (two compilers) | Fast typecheck | Two TypeScript versions can disagree; more moving parts for a learning project |
| C. TS 6.0.3 + ESLint 9.39.5 | Every plugin in its supported range; same pair as IWA-2 | Not the newest majors; ESLint 9 is marked deprecated on npm |

## Decision

C. TypeScript 6.0.3 and ESLint 9.39.5 (with `@eslint/js` 9.39.5). Everything else uses its latest
release.

## Consequences

- `pnpm install` reports `eslint@9.39.5` as deprecated. That is expected while this ADR stands.
- Revisit when `typescript-eslint` supports TypeScript 7 (move both) or `eslint-plugin-jsx-a11y`
  supports ESLint 10 (move ESLint). The dependency bot (Step 0.6) must not bump these majors on its own:
  configure it to ignore them.

## Learn more

- [typescript-eslint — supported TypeScript versions](https://typescript-eslint.io/users/dependency-versions)
- [TypeScript native port (TypeScript 7)](https://devblogs.microsoft.com/typescript/)
- [ESLint version support](https://eslint.org/version-support)
