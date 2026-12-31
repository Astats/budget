// Small helpers shared by the root scripts (cross-platform: PowerShell, Git Bash, CI Linux).
import { spawnSync } from 'node:child_process';
import path from 'node:path';

export const ROOT = path.resolve(import.meta.dirname, '..');
export const IS_WINDOWS = process.platform === 'win32';

/**
 * Absolute path of the Gradle wrapper for this OS. Absolute because Windows may be configured not to
 * run programs from the current directory (NoDefaultCurrentDirectoryInExePath).
 */
export const GRADLEW = path.join(ROOT, 'backend', IS_WINDOWS ? 'gradlew.bat' : 'gradlew');

/**
 * Runs a command and returns its exit code. Its output is inherited, or goes to the open file
 * descriptor `output`. Commands and arguments are constants from our scripts (never user input); the
 * shell is needed on Windows for .bat/.cmd.
 */
export function run(command, args, { cwd = ROOT, output } = {}) {
  const stdio = output === undefined ? 'inherit' : ['ignore', output, output];
  const result = spawn(command, args, { cwd, stdio });
  if (result.error) {
    console.error(result.error.message);
    return 1;
  }
  return result.status ?? 1;
}

/**
 * On Windows, .bat/.cmd files (gradlew.bat, pnpm.cmd) only run through cmd.exe, so we build the
 * command line ourselves and quote every part that contains a space (e.g. "AI projekts"). Elsewhere
 * the program runs directly, without a shell.
 */
function spawn(command, args, options) {
  if (!IS_WINDOWS) return spawnSync(command, args, options);
  const line = [command, ...args]
    .map((part) => (/[\s"]/.test(part) ? `"${part}"` : part))
    .join(' ');
  return spawnSync(line, { ...options, shell: true });
}

/** Like run(), but captures stdout (for git). */
export function capture(command, args, { cwd = ROOT } = {}) {
  const result = spawn(command, args, { cwd, encoding: 'utf8' });
  if (result.status !== 0) {
    throw new Error(`${command} ${args.join(' ')} failed:\n${result.stderr}`);
  }
  return result.stdout;
}
