// Vulnerability scan of the local images with Trivy (TEST_PLAN §10 row 0.5). Build them first
// (`pnpm stack:up`). Fails on CRITICAL findings that have a fix; prints HIGH ones for information.
// Trivy runs as a container and reads the images through the Docker socket; its vulnerability
// database is cached in the `trivy-cache` volume between runs.
import { run } from './run.mjs';

const TRIVY =
  'aquasec/trivy:0.77.0@sha256:6c905f47039ccead7e05e9c452b9a880e02d5a410d7eb6b70fa71fd9f7f54a36';
/** Trivy's exit code when it finds something (its own errors exit with 1). */
const FOUND = 3;
const IMAGES =
  process.argv.slice(2).length > 0
    ? process.argv.slice(2)
    : ['budget-app:local', 'budget-web:local'];

const trivy = (args) =>
  run('docker', [
    'run',
    '--rm',
    '-v',
    '/var/run/docker.sock:/var/run/docker.sock:ro',
    '-v',
    'trivy-cache:/root/.cache/trivy',
    TRIVY,
    'image',
    '--quiet',
    '--scanners',
    'vuln',
    '--ignore-unfixed',
    ...args,
  ]);

let failed = false;
for (const image of IMAGES) {
  console.log(`\n━━━ ${image} ━━━`);
  // Informational: HIGH and CRITICAL in a table.
  trivy(['--severity', 'HIGH,CRITICAL', '--table-mode', 'detailed', image]);
  // The gate: any fixable CRITICAL fails.
  const gate = trivy([
    '--severity',
    'CRITICAL',
    // A distinct exit code: Trivy also exits 1 when it fails to run.
    '--exit-code',
    String(FOUND),
    '--format',
    'json',
    '--output',
    '/dev/null',
    image,
  ]);
  if (gate === 0) {
    console.log(`✔ ${image}: no fixable CRITICAL vulnerabilities`);
  } else {
    console.error(
      gate === FOUND
        ? `✖ ${image}: fixable CRITICAL vulnerabilities`
        : `✖ ${image}: Trivy failed (exit ${gate})`,
    );
    failed = true;
  }
}
process.exit(failed ? 1 : 0);
