import { execFileSync, spawnSync } from 'node:child_process';

import { COMPOSE_PROJECT } from '../config.ts';

/** What a service of the stack has logged, on both streams. */
export function serviceLogs(service: 'web' | 'app'): string {
  const container = execFileSync(
    'docker',
    [
      ...['ps', '--quiet'],
      ...['--filter', `label=com.docker.compose.project=${COMPOSE_PROJECT}`],
      ...['--filter', `label=com.docker.compose.service=${service}`],
    ],
    { encoding: 'utf8' },
  ).trim();
  if (!container) throw new Error(`No running service "${service}" in "${COMPOSE_PROJECT}"`);
  const { stdout, stderr, status } = spawnSync('docker', ['logs', container], {
    encoding: 'utf8',
    maxBuffer: 256 * 1024 * 1024,
  });
  if (status !== 0) throw new Error(`Reading the log of "${service}" failed`);
  return stdout + stderr;
}
