import { vi } from 'vitest';

/*
 * Console guard: any console.error/warn a test did not expect fails it (wired in vitest.setup.ts).
 * A test that expects console output calls `allowConsole()` first and may assert on `consoleCalls()`.
 */
let allowed = false;
const calls: unknown[][] = [];

export function allowConsole(): void {
  allowed = true;
}

export function consoleCalls(): readonly unknown[][] {
  return calls;
}

export function startConsoleGuard(): void {
  allowed = false;
  calls.length = 0;
  for (const method of ['error', 'warn'] as const) {
    vi.spyOn(console, method).mockImplementation((...args: unknown[]) => {
      calls.push(args);
    });
  }
}

export function checkConsoleGuard(): void {
  if (!allowed && calls.length > 0) {
    const first = calls[0]?.map(String).join(' ') ?? '';
    throw new Error(
      `Unexpected console output in test (${String(calls.length)} call(s)): ${first}`,
    );
  }
}
