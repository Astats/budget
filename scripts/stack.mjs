// Local Docker Compose stack (BUILD_PLAN Step 0.5).
//   pnpm stack:up           build images and start everything; waits until all services are healthy
//   pnpm stack:up --no-build    ...with images that already exist (CI)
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

const [command, ...rest] = process.argv.slice(2);
ensureEnvFile();

switch (command) {
  case 'up': {
    // `--no-build` starts from images built elsewhere (CI builds them with a layer cache).
    const build = rest.includes('--no-build') ? [] : ['--build'];
    const code = run('docker', [...COMPOSE, 'up', '--detach', ...build, '--wait', ...rest]);
    if (code === 0) {
      console.log(`
Stack is up:
  App (SPA + API)   https://localhost:8443          (Caddy's local CA: see README to trust it)
  API info          https://localhost:8443/api/v1/info
  Keycloak          http://keycloak.localhost:8180  (admin console: /admin)
  PostgreSQL        127.0.0.1:5432, database budget`);
    }
    process.exit(code);
    break;
  }
  case 'down':
    process.exit(run('docker', [...COMPOSE, 'down', '--remove-orphans', ...rest]));
    break;
  case 'logs':
    process.exit(run('docker', [...COMPOSE, 'logs', '--follow', '--tail=200', ...rest]));
    break;
  default:
    console.error('Usage: node scripts/stack.mjs <up|down|logs> [args...]');
    process.exit(2);
}
