# 0004 — Contract tooling: generator options, generated package, request validator

- **Status:** accepted
- **Date:** 2026-12-18
- **Step:** 0.4 API contract and code generation

## Context

AD4 fixes the tools (`openapi-generator` spring/interfaceOnly, `openapi-typescript` + `openapi-fetch`,
Redocly, a request/response validator in integration tests). Step 0.4 had to settle how they fit
Spring Boot 4, Jackson 3, JSpecify, Spring Modulith and this Windows path with a space in it.

## Options considered

| Question | Options | Choice |
|---|---|---|
| Generated Java package | `com.astats.budget.api` (inside the app) / `com.astats.api` (outside) | **`com.astats.api`**: inside, Modulith would treat it as a module and `api.model` as its internals |
| Nullness in generated code | default (`org.springframework.lang.Nullable`, deprecated in Spring 7 → `-Werror` fails) / exclude generated code from `-Xlint` / **`useJspecify=true`** | `useJspecify`: same annotations as Spring 7, `@NullMarked` packages, no special compiler rules |
| DTO construction | required-args constructors / **fluent setters only** | Fluent: renaming a property in the contract then breaks compilation (DoD) |
| Spec input | `inputSpec` (path) / **`remoteInputSpec` (file URI) + explicit task input** | The generator mis-parses paths with spaces; the explicit input keeps Gradle's up-to-date check honest |
| Validator | `swagger-request-validator` / own JSON-Schema filter | **`com.atlassian.oai:openapi-request-validator-core` 3.0.0**: the same project, renamed; supports Spring 7 and OpenAPI 3.1 (proven by negative tests) |
| Frontend types with TS 6 | `openapi-typescript` 7.13 declares `typescript ^5.x` | Use it: TS 6.0 keeps the JS API; types generate and typecheck. Recheck with ADR 0003 |

## Decision

As in the table. Generator options live in `backend/build.gradle.kts` (`openApiGenerate`) with a
comment per non-default option. `apiVersion` in `GET /api/v1/info` comes from `info.version` of the
contract via `build-info`, so the version has one source of truth.

## Consequences

- `useJspecify` is not on the generator's documentation page yet (found in its templates): watch it
  on generator upgrades.
- Contract validation is a helper (`ContractValidator.assertMatchesContract`) called by each test.
  TEST_PLAN §3.1 wants every integration-test exchange validated; make it automatic (a shared
  `RestTestClient` factory) when Step 1.4 adds the first real endpoints.
- `no-unused-components` is off in `api/redocly.yaml` until Step 1.7, when every shared component
  has a user.

## Learn more

- [OpenAPI Generator — spring generator options](https://openapi-generator.tech/docs/generators/spring)
- [openapi-typescript](https://openapi-ts.dev/) and [openapi-fetch middleware](https://openapi-ts.dev/openapi-fetch/middleware-auth)
- [Redocly CLI — built-in rules](https://redocly.com/docs/cli/rules/built-in-rules) and
  [configurable rules](https://redocly.com/docs/cli/rules/configurable-rules)
