// Local Docker Compose stack (BUILD_PLAN Step 0.5).
//   pnpm stack:up           build images and start everything; waits until all services are healthy
//   pnpm stack:up --no-build    ...with images that already exist (CI)
//   pnpm stack:up --observability   ...and Jaeger, Prometheus and Grafana, with tracing on
//   pnpm stack:down         stop and remove the containers (data volumes are kept)
//   pnpm stack:down --volumes   ...and delete the database, Keycloak and Caddy volumes too
//   pnpm stack:logs [service]   follow the logs
import { copyFileSync, existsSync } from 'node:fs';
import path from 'node:path';

import { ROOT, run } from './run.mjs';

const ENV_FILE = path.join(ROOT, '.env');
const COMPOSE = [
  'compose',
  '--env-file',
  ENV_FILE,
  '-f',
  path.join(ROOT, 'infra', 'docker', 'compose.yaml'),
];

function ensureEnvFile() {
  if (existsSync(ENV_FILE)) return;
  copyFileSync(path.join(ROOT, '.env.example'), ENV_FILE);
  console.log('Created .env from .env.example (dev-only defaults; it is git-ignored).');
}

const PROFILE = ['--profile', 'observability'];

const [command, ...args] = process.argv.slice(2);
const observability = args.includes('--observability');
const rest = args.filter((arg) => arg !== '--observability');
ensureEnvFile();

switch (command) {
  case 'up': {
    // `--no-build` starts from images built elsewhere (CI builds them with a layer cache).
    const build = rest.includes('--no-build') ? [] : ['--build'];
    if (observability) process.env.TRACING_EXPORT_ENABLED = 'true'; // read by compose.yaml
    const profile = observability ? PROFILE : [];
    const code = run('docker', [
      ...COMPOSE,
      ...profile,
      'up',
      '--detach',
      ...build,
      '--wait',
      ...rest,
    ]);
    if (code === 0) {
      console.log(`
Stack is up:
  App (SPA + API)   https://localhost:8443          (Caddy's local CA: see README to trust it)
  API info          https://localhost:8443/api/v1/info
  Keycloak          http://keycloak.localhost:8180  (admin console: /admin)
  PostgreSQL        127.0.0.1:5432, database budget`);
      if (observability) {
        console.log(`  Grafana           http://localhost:3000   (dashboard "Budget app")
  Jaeger            http://localhost:16686  (service "budget")
  Prometheus        http://localhost:9090`);
      }
    }
    process.exit(code);
    break;
  }
  case 'down':
    // With the profile: otherwise its containers would stay, and keep the network from being removed.
    process.exit(run('docker', [...COMPOSE, ...PROFILE, 'down', '--remove-orphans', ...rest]));
    break;
  case 'logs':
    process.exit(run('docker', [...COMPOSE, ...PROFILE, 'logs', '--follow', '--tail=200', ...rest]));
    break;
  default:
    console.error('Usage: node scripts/stack.mjs <up|down|logs> [args...]');
    process.exit(2);
}
